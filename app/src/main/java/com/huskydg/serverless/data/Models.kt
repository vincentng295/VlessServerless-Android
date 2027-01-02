package com.huskydg.serverless.data

import com.huskydg.serverless.net.HopUriBuilder
import org.json.JSONArray
import org.json.JSONObject

/** One relay Worker and everything needed to manage it and build its links. */
data class Worker(
    val id: String,
    /** Display name, also used as the node name in links. */
    val name: String,
    /** Script name on the Cloudflare dashboard. */
    val scriptName: String,
    val accountId: String,
    val accountName: String,
    val apiToken: String,
    val uuid: String,
    /** Null until the deployed Worker has answered. */
    val domain: String? = null,
    val encryption: String? = null,
    /** Path the deployed Worker expects, which may differ from [path] until redeployed. */
    val deployedPath: String? = null,
    /** Blank means the Worker domain. */
    val address: String = "",
    val path: String = HopUriBuilder.DEFAULT_PATH,
    val masquerade: String = HopUriBuilder.DEFAULT_MASQUERADE,
    val transport: String = HopUriBuilder.TRANSPORT_WS,
    val spoofEnabled: Boolean = true,
    val spoofDomain: String = "",
    val spoofMethod: String = "decoy222"
) {
    /** Link settings, or null before the Worker is ready. */
    fun linkSettings(transport: String = this.transport, linkName: String = name): HopUriBuilder.Hop1Settings? {
        val worker = domain ?: return null
        return HopUriBuilder.Hop1Settings(
            address = address.trim().ifEmpty { worker },
            uuid = uuid,
            spoofEnabled = spoofEnabled,
            spoofDomain = spoofDomain,
            spoofMethod = spoofMethod,
            workerDomain = worker,
            encryption = encryption ?: "none",
            path = deployedPath ?: "/",
            transport = transport,
            name = linkName
        )
    }
}

/** One round robin member: a Worker on one transport. */
data class RrNode(val worker: Worker, val transport: String) {
    val key: String get() = "${worker.id}:$transport"
    val label: String
        get() = "${worker.name} ${if (transport == HopUriBuilder.TRANSPORT_XHTTP) "XHTTP" else "WS"}"
}

/** Magic V2Ray's limits for the members of a policygroup:// uri. */
const val RR_MIN_NODES = 2
const val RR_MAX_NODES = 256

/** The Worker that serves one subscription listing all relay Workers. */
data class SubWorker(
    val scriptName: String,
    val accountId: String,
    val accountName: String,
    val apiToken: String,
    /** Secret part of the subscription URL. */
    val token: String,
    val domain: String? = null,
    /** The link list last uploaded, to tell whether it is out of date. */
    val published: String? = null
) {
    val url: String? get() = domain?.let { "https://$it/sub/$token" }
}

