package com.huskydg.serverless.net

import android.util.Base64
import com.google.crypto.tink.subtle.X25519

/** A fresh VLESS Encryption pair: [decryption] goes to the Worker, [encryption] into the client link. */
class VlessKeys private constructor(val decryption: String, val encryption: String) {
    companion object {
        fun generate(): VlessKeys {
            val private = X25519.generatePrivateKey()
            fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            return VlessKeys(
                "mlkem768x25519plus.native.0s.${b64(private)}",
                "mlkem768x25519plus.native.1rtt.${b64(X25519.publicFromPrivate(private))}"
            )
        }
    }
}
