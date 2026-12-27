package com.huskydg.serverless.net

import java.net.InetAddress
import java.net.URLEncoder
import java.util.regex.Pattern

/**
 * Builds the Hop-1 (Cloudflare Worker) VLESS URI.
 *
 * `sni` and the WebSocket `host` header are MANDATORY: they are always the worker's own
 * [Hop1Settings.address], never the Spoof SNI value — Cloudflare's edge routes the request
 * by SNI/Host, so sending anything else there breaks the connection.
 *
 * The connect target (the `address:port` the client actually dials, i.e. the part before
 * `@` in the URI) and the Spoof SNI value are treated as the same thing: when Spoof SNI is
 * on and [Hop1Settings.address] is a domain (not an IP literal), the client dials the Spoof
 * SNI domain instead of the worker's own address (domain fronting), while still sending the
 * worker's real address as `sni`/`host`. Left blank, Spoof SNI defaults to
 * [Hop1Settings.address] itself, so the client dials the worker directly — today's behavior.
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

    /**
     * Example output:
     *  domain, Spoof SNI set:    vless://<uuid>@<spoofDomain>:443?encryption=none&security=tls
     *                            &sni=<address>&fp=chrome&type=ws&host=<address>&path=%2F
     *                            &spoof=<spoofDomain>&spoofMethod=decoy222#Hop1-CF
     *  Spoof SNI blank, or equal to the address / Worker domain: same as the IP form below.
     *  IP:                       vless://<uuid>@<address>:443?encryption=none&security=tls
     *                            &sni=<address>&fp=chrome&type=ws&host=<address>&path=%2F#Hop1-CF
     *                            (no spoof params at all, no fronting — no domain to spoof)
     */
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

        val q = StringBuilder()
            .append("encryption=none")
            .append("&security=tls")
            .append("&sni=").append(URLEncoder.encode(address, "UTF-8"))
            .append("&fp=chrome")
            .append("&type=ws")
            .append("&host=").append(URLEncoder.encode(address, "UTF-8"))
            .append("&path=%2F")

        if (useSpoof) {
            q.append("&spoof=").append(URLEncoder.encode(connectTarget, "UTF-8"))
            q.append("&spoofMethod=").append(URLEncoder.encode(settings.spoofMethod.ifBlank { "decoy222" }, "UTF-8"))
        }

        return "vless://${settings.uuid}@$connectTarget:443?$q#Hop1-CF"
    }
}
