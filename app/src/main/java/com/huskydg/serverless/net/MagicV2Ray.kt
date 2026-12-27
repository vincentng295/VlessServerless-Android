package com.huskydg.serverless.net

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONObject

/**
 * Kotlin port of the Magic V2Ray external Control API client (levels 1-4), following
 * `Magic_V2Ray-API-example`'s `MagicV2Ray.java` 1:1 in behaviour. This app connects with the
 * Worker's single VLESS uri, replacing the node selected by the user for the length of the session. Nothing here changes the user's own saved nodes.
 */
object MagicV2Ray {

    const val PKG = "com.huskydg.magicv2ray"

    private const val ACTION_CONNECT = "com.huskydg.magicv2ray.action.CONNECT"
    private const val ACTION_DISCONNECT = "com.huskydg.magicv2ray.action.DISCONNECT"
    private const val AUTHORITY = "com.huskydg.magicv2ray.api"
    private val PROVIDER: Uri = Uri.parse("content://$AUTHORITY")
    private const val METHOD_INFO = "getInfo"
    private const val METHOD_STATE = "getState"
    const val EVENT_STATE_CHANGED = "com.huskydg.magicv2ray.event.STATE_CHANGED"

    data class Info(
        var installed: Boolean = false,
        var versionName: String = "",
        var apiLevel: Int = 0,
        var mode: String = "",
        var connected: Boolean = false,
        var stateKnown: Boolean = false,
        var sessionActive: Boolean = false,
        var sessionName: String = "",
        var raw: JSONObject = JSONObject()
    ) {
        fun has(feature: String): Boolean {
            val api = raw.optJSONObject("api") ?: return false
            val features = api.optJSONArray("features") ?: return false
            for (i in 0 until features.length()) {
                if (feature == features.optString(i)) return true
            }
            return false
        }
    }

    /** Blocking — call from a background thread/coroutine, never the main thread. */
    fun info(context: Context): Info {
        val out = Info()
        try {
            val pi = context.packageManager.getPackageInfo(PKG, 0)
            out.installed = true
            out.versionName = pi.versionName ?: ""
        } catch (e: PackageManager.NameNotFoundException) {
            return out
        }
        val b = callProvider(context, METHOD_INFO) ?: return out
        try {
            val j = JSONObject(b.getString("json", "{}"))
            out.raw = j
            out.versionName = j.optString("versionName", out.versionName)
            out.apiLevel = j.optJSONObject("api")?.optInt("level") ?: 0
            out.mode = j.optString("mode")
            j.optJSONObject("state")?.let { st ->
                out.connected = st.optBoolean("connected")
                out.stateKnown = st.optBoolean("known")
                st.optJSONObject("session")?.let { s ->
                    out.sessionActive = s.optBoolean("active")
                    out.sessionName = s.optString("name")
                }
            }
        } catch (e: Exception) {
            // keep whatever was parsed so far
        }
        return out
    }

    /** Blocking. Null = Magic V2Ray can't say (not installed, too old, state unknown). */
    fun state(context: Context): Boolean? {
        val b = callProvider(context, METHOD_STATE) ?: return null
        if (!b.getBoolean("known", false)) return null
        return b.getBoolean("connected", false)
    }

    private fun callProvider(context: Context, method: String): Bundle? {
        return try {
            context.contentResolver.call(PROVIDER, method, null, null)
        } catch (e: RuntimeException) {
            null
        }
    }

    /** True if Magic V2Ray is installed and recognizes the connect action. Main thread is fine. */
    fun available(activity: Activity): Boolean {
        val i = Intent(ACTION_CONNECT).setPackage(PKG)
        return i.resolveActivity(activity.packageManager) != null
    }

    /**
     * Connect with an explicit intent (lets Magic V2Ray know who's calling, required for a
     * confirmation dialog that can later be set to "Always allow" for this app).
     * @param uri A node uri, `freedom://localhost`, or null to keep the node the
     *            user currently has selected (only meaningful together with overrides, unused here).
     */
    fun connectByIntent(activity: Activity, uri: String?, name: String): Boolean {
        val i = Intent(ACTION_CONNECT).setPackage(PKG).putExtra("name", name)
        if (uri != null) i.putExtra("uri", uri)
        return start(activity, i)
    }

    /** Magic V2Ray asks the user before adding anything. */
    fun importSubscription(activity: Activity, url: String): Boolean {
        val link = Uri.parse("magicv2ray://install-config").buildUpon()
            .appendQueryParameter("url", url).build()
        return start(activity, Intent(Intent.ACTION_VIEW, link).setPackage(PKG))
    }

    fun disconnect(activity: Activity): Boolean {
        return start(activity, Intent(ACTION_DISCONNECT).setPackage(PKG))
    }

    private fun start(activity: Activity, intent: Intent): Boolean {
        return try {
            activity.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    data class StateEvent(
        val connected: Boolean,
        val reason: String,
        val session: Boolean,
        val sessionName: String,
        val caller: String,
        val mode: String,
        val time: Long,
        val seq: Long
    )

    fun parse(intent: Intent?): StateEvent? {
        if (intent == null || intent.action != EVENT_STATE_CHANGED) return null
        return StateEvent(
            connected = intent.getBooleanExtra("connected", false),
            reason = intent.getStringExtra("reason") ?: "",
            session = intent.getBooleanExtra("session", false),
            sessionName = intent.getStringExtra("sessionName") ?: "",
            caller = intent.getStringExtra("caller") ?: "",
            mode = intent.getStringExtra("mode") ?: "",
            time = intent.getLongExtra("time", 0),
            seq = intent.getLongExtra("seq", 0)
        )
    }

    fun listen(context: Context, listener: (StateEvent) -> Unit): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            private var lastSeq = -1L
            private var lastTime = -1L
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val e = parse(intent) ?: return
                if (e.seq == lastSeq && e.time == lastTime) return
                lastSeq = e.seq
                lastTime = e.time
                listener(e)
            }
        }
        val filter = IntentFilter(EVENT_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        return receiver
    }

    fun unlisten(context: Context, receiver: BroadcastReceiver?) {
        if (receiver == null) return
        try {
            context.unregisterReceiver(receiver)
        } catch (e: IllegalArgumentException) {
            // already unregistered
        }
    }
}
