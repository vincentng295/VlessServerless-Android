package com.huskydg.serverless.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.UUID

/**
 * All secrets (Cloudflare API token, deployed Worker domain/UUID, Hop-1 spoof settings) live only on this device, Keystore-backed. Nothing is sent anywhere
 * except directly to the Cloudflare API by this app itself.
 */
class SecureStore(context: Context) {

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // ---- Cloudflare ----
    var cloudflareToken: String?
        get() = prefs.getString("cf_token", null)
        set(v) = prefs.edit().putString("cf_token", v).apply()

    var cloudflareAccountId: String?
        get() = prefs.getString("cf_account_id", null)
        set(v) = prefs.edit().putString("cf_account_id", v).apply()

    /** Display name of the Cloudflare account currently logged in, e.g. "me@example.com's Account". */
    var cloudflareAccountName: String?
        get() = prefs.getString("cf_account_name", null)
        set(v) = prefs.edit().putString("cf_account_name", v).apply()

    /** True once a Cloudflare token + account has been saved by a successful login. */
    val cloudflareLoggedIn: Boolean
        get() = cloudflareToken != null && cloudflareAccountId != null

    /** Forgets the saved Cloudflare token/account only. Deployed Worker info (domain, UUID) is kept. */
    fun clearCloudflareLogin() {
        prefs.edit()
            .remove("cf_token")
            .remove("cf_account_id")
            .remove("cf_account_name")
            .apply()
    }

    var workerName: String
        get() {
            val existing = prefs.getString("worker_name", null)
            if (existing != null) return existing
            // A deploy overwrites a Worker of the same name, so the default gets a random suffix.
            val fresh = "web-app-" + UUID.randomUUID().toString().take(6)
            workerName = fresh
            return fresh
        }
        set(v) = prefs.edit().putString("worker_name", v).apply()

    var workerDomain: String?
        get() = prefs.getString("worker_domain", null)
        set(v) = prefs.edit().putString("worker_domain", v).apply()

    var hop1Uuid: String
        get() {
            val existing = prefs.getString("hop1_uuid", null)
            if (existing != null) return existing
            val fresh = UUID.randomUUID().toString()
            hop1Uuid = fresh
            return fresh
        }
        set(v) = prefs.edit().putString("hop1_uuid", v).apply()

    /** Client-side VLESS Encryption string; null for Workers deployed without it. */
    var vlessEncryption: String?
        get() = prefs.getString("vless_encryption", null)
        set(v) = prefs.edit().putString("vless_encryption", v).apply()

    // ---- Hop1 spoof settings ----
    var hop1Address: String?
        get() = prefs.getString("hop1_address", null)
        set(v) = prefs.edit().putString("hop1_address", v).apply()

    /** As typed; null or blank means the default path. */
    var hop1Path: String?
        get() = prefs.getString("hop1_path", null)
        set(v) = prefs.edit().putString("hop1_path", v).apply()

    /** Path the deployed Worker expects; null for Workers that accept any path. */
    var workerPath: String?
        get() = prefs.getString("worker_path", null)
        set(v) = prefs.edit().putString("worker_path", v).apply()

    /** Website shown for a wrong path or UUID, as typed; applied on deploy. */
    var masqueradeUrl: String?
        get() = prefs.getString("masquerade_url", null)
        set(v) = prefs.edit().putString("masquerade_url", v).apply()

    /** "ws" or "xhttp"; only changes the client link. */
    var transport: String
        get() = prefs.getString("transport", null) ?: "ws"
        set(v) = prefs.edit().putString("transport", v).apply()

    var spoofEnabled: Boolean
        get() = prefs.getBoolean("spoof_enabled", true)
        set(v) = prefs.edit().putBoolean("spoof_enabled", v).apply()

    var spoofDomain: String?
        get() = prefs.getString("spoof_domain", null)
        set(v) = prefs.edit().putString("spoof_domain", v).apply()

    var spoofMethod: String
        get() = prefs.getString("spoof_method", null) ?: "decoy222"
        set(v) = prefs.edit().putString("spoof_method", v).apply()

    var onboardingDone: Boolean
        get() = prefs.getBoolean("onboarding_done", false)
        set(v) = prefs.edit().putBoolean("onboarding_done", v).apply()
}
