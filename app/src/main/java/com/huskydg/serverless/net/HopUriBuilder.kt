package com.huskydg.serverless.net

import java.net.InetAddress
import java.net.URLEncoder
import java.util.regex.Pattern

/**
 * Builds the Worker's VLESS URI. `sni` and the WebSocket `host` are always the Worker domain.
 * The dial target (before the `:443`) is the Address, or the Spoof SNI domain when spoofing.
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

    data class Hop1Settings(
        val address: String,
        val uuid: String,
        /** Only consulted when [address] is a domain; ignored for IP literals. */
        val spoofEnabled: Boolean,
        /** Defaults to [address] when blank. */
        val spoofDomain: String,
        val spoofMethod: String,
        /** The deployed Worker's domain; spoofing it with itself is pointless. */
        val workerDomain: String? = null
    )

    fun buildHop1Uri(settings: Hop1Settings): String {
        val address = settings.address.trim()
        require(address.isNotEmpty()) { "Hop1 address must not be empty" }
        val isIp = isIpLiteral(address)

        // The connect target (what the client actually dials) and the Spoof SNI value are
        // the same field. Defaults to `address` (direct connection, no fronting) when blank,
        // disabled, or when `address` is an IP literal (nothing to spoof).
        // Spoofing only applies when the Spoof SNI differs from both the address and the Worker domain.
        val spoof = settings.spoofDomain.trim()
        val useSpoof = !isIp && settings.spoofEnabled && spoof.isNotEmpty() &&
            !spoof.equals(address, ignoreCase = true) &&
            !spoof.equals(settings.workerDomain, ignoreCase = true)
        val connectTarget = if (useSpoof) spoof else address
        // Cloudflare routes by SNI/Host, so both are always the Worker, whatever we dial.
        val worker = settings.workerDomain?.trim().orEmpty().ifEmpty { address }

        val q = StringBuilder()
            .append("encryption=none")
            .append("&security=tls")
            .append("&sni=").append(URLEncoder.encode(worker, "UTF-8"))
            .append("&fp=chrome")
            .append("&type=ws")
            .append("&host=").append(URLEncoder.encode(worker, "UTF-8"))
            .append("&path=%2F")

        if (useSpoof) {
            q.append("&spoof=").append(URLEncoder.encode(connectTarget, "UTF-8"))
            q.append("&spoofMethod=").append(URLEncoder.encode(settings.spoofMethod.ifBlank { "decoy222" }, "UTF-8"))
        }

        return "vless://${settings.uuid}@$connectTarget:443?$q#Hop1-CF"
    }
}
