package com.huskydg.serverless

import android.app.Activity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huskydg.serverless.data.AppData
import com.huskydg.serverless.data.RR_MIN_NODES
import com.huskydg.serverless.data.SecureStore
import com.huskydg.serverless.data.SubWorker
import com.huskydg.serverless.data.Worker
import com.huskydg.serverless.net.CloudflareClient
import com.huskydg.serverless.net.HopUriBuilder
import com.huskydg.serverless.net.MagicV2Ray
import com.huskydg.serverless.net.SubScript
import com.huskydg.serverless.net.VlessKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface DeployState {
    data object Idle : DeployState
    data object Deploying : DeployState
    data object Verifying : DeployState
    data object Done : DeployState
    data class Error(val message: String) : DeployState

    val busy: Boolean get() = this is Deploying || this is Verifying
}

sealed interface UsageState {
    data object Loading : UsageState
    data class Ready(val usage: CloudflareClient.Usage) : UsageState
    data class Error(val message: String) : UsageState
}

data class ConnectionUi(
    val magicInstalled: Boolean = false,
    val magicApiLevel: Int = 0,
    /** Magic V2Ray accepts a policygroup:// uri (API level 3). */
    val magicPolicyGroup: Boolean = false,
    val connected: Boolean = false,
    val sessionName: String = ""
)

class ServerlessViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SecureStore(app)

    private val _onboardingDone = MutableStateFlow(store.onboardingDone)
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    private val _data = MutableStateFlow(store.load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    /** Deploying a relay Worker. */
    private val _deployState = MutableStateFlow<DeployState>(DeployState.Idle)
    val deployState: StateFlow<DeployState> = _deployState.asStateFlow()

    /** Deploying or updating the subscription Worker. */
    private val _subState = MutableStateFlow<DeployState>(DeployState.Idle)
    val subState: StateFlow<DeployState> = _subState.asStateFlow()

    /** Deleting a Worker: its script name and the error, if it failed. */
    private val _deleting = MutableStateFlow(false)
    val deleting: StateFlow<Boolean> = _deleting.asStateFlow()
    private val _deleteError = MutableStateFlow<String?>(null)
    val deleteError: StateFlow<String?> = _deleteError.asStateFlow()

    /** By account ID. */
    private val _usage = MutableStateFlow<Map<String, UsageState>>(emptyMap())
    val usage: StateFlow<Map<String, UsageState>> = _usage.asStateFlow()

    private val _connection = MutableStateFlow(ConnectionUi())
    val connection: StateFlow<ConnectionUi> = _connection.asStateFlow()

    private var stateReceiver: android.content.BroadcastReceiver? = null

    /** Only one subscription upload or removal at a time. */
    private val subLock = Mutex()

    @Synchronized
    private fun mutate(change: (AppData) -> AppData) {
        val next = change(_data.value)
        store.save(next)
        _data.value = next
    }

    /** Applies [change] to the Worker's current state, if it still exists. */
    fun updateWorker(id: String, change: (Worker) -> Worker) = mutate { d ->
        d.workers.find { it.id == id }?.let { d.put(change(it)) } ?: d
    }

    fun select(id: String) = mutate { it.copy(selectedId = id) }

    fun startListeningMagicState() {
        if (stateReceiver != null) return
        stateReceiver = MagicV2Ray.listen(getApplication()) { event ->
            _connection.update { it.copy(connected = event.connected, sessionName = event.sessionName) }
        }
        refreshMagicInfo()
    }

    fun stopListeningMagicState() {
        MagicV2Ray.unlisten(getApplication(), stateReceiver)
        stateReceiver = null
    }

    fun refreshMagicInfo() {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { MagicV2Ray.info(getApplication()) }
            _connection.update {
                it.copy(
                    magicInstalled = info.installed,
                    magicApiLevel = info.apiLevel,
                    magicPolicyGroup = info.has("connect_policygroup"),
                    connected = info.connected,
                    sessionName = info.sessionName
                )
            }
        }
    }

    /** A new, not yet deployed Worker. Link settings are copied from the selected one. */
    fun newWorker(name: String, scriptName: String, account: CloudflareClient.Account, token: String): Worker {
        val base = _data.value.selected
        val fresh = Worker(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { scriptName },
            scriptName = scriptName,
            accountId = account.id,
            accountName = account.name,
            apiToken = token.trim(),
            uuid = UUID.randomUUID().toString()
        )
        if (base == null) return fresh
        return fresh.copy(
            transport = base.transport,
            masquerade = base.masquerade,
            spoofEnabled = base.spoofEnabled,
            spoofDomain = base.spoofDomain,
            spoofMethod = base.spoofMethod
        )
    }

    /**
     * Uploads a new or existing Worker with fresh keys. It enters the list as soon as it is on the
     * dashboard, so that a Worker that never answers can still be redeployed or deleted.
     */
    fun deploy(target: Worker, subdomainPrefix: String?, newUuid: Boolean = false) {
        if (_deployState.value.busy) return
        _deployState.value = DeployState.Deploying
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val client = CloudflareClient(target.apiToken)
                    val uuid = if (newUuid) UUID.randomUUID().toString() else target.uuid
                    val js = getApplication<Application>().assets.open("worker.js").bufferedReader().use { it.readText() }
                    val keys = VlessKeys.generate()
                    val path = HopUriBuilder.normalizePath(target.path)
                    val masquerade = HopUriBuilder.normalizeMasquerade(target.masquerade)
                    val deployed = client.deployHop1(
                        target.accountId, target.scriptName, uuid, subdomainPrefix, js, keys, path, masquerade
                    ) {
                        // The previous keys no longer work. Only the public half is kept here.
                        mutate { d ->
                            val current = d.workers.find { it.id == target.id } ?: target
                            d.put(
                                current.copy(
                                    uuid = uuid, encryption = keys.encryption, deployedPath = path, domain = null
                                )
                            ).copy(selectedId = target.id)
                        }
                    }
                    _deployState.value = DeployState.Verifying
                    check(client.waitUntilReady(deployed, path, uuid)) {
                        getApplication<Application>().getString(R.string.worker_not_ready, deployed)
                    }
                    updateWorker(target.id) { it.copy(domain = deployed) }
                }
                _deployState.value = DeployState.Done
                syncSub()
            } catch (e: Exception) {
                _deployState.value = DeployState.Error(e.message ?: e.toString())
            }
        }
    }

    /** Drops finished or failed results; running work is left alone. */
    fun clearResults() {
        _deployState.update { if (it.busy) it else DeployState.Idle }
        _subState.update { if (it.busy) it else DeployState.Idle }
        _deleteError.value = null
    }

    /**
     * Deletes the Worker from the dashboard and then from the app. With [localOnly] the
     * dashboard is left alone, for when the token no longer works.
     */
    fun deleteWorker(id: String, localOnly: Boolean) {
        val worker = _data.value.workers.find { it.id == id } ?: return
        remove(localOnly, worker.apiToken, worker.accountId, worker.scriptName) {
            mutate { d -> d.copy(workers = d.workers.filterNot { it.id == id }) }
            syncSub()
        }
    }

    fun deleteSub(localOnly: Boolean) {
        val sub = _data.value.sub ?: return
        remove(localOnly, sub.apiToken, sub.accountId, sub.scriptName) {
            subLock.withLock { mutate { it.copy(sub = null) } }
            _subState.value = DeployState.Idle
        }
    }

    private fun remove(localOnly: Boolean, token: String, accountId: String, scriptName: String, then: suspend () -> Unit) {
        if (_deleting.value) return
        _deleting.value = true
        _deleteError.value = null
        viewModelScope.launch {
            try {
                if (!localOnly) {
                    withContext(Dispatchers.IO) { CloudflareClient(token).deleteWorker(accountId, scriptName) }
                }
                then()
            } catch (e: Exception) {
                _deleteError.value = e.message ?: e.toString()
            } finally {
                _deleting.value = false
            }
        }
    }

    fun createSub(scriptName: String, account: CloudflareClient.Account, token: String, subdomainPrefix: String?) {
        if (_subState.value.busy) return
        _subState.value = DeployState.Deploying
        val draft = SubWorker(
            scriptName, account.id, account.name, token.trim(),
            token = UUID.randomUUID().toString().replace("-", "")
        )
        viewModelScope.launch { subLock.withLock { publish(draft, subdomainPrefix) } }
    }

    /** Uploads the link list again if it changed. Does nothing without a subscription Worker. */
    fun syncSub() {
        viewModelScope.launch {
            subLock.withLock {
                val sub = _data.value.sub ?: return@withLock
                if (sub.domain != null && sub.published == SubScript.links(_data.value.workers)) return@withLock
                _subState.value = DeployState.Deploying
                publish(sub, null)
            }
        }
    }

    private suspend fun publish(sub: SubWorker, subdomainPrefix: String?) {
        val links = SubScript.links(_data.value.workers)
        try {
            withContext(Dispatchers.IO) {
                val client = CloudflareClient(sub.apiToken)
                val subdomain = client.ensureSubdomain(sub.accountId, subdomainPrefix)
                client.deploySubWorker(sub.accountId, sub.scriptName, SubScript.module(links), sub.token)
                // Kept before the checks below, so it can be retried or deleted if they fail.
                mutate { it.copy(sub = sub) }
                client.enableWorkerDevRoute(sub.accountId, sub.scriptName)
                val domain = "${sub.scriptName}.$subdomain.workers.dev"
                _subState.value = DeployState.Verifying
                check(client.waitUntilReady(domain, "", sub.token)) {
                    getApplication<Application>().getString(R.string.worker_not_ready, domain)
                }
                mutate { it.copy(sub = sub.copy(domain = domain, published = links)) }
            }
            _subState.value = DeployState.Done
        } catch (e: Exception) {
            _subState.value = DeployState.Error(e.message ?: e.toString())
        }
    }

    /** One query per account, as the free plan's daily limit is shared by all its Workers. */
    fun refreshUsage() {
        _data.value.workers.filter { it.apiToken.isNotEmpty() }.distinctBy { it.accountId }.forEach { w ->
            if (_usage.value[w.accountId] == UsageState.Loading) return@forEach
            _usage.update { it + (w.accountId to UsageState.Loading) }
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { CloudflareClient(w.apiToken).usageToday(w.accountId) }
                }
                val state = result.fold(
                    { UsageState.Ready(it) },
                    { UsageState.Error(it.message ?: it.toString()) }
                )
                _usage.update { it + (w.accountId to state) }
            }
        }
    }

    /** Replaces the API token of everything on the same account. */
    fun replaceToken(accountId: String, token: String) {
        mutate { d ->
            d.copy(
                workers = d.workers.map { if (it.accountId == accountId) it.copy(apiToken = token) else it },
                sub = d.sub?.let { if (it.accountId == accountId) it.copy(apiToken = token) else it }
            )
        }
        refreshUsage()
    }

    fun listCloudflareAccounts(apiToken: String, onResult: (Result<List<CloudflareClient.Account>>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { CloudflareClient(apiToken).listAccounts() }
            }
            onResult(result)
        }
    }

    fun finishOnboarding() {
        store.onboardingDone = true
        _onboardingDone.value = true
    }

    fun connect(activity: Activity, worker: Worker) {
        val uri = worker.linkSettings()?.let { HopUriBuilder.buildHop1Uri(it) } ?: return
        MagicV2Ray.connectByIntent(activity, uri, worker.name)
    }

    fun setRoundRobin(on: Boolean) = mutate { it.copy(roundRobin = on) }

    fun toggleRrWorker(id: String) = mutate { it.toggleRr(id) }

    fun setRrTransport(transport: String) = mutate { it.copy(rrTransport = transport) }

    fun selectAllRrWorkers(all: Boolean) = mutate { it.selectAllRr(all) }

    fun connectRoundRobin(activity: Activity) {
        val data = _data.value
        val members = data.rrWorkers.mapNotNull { worker ->
            worker.linkSettings(data.rrTransport)?.let { HopUriBuilder.buildHop1Uri(it) }
        }
        if (members.size < RR_MIN_NODES) return
        MagicV2Ray.connectByIntent(
            activity, HopUriBuilder.buildRoundRobinUri(members), "Round robin ${if (data.rrTransport == HopUriBuilder.TRANSPORT_XHTTP) "XHTTP" else "WS"} (${members.size})"
        )
    }

    /**
     * Adds the node to Magic V2Ray. Its install-config link only takes an http(s) subscription,
     * so we point it at the Worker's /sub/<UUID> with the current settings as query parameters.
     */
    fun importToMagic(activity: Activity, worker: Worker): Boolean {
        val settings = worker.linkSettings() ?: return false
        val sub = Uri.parse("https://${worker.domain}/sub/${settings.uuid}").buildUpon()
            .appendQueryParameter("address", settings.address)
            // The subscription lists both transports; this one comes first.
            .appendQueryParameter("type", settings.transport)
            .appendQueryParameter("name", worker.name)
        val spoof = HopUriBuilder.effectiveSpoof(settings)
        if (spoof != null) {
            sub.appendQueryParameter("spoof", spoof)
                .appendQueryParameter("method", settings.spoofMethod)
        }
        return MagicV2Ray.importSubscription(activity, sub.build().toString())
    }

    fun disconnect(activity: Activity) {
        MagicV2Ray.disconnect(activity)
    }
}
