package com.huskydg.serverless.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.huskydg.serverless.net.HopUriBuilder
import java.util.UUID

/**
 * All secrets (API tokens, Worker UUIDs and settings) live only on this device, Keystore-backed.
 * Nothing is sent anywhere except to the Cloudflare API by this app itself.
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

    var onboardingDone: Boolean
        get() = prefs.getBoolean("onboarding_done", false)
        set(v) = prefs.edit().putBoolean("onboarding_done", v).apply()

    fun load(): AppData = prefs.getString("app_data", null)?.let { AppData.fromJson(it) }
        ?: migrateSingleWorker().also { save(it) }

    fun save(data: AppData) = prefs.edit().putString("app_data", data.toJson()).apply()

    /** Versions up to v3.3 kept one Worker in separate keys. The old keys are left in place. */
    private fun migrateSingleWorker(): AppData {
        fun text(key: String) = prefs.getString(key, null)
        val domain = text("worker_domain")
        // Nothing was ever deployed.
        if (domain == null && text("worker_path") == null) return AppData()
        val scriptName = text("worker_name") ?: domain?.substringBefore('.') ?: return AppData()
        val worker = Worker(
            id = UUID.randomUUID().toString(),
            name = scriptName,
            scriptName = scriptName,
            accountId = text("cf_account_id").orEmpty(),
            accountName = text("cf_account_name").orEmpty(),
            apiToken = text("cf_token").orEmpty(),
            uuid = text("hop1_uuid") ?: UUID.randomUUID().toString(),
            domain = domain,
            encryption = text("vless_encryption"),
            deployedPath = text("worker_path"),
            address = text("hop1_address")?.takeIf { it != domain }.orEmpty(),
            path = text("hop1_path") ?: HopUriBuilder.DEFAULT_PATH,
            masquerade = text("masquerade_url") ?: HopUriBuilder.DEFAULT_MASQUERADE,
            transport = text("transport") ?: HopUriBuilder.TRANSPORT_WS,
            spoofEnabled = prefs.getBoolean("spoof_enabled", true),
            spoofDomain = text("spoof_domain").orEmpty(),
            spoofMethod = text("spoof_method") ?: "decoy222"
        )
        return AppData(listOf(worker), worker.id)
    }
}
