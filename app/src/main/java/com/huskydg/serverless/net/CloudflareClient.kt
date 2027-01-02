package com.huskydg.serverless.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Thin client for the Cloudflare REST API (api.cloudflare.com/client/v4), used only to deploy
 * the Hop-1 relay worker into the user's OWN Cloudflare account with their own API token.
 * This app never holds or forwards the user's token anywhere else.
 */
class CloudflareClient(private val apiToken: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val base = "https://api.cloudflare.com/client/v4"

    private fun authedRequest(url: String) = Request.Builder()
        .url(url)
        .addHeader("Authorization", "Bearer $apiToken")

    class CloudflareException(message: String) : Exception(message)

    private fun JSONObject.requireSuccess(): JSONObject {
        if (!optBoolean("success", false)) {
            val errors = optJSONArray("errors")
            val msg = if (errors != null && errors.length() > 0) {
                errors.optJSONObject(0)?.optString("message") ?: "unknown Cloudflare error"
            } else "unknown Cloudflare error"
            throw CloudflareException(msg)
        }
        return this
    }

    /** GET /user/tokens/verify — throws if the token is invalid/expired. */
    fun verifyToken() {
        val req = authedRequest("$base/user/tokens/verify").build()
        http.newCall(req).execute().use { res ->
            val body = JSONObject(res.body?.string() ?: "{}")
            body.requireSuccess()
        }
    }

    data class Account(val id: String, val name: String)

    /** GET /accounts — list accounts this token can act on. */
    fun listAccounts(): List<Account> {
        val req = authedRequest("$base/accounts?per_page=50").build()
        http.newCall(req).execute().use { res ->
            val body = JSONObject(res.body?.string() ?: "{}").requireSuccess()
            val arr = body.getJSONArray("result")
            return (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Account(o.getString("id"), o.optString("name", o.getString("id")))
            }
        }
    }

    /** GET /accounts/{id}/workers/subdomain — the current *.workers.dev subdomain, or null if unset. */
    fun getWorkersSubdomain(accountId: String): String? {
        val req = authedRequest("$base/accounts/$accountId/workers/subdomain").build()
        http.newCall(req).execute().use { res ->
            val body = JSONObject(res.body?.string() ?: "{}")
            if (!body.optBoolean("success", false)) return null
            return body.optJSONObject("result")?.optString("subdomain")?.takeIf { it.isNotEmpty() }
        }
    }

    /**
     * PUT /accounts/{id}/workers/subdomain — claims a *.workers.dev subdomain for the account
     * if none exists yet. The user picks the prefix (must be globally unique on workers.dev).
     */
    fun setWorkersSubdomain(accountId: String, subdomain: String) {
        val json = JSONObject().put("subdomain", subdomain).toString()
        val req = authedRequest("$base/accounts/$accountId/workers/subdomain")
            .put(json.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            JSONObject(res.body?.string() ?: "{}").requireSuccess()
        }
    }

    /**
     * PUT /accounts/{id}/workers/scripts/{name} — uploads the Hop-1 worker module and binds the
     * UUID as a plain_text var in the same call (multipart: metadata + script content).
     */
    fun deployWorker(accountId: String, scriptName: String, moduleJs: String, uuid: String, decryption: String, encryption: String, path: String, masquerade: String) {
        // The Durable Object migration may only be sent once per script, so a redeploy goes without it.
        try {
            uploadWorker(accountId, scriptName, moduleJs, uuid, decryption, encryption, path, masquerade, migrate = true)
        } catch (first: CloudflareException) {
            try {
                uploadWorker(accountId, scriptName, moduleJs, uuid, decryption, encryption, path, masquerade, migrate = false)
            } catch (_: CloudflareException) {
                throw first
            }
        }
    }

    private fun uploadWorker(accountId: String, scriptName: String, moduleJs: String, uuid: String, decryption: String, encryption: String, path: String, masquerade: String, migrate: Boolean) {
        val metadata = JSONObject()
            .put("main_module", "worker.js")
            .put(
                "bindings",
                JSONArray().put(
                    JSONObject().put("type", "plain_text").put("name", "APP_KEY").put("text", uuid)
                ).put(
                    JSONObject().put("type", "secret_text").put("name", "SERVER_SECRET").put("text", decryption)
                ).put(
                    JSONObject().put("type", "plain_text").put("name", "CLIENT_PARAM").put("text", encryption)
                ).put(
                    JSONObject().put("type", "plain_text").put("name", "RELAY_PATH").put("text", path)
                ).put(
                    JSONObject().put("type", "plain_text").put("name", "MASQUERADE").put("text", masquerade)
                ).put(
                    JSONObject().put("type", "durable_object_namespace").put("name", "SESSIONS").put("class_name", "Session")
                )
            )
            .put("compatibility_date", "2024-09-23")
            .put("compatibility_flags", JSONArray().put("nodejs_compat"))
        if (migrate) {
            // SQLite-backed classes are the kind available on the free plan.
            metadata.put("migrations", JSONObject().put("new_tag", "v1").put("new_sqlite_classes", JSONArray().put("Session")))
        }
        putScript(accountId, scriptName, metadata, moduleJs)
    }

    private fun putScript(accountId: String, scriptName: String, metadata: JSONObject, moduleJs: String) {
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("metadata", null, metadata.toString().toRequestBody("application/json".toMediaType()))
            .addFormDataPart(
                "worker.js", "worker.js",
                moduleJs.toRequestBody("application/javascript+module".toMediaType())
            )
            .build()

        val req = authedRequest("$base/accounts/$accountId/workers/scripts/$scriptName")
            .put(multipart)
            .build()
        http.newCall(req).execute().use { res ->
            JSONObject(res.body?.string() ?: "{}").requireSuccess()
        }
    }

    /** Uploads the subscription Worker, with its URL token as a secret. */
    fun deploySubWorker(accountId: String, scriptName: String, moduleJs: String, subToken: String) {
        val metadata = JSONObject()
            .put("main_module", "worker.js")
            .put(
                "bindings",
                JSONArray().put(JSONObject().put("type", "secret_text").put("name", "SUB_TOKEN").put("text", subToken))
            )
            .put("compatibility_date", "2024-09-23")
        putScript(accountId, scriptName, metadata, moduleJs)
    }

    /** Deletes the script and its Durable Objects. A script that is already gone counts as deleted. */
    fun deleteWorker(accountId: String, scriptName: String) {
        val req = authedRequest("$base/accounts/$accountId/workers/scripts/$scriptName?force=true")
            .delete()
            .build()
        http.newCall(req).execute().use { res ->
            if (res.code == 404) return
            JSONObject(res.body?.string() ?: "{}").requireSuccess()
        }
    }

    /** Requests counted since 00:00 UTC, by script name. Durable Object figures are null if unavailable. */
    data class Usage(
        val requests: Map<String, Long>,
        val errors: Map<String, Long>,
        val objectRequests: Map<String, Long>?
    )

    /** Needs the token permission "Account Analytics: Read". The figures are sampled and lag a little. */
    fun usageToday(accountId: String): Usage {
        val now = Instant.now()
        val start = now.truncatedTo(ChronoUnit.DAYS)
        fun query(dataset: String, sums: String): List<JSONObject> {
            val gql = "query(\$account: string, \$start: string, \$end: string) { viewer { " +
                "accounts(filter: {accountTag: \$account}) { $dataset(limit: 10000, " +
                "filter: {datetime_geq: \$start, datetime_leq: \$end}) { " +
                "sum { $sums } dimensions { scriptName } } } } }"
            val payload = JSONObject().put("query", gql).put(
                "variables",
                JSONObject().put("account", accountId).put("start", start.toString()).put("end", now.toString())
            )
            val req = authedRequest("$base/graphql")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                val body = JSONObject(res.body?.string() ?: "{}")
                val errors = body.optJSONArray("errors")
                if (errors != null && errors.length() > 0) {
                    throw CloudflareException(errors.getJSONObject(0).optString("message"))
                }
                val accounts = body.optJSONObject("data")?.optJSONObject("viewer")?.optJSONArray("accounts")
                if (accounts == null || accounts.length() == 0) {
                    throw CloudflareException("No analytics access (HTTP ${res.code})")
                }
                val rows = accounts.getJSONObject(0).getJSONArray(dataset)
                return (0 until rows.length()).map { rows.getJSONObject(it) }
            }
        }
        fun List<JSONObject>.byScript(field: String): Map<String, Long> =
            groupBy { it.getJSONObject("dimensions").getString("scriptName") }
                .mapValues { (_, rows) -> rows.sumOf { it.getJSONObject("sum").getLong(field) } }

        val invocations = query("workersInvocationsAdaptive", "requests errors")
        val objects = try {
            query("durableObjectsInvocationsAdaptiveGroups", "requests").byScript("requests")
        } catch (e: CloudflareException) {
            null
        }
        return Usage(invocations.byScript("requests"), invocations.byScript("errors"), objects)
    }

    /** PUT /accounts/{id}/workers/scripts/{name}/subdomain — enables the *.workers.dev route for the script. */
    fun enableWorkerDevRoute(accountId: String, scriptName: String) {
        val json = JSONObject().put("enabled", true).toString()
        val req = authedRequest("$base/accounts/$accountId/workers/scripts/$scriptName/subdomain")
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            JSONObject(res.body?.string() ?: "{}").requireSuccess()
        }
    }

    /**
     * Polls `https://<domain><path>/_test/<uuid>` until the Worker answers 200 "OK". A new route or workers.dev
     * subdomain can take a while to get DNS and TLS. Returns false after [timeoutMs].
     * No API token is sent to the Worker.
     */
    fun waitUntilReady(domain: String, path: String, uuid: String, timeoutMs: Long = 120_000, intervalMs: Long = 3_000): Boolean {
        val probe = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
        val request = Request.Builder().url("https://$domain${path.substringBefore('?').trimEnd('/')}/_test/$uuid").header("Cache-Control", "no-cache").build()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            val ready = try {
                probe.newCall(request).execute().use { res ->
                    res.code == 200 && res.body?.string()?.trim() == "OK"
                }
            } catch (e: java.io.IOException) {
                false
            }
            if (ready) return true
            if (System.nanoTime() >= deadline) return false
            Thread.sleep(intervalMs)
        }
    }

    /** The account's workers.dev subdomain, created from [preferredPrefix] if it has none. */
    fun ensureSubdomain(accountId: String, preferredPrefix: String?): String {
        verifyToken()
        getWorkersSubdomain(accountId)?.let { return it }
        val prefix = preferredPrefix
            ?: throw CloudflareException("Account has no workers.dev subdomain yet; a prefix is required to create one")
        setWorkersSubdomain(accountId, prefix)
        return prefix
    }

    /**
     * Full deploy flow: verify token → ensure workers.dev subdomain → upload script → enable
     * route → return the final `<script>.<subdomain>.workers.dev` domain.
     */
    fun deployHop1(accountId: String, scriptName: String, uuid: String, preferredSubdomainPrefix: String?, moduleJs: String, keys: VlessKeys, path: String, masquerade: String, onUploaded: () -> Unit = {}): String {
        val subdomain = ensureSubdomain(accountId, preferredSubdomainPrefix)
        deployWorker(accountId, scriptName, moduleJs, uuid, keys.decryption, keys.encryption, path, masquerade)
        onUploaded()
        enableWorkerDevRoute(accountId, scriptName)
        return "$scriptName.$subdomain.workers.dev"
    }
}