data class AppData(
    val workers: List<Worker> = emptyList(),
    val selectedId: String? = null,
    val sub: SubWorker? = null,
    /** Connect through a round robin group instead of the selected Worker. */
    val roundRobin: Boolean = false,
    /** Use every ready node, including ones added later; [rrKeys] is ignored while on. */
    val rrAll: Boolean = true,
    /** Hand-picked [RrNode.key]s. */
    val rrKeys: Set<String> = emptySet()
) {
    val selected: Worker? get() = workers.find { it.id == selectedId } ?: workers.firstOrNull()

    /** Every node that can join the group: ready Workers on both transports. */
    val rrCandidates: List<RrNode>
        get() = workers.filter { it.domain != null }.flatMap {
            listOf(RrNode(it, HopUriBuilder.TRANSPORT_WS), RrNode(it, HopUriBuilder.TRANSPORT_XHTTP))
        }

    val rrNodes: List<RrNode>
        get() = rrCandidates.filter { rrAll || it.key in rrKeys }.take(RR_MAX_NODES)

    fun selectAllRr(all: Boolean): AppData = copy(rrAll = all, rrKeys = emptySet())

    fun toggleRr(key: String): AppData {
        val current = rrNodes.map { it.key }.toSet()
        val next = if (key in current) current - key else current + key
        // Ticking the last missing box is the same as "all".
        val all = rrCandidates.all { it.key in next }
        return copy(rrAll = all, rrKeys = if (all) emptySet() else next)
    }

    /** True when [scriptName] on [accountId] already belongs to an entry here. */
    fun isNameTaken(accountId: String, scriptName: String): Boolean =
        workers.any { it.accountId == accountId && it.scriptName == scriptName } ||
            (sub?.accountId == accountId && sub.scriptName == scriptName)

    fun put(worker: Worker): AppData =
        if (workers.any { it.id == worker.id }) copy(workers = workers.map { if (it.id == worker.id) worker else it })
        else copy(workers = workers + worker, selectedId = worker.id)

    fun toJson(): String {
        val list = JSONArray()
        workers.forEach { w ->
            list.put(
                JSONObject()
                    .put("id", w.id).put("name", w.name).put("scriptName", w.scriptName)
                    .put("accountId", w.accountId).put("accountName", w.accountName).put("apiToken", w.apiToken)
                    .put("uuid", w.uuid).putOpt("domain", w.domain).putOpt("encryption", w.encryption)
                    .putOpt("deployedPath", w.deployedPath).put("address", w.address).put("path", w.path)
                    .put("masquerade", w.masquerade).put("transport", w.transport)
                    .put("spoofEnabled", w.spoofEnabled).put("spoofDomain", w.spoofDomain)
                    .put("spoofMethod", w.spoofMethod)
            )
        }
        val out = JSONObject().put("workers", list).putOpt("selectedId", selectedId)
            .put("roundRobin", roundRobin).put("rrAll", rrAll).put("rrKeys", JSONArray(rrKeys.toList()))
        sub?.let { s ->
            out.put(
                "sub",
                JSONObject()
                    .put("scriptName", s.scriptName).put("accountId", s.accountId).put("accountName", s.accountName)
                    .put("apiToken", s.apiToken).put("token", s.token)
                    .putOpt("domain", s.domain).putOpt("published", s.published)
            )
        }
        return out.toString()
    }

    companion object {
        private fun JSONObject.text(key: String): String? = if (has(key)) getString(key) else null

        fun fromJson(json: String): AppData {
            val root = JSONObject(json)
            val list = root.getJSONArray("workers")
            val workers = (0 until list.length()).map {
                val o = list.getJSONObject(it)
                Worker(
                    id = o.getString("id"), name = o.getString("name"), scriptName = o.getString("scriptName"),
                    accountId = o.getString("accountId"), accountName = o.getString("accountName"),
                    apiToken = o.getString("apiToken"), uuid = o.getString("uuid"),
                    domain = o.text("domain"), encryption = o.text("encryption"),
                    deployedPath = o.text("deployedPath"), address = o.getString("address"),
                    path = o.getString("path"), masquerade = o.getString("masquerade"),
                    transport = o.getString("transport"), spoofEnabled = o.getBoolean("spoofEnabled"),
                    spoofDomain = o.getString("spoofDomain"), spoofMethod = o.getString("spoofMethod")
                )
            }
            val sub = root.optJSONObject("sub")?.let { s ->
                SubWorker(
                    scriptName = s.getString("scriptName"), accountId = s.getString("accountId"),
                    accountName = s.getString("accountName"), apiToken = s.getString("apiToken"),
                    token = s.getString("token"), domain = s.text("domain"), published = s.text("published")
                )
            }
            val keys = root.optJSONArray("rrKeys")
            return AppData(
                workers, root.text("selectedId"), sub,
                roundRobin = root.optBoolean("roundRobin", false),
                rrAll = root.optBoolean("rrAll", true),
                rrKeys = keys?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
            )
        }
    }
}
