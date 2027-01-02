package com.huskydg.serverless.net

import org.json.JSONArray
import java.net.InetAddress
import java.net.URLEncoder
import java.util.regex.Pattern

/**
 * Builds the Worker's VLESS URI. `sni` and the HTTP `host` are always the Worker domain.
 * The dial target (before the `:443`) is the Address. When spoofing with a domain Address it is the
 * Spoof SNI domain instead.
 */
object HopUriBuilder {

    private val IPV4_PATTERN: Pattern = Pattern.compile(
        "^((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$"
    )

    /** True when [address] parses as an IPv4 or IPv6 literal (no DNS lookup is performed). */
    fun isIpLiteral(address: String): Boolean {
        val a = address.trim()
        if (a.isEmpty()) return false
        if (IPV4_PATTERN.matcher(a).matches()) return true
        // IPv6: InetAddress.getByName on a literal never triggers a network lookup as long as it
        // isn't a bare hostname; guard by requiring a ':' first, which no valid hostname has.
        if (!a.contains(":")) return false
        return try {
            InetAddress.getByName(a) is java.net.Inet6Address
        } catch (e: Exception) {
            false
        }
    }

    const val DEFAULT_PATH = "/download"

    /** Blank means [DEFAULT_PATH]; a missing leading slash is added. */
    fun normalizePath(path: String): String {
        val p = path.trim()
        return when {
            p.isEmpty() -> DEFAULT_PATH
            p.startsWith("/") -> p
            else -> "/$p"
        }
    }

    const val DEFAULT_MASQUERADE = "https://www.wikipedia.org/"

    /** Blank means [DEFAULT_MASQUERADE]; a missing scheme becomes https. */
    fun normalizeMasquerade(url: String): String {
        val u = url.trim()
        return when {
            u.isEmpty() -> DEFAULT_MASQUERADE
            u.contains("://") -> u
            else -> "https://$u"
        }
    }

    const val TRANSPORT_WS = "ws"
    const val TRANSPORT_XHTTP = "xhttp"

    /** XHTTP padding obfuscation; keep in step with XHTTP_EXTRA in worker/xhttp.js. */
    private const val XHTTP_EXTRA =
        """{"xPaddingObfsMode":true,"xPaddingMethod":"tokenish","xPaddingPlacement":"cookie","xPaddingKey":"_cid","xPaddingBytes":"100-600"}"""

    data class Hop1Settings(
        val address: String,
        val uuid: String,
        /** Turns Spoof SNI on or off. */
        val spoofEnabled: Boolean,
        /** When blank, [address] is used if it is a domain; an IP literal gets no spoofing. */
        val spoofDomain: String,
        val spoofMethod: String,
        /** The deployed Worker's domain; spoofing it with itself is pointless. */
        val workerDomain: String? = null,
        val encryption: String = "none",
        /** Request path; must match the deployed Worker. */
        val path: String = DEFAULT_PATH,
        /** [TRANSPORT_WS] or [TRANSPORT_XHTTP]; the Worker accepts both. */
        val transport: String = TRANSPORT_WS,
        /** Node name shown by the client. */
        val name: String = "Hop1-CF"
    )

    /**
     * The Spoof SNI actually in effect, or null when spoofing is not used. With a domain Address a
     * blank field means "use Address"; with an IP Address a domain must be entered. Off when it
     * equals the Worker domain (the real SNI).
     */
    fun effectiveSpoof(settings: Hop1Settings): String? {
        if (!settings.spoofEnabled) return null
        val address = settings.address.trim()
        val entered = settings.spoofDomain.trim()
        val spoof = if (isIpLiteral(address)) {
            entered.takeUnless { it.isEmpty() || isIpLiteral(it) } ?: return null
        } else {
            entered.ifEmpty { address }
        }
        val worker = settings.workerDomain?.trim().orEmpty().ifEmpty { address }
        return spoof.takeUnless { it.equals(worker, ignoreCase = true) }
    }

    /**
     * Magic V2Ray's `policygroup://` uri (Control API level 3): Xray balances connections between
     * [members] in turn. The group only exists for the session.
     */
    fun buildRoundRobinUri(members: List<String>): String {
        val list = JSONArray(members).toString()
        val encoded = URLEncoder.encode(list, "UTF-8").replace("+", "%20")
        return "policygroup://localhost/?type=roundRobin&members=$encoded"
    }

    fun buildHop1Uri(settings: Hop1Settings): String {
        val address = settings.address.trim()
        require(address.isNotEmpty()) { "Hop1 address must not be empty" }

        // An IP Address is always the dial target. Otherwise the Spoof SNI domain is, when spoofing.
        val spoof = effectiveSpoof(settings)
        val connectTarget = if (isIpLiteral(address)) address else spoof ?: address
        // Cloudflare routes by SNI/Host, so both are always the Worker, whatever we dial.
        val worker = settings.workerDomain?.trim().orEmpty().ifEmpty { address }

        val q = StringBuilder()
            .append("encryption=").append(settings.encryption)
            .append("&security=tls")
            .append("&sni=").append(URLEncoder.encode(worker, "UTF-8"))
            .append("&fp=chrome")
            // XHTTP packet-up: one long GET down, numbered POSTs up.
            .append(if (settings.transport == TRANSPORT_XHTTP) "&type=xhttp&mode=packet-up&alpn=h2" else "&type=ws")
            .append("&host=").append(URLEncoder.encode(worker, "UTF-8"))
            .append("&path=").append(URLEncoder.encode(normalizePath(settings.path), "UTF-8").replace("+", "%20"))

        if (settings.transport == TRANSPORT_XHTTP) {
            q.append("&extra=").append(URLEncoder.encode(XHTTP_EXTRA, "UTF-8"))
        }

        if (spoof != null) {
            q.append("&spoof=").append(URLEncoder.encode(spoof, "UTF-8"))
            q.append("&spoofMethod=").append(URLEncoder.encode(settings.spoofMethod.ifBlank { "decoy222" }, "UTF-8"))
        }

        val fragment = URLEncoder.encode(settings.name, "UTF-8").replace("+", "%20")
        return "vless://${settings.uuid}@$connectTarget:443?$q#$fragment"
    }
}
