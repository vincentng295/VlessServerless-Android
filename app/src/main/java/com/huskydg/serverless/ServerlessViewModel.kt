package com.huskydg.serverless

import android.app.Activity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huskydg.serverless.data.SecureStore
import com.huskydg.serverless.net.CloudflareClient
import com.huskydg.serverless.net.HopUriBuilder
import com.huskydg.serverless.net.MagicV2Ray
import com.huskydg.serverless.net.VlessKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface DeployState {
    data object Idle : DeployState
    data object Deploying : DeployState
    data object Verifying : DeployState
    data class Done(val workerDomain: String) : DeployState
    data class Error(val message: String) : DeployState
}

data class ConnectionUi(
    val magicInstalled: Boolean = false,
    val magicApiLevel: Int = 0,
    val connected: Boolean = false,
    val sessionName: String = ""
)

data class CloudflareAccountUi(val id: String, val name: String)

class ServerlessViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SecureStore(app)

    private val _onboardingDone = MutableStateFlow(store.onboardingDone)
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    private val _cloudflareAccount = MutableStateFlow(
        store.cloudflareAccountId?.let { id -> CloudflareAccountUi(id, store.cloudflareAccountName ?: id) }
    )
    val cloudflareAccount: StateFlow<CloudflareAccountUi?> = _cloudflareAccount.asStateFlow()

    private val _deployState = MutableStateFlow<DeployState>(DeployState.Idle)
    val deployState: StateFlow<DeployState> = _deployState.asStateFlow()

    private val _connection = MutableStateFlow(ConnectionUi())
    val connection: StateFlow<ConnectionUi> = _connection.asStateFlow()

    private var stateReceiver: android.content.BroadcastReceiver? = null

    fun store(): SecureStore = store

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
                    connected = info.connected,
                    sessionName = info.sessionName
                )
            }
        }
    }

    /**
     * Full onboarding deploy: verify token → account → ensure workers.dev subdomain →
     * upload Hop-1 script with the UUID bound → enable route. Runs on IO dispatcher.
     */
    fun deployHop1(
        apiToken: String,
        accountId: String,
        workerName: String,
        subdomainPrefixIfNeeded: String?,
        keepAddress: Boolean = false,
        newUuid: Boolean = false
    ) {
        _deployState.value = DeployState.Deploying
        val previousDomain = store.workerDomain
        val previousAddress = store.hop1Address
        // An IP or domain the user typed, as opposed to the Worker domain filled in by a deploy.
        val customAddress = previousAddress?.takeIf { keepAddress && it.isNotBlank() && it != previousDomain }
        // Once the new script is uploaded, the previous keys no longer work.
        var uploaded = false
        // No domain stored means no connect, import or link until the Worker has responded.
        store.workerDomain = null
        store.hop1Address = customAddress
        viewModelScope.launch {
            try {
                val domain = withContext(Dispatchers.IO) {
                    val client = CloudflareClient(apiToken)
                    val uuid = if (newUuid) UUID.randomUUID().toString() else store.hop1Uuid
                    val js = getApplication<Application>().assets.open("worker.js").bufferedReader().use { it.readText() }
                    val keys = VlessKeys.generate()
                    val path = HopUriBuilder.normalizePath(store.hop1Path.orEmpty())
                    val masquerade = HopUriBuilder.normalizeMasquerade(store.masqueradeUrl.orEmpty())
                    val deployed = client.deployHop1(accountId, workerName, uuid, subdomainPrefixIfNeeded, js, keys, path, masquerade) {
                        uploaded = true
                        // Only the public half is kept; the private key lives in the Worker secret.
                        store.vlessEncryption = keys.encryption
                        store.workerPath = path
                        // Saved only now: until the upload, the old Worker still expects the old UUID.
                        store.hop1Uuid = uuid
                    }
                    _deployState.value = DeployState.Verifying
                    check(client.waitUntilReady(deployed, path, uuid)) {
                        getApplication<Application>().getString(R.string.worker_not_ready, deployed)
                    }
                    deployed
                }
                store.workerName = workerName
                store.cloudflareToken = apiToken
                store.cloudflareAccountId = accountId
                store.workerDomain = domain
                store.hop1Address = customAddress ?: domain
                _deployState.value = DeployState.Done(domain)
            } catch (e: Exception) {
                if (!uploaded) {
                    store.workerDomain = previousDomain
                    store.hop1Address = previousAddress
                }
                _deployState.value = DeployState.Error(e.message ?: e.toString())
            }
        }
    }

    /** Uploads the current Worker again keeping its name and address, and its UUID unless [newUuid]. */
    fun redeploy(newUuid: Boolean) {
        val token = store.cloudflareToken ?: return
        val accountId = store.cloudflareAccountId ?: return
        deployHop1(token, accountId, store.workerName, null, keepAddress = true, newUuid = newUuid)
    }

    /** Drops a finished or failed deploy result; a running deploy is left alone. */
    fun clearDeployResult() {
        _deployState.update {
            if (it is DeployState.Done || it is DeployState.Error) DeployState.Idle else it
        }
    }

    /** Saves the token + chosen account as the logged-in Cloudflare account (does not deploy anything). */
    fun saveCloudflareLogin(apiToken: String, account: CloudflareClient.Account) {
        store.cloudflareToken = apiToken
        store.cloudflareAccountId = account.id
        store.cloudflareAccountName = account.name
        _cloudflareAccount.value = CloudflareAccountUi(account.id, account.name)
    }

    /** Forgets the saved Cloudflare login. Does not affect a Worker already deployed. */
    fun logoutCloudflare() {
        store.clearCloudflareLogin()
        _cloudflareAccount.value = null
        // Otherwise the login screen would see the old "Done" state and skip straight past itself.
        _deployState.value = DeployState.Idle
        store.onboardingDone = false
        _onboardingDone.value = false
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

    private fun hop1Settings(): HopUriBuilder.Hop1Settings? {
        val address = (store.hop1Address ?: store.workerDomain)?.trim()
        // A kept custom address alone is not enough: the Worker must have responded.
        if (address.isNullOrEmpty() || store.workerDomain == null) return null
        return HopUriBuilder.Hop1Settings(
            address = address,
            uuid = store.hop1Uuid,
            spoofEnabled = store.spoofEnabled,
            spoofDomain = store.spoofDomain.orEmpty(),
            spoofMethod = store.spoofMethod,
            workerDomain = store.workerDomain,
            encryption = store.vlessEncryption ?: "none",
            path = store.workerPath ?: "/",
            transport = store.transport
        )
    }

    /** The Spoof SNI in effect for the current settings, or null when not used. */
    fun activeSpoof(): String? = hop1Settings()?.let { HopUriBuilder.effectiveSpoof(it) }

    /** The vless:// link for the current settings, or null before a Worker is set up. */
    fun vlessUri(): String? = hop1Settings()?.let { HopUriBuilder.buildHop1Uri(it) }

    fun connect(activity: Activity) {
        val uri = vlessUri() ?: return
        MagicV2Ray.connectByIntent(activity, uri, "VLESS Serverless")
    }

    /**
     * Adds the node to Magic V2Ray. Its install-config link only takes an http(s) subscription,
     * so we point it at the Worker's /sub/<UUID> with the current settings as query parameters.
     */
    fun importToMagic(activity: Activity): Boolean {
        val worker = store.workerDomain ?: return false
        val settings = hop1Settings() ?: return false
        val sub = Uri.parse("https://$worker/sub/${settings.uuid}").buildUpon()
            .appendQueryParameter("address", settings.address)
            // The subscription lists both transports; this one comes first.
            .appendQueryParameter("type", settings.transport)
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
