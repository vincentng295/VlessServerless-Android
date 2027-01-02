package com.huskydg.serverless.net

import com.huskydg.serverless.data.Worker
import java.util.Base64

/** The subscription Worker: the app builds the links and the Worker only serves them. */
object SubScript {

    /** Every ready Worker on both transports, its selected one first. */
    fun links(workers: List<Worker>): String = workers.flatMap { w ->
        val order = listOf(HopUriBuilder.TRANSPORT_WS, HopUriBuilder.TRANSPORT_XHTTP)
            .sortedByDescending { it == w.transport }
        order.mapNotNull { t ->
            val label = if (t == HopUriBuilder.TRANSPORT_XHTTP) "XHTTP" else "WS"
            w.linkSettings(t, "${w.name} $label")?.let { HopUriBuilder.buildHop1Uri(it) }
        }
    }.joinToString("") { "$it\n" }

    /** The links are embedded in the script because a Worker variable is limited to a few KB. */
    fun module(links: String): String {
        val body = Base64.getEncoder().encodeToString(links.toByteArray(Charsets.UTF_8))
        return """
            |const BODY = "$body";
            |export default {
            |  fetch(request, env) {
            |    const { pathname } = new URL(request.url);
            |    const headers = { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" };
            |    if (pathname === "/sub/" + env.SUB_TOKEN) return new Response(BODY, { headers });
            |    if (pathname === "/_test/" + env.SUB_TOKEN) return new Response("OK", { headers });
            |    return new Response("Not found", { status: 404 });
            |  },
            |};
            |""".trimMargin()
    }
}
