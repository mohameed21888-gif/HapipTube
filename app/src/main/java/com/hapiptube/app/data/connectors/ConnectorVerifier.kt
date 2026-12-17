package com.hapiptube.app.data.connectors

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Checks connector signatures (D-016 item 4). ECDSA P-256 + SHA-256 works on every Android version (Ed25519 needs
 * API 33). The public key ships inside the APK (assets/connector_pubkey.pem); the matching PRIVATE key is a secret that
 * lives only with the developer and is NOT the APK signing key, so one leak never compromises the other.
 * Until a real key is placed there, updates are rejected and only the connectors bundled in the APK are used.
 */
object ConnectorVerifier {

    /** [asset] is the PEM file under assets/: connectors use "connector_pubkey.pem", the engine pack its own "engine_pubkey.pem". */
    fun loadPublicKey(context: Context, asset: String = "connector_pubkey.pem"): PublicKey? = try {
        val pem = context.assets.open(asset).bufferedReader().use { it.readText() }
        if (pem.contains("PLACEHOLDER", ignoreCase = true)) {
            null
        } else {
            val body = pem.lines().filter { !it.startsWith("-----") }.joinToString("").trim()
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(body, Base64.DEFAULT)))
        }
    } catch (e: Exception) {
        null
    }

    fun verify(key: PublicKey, data: ByteArray, signatureBase64: String): Boolean = try {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(data)
            verify(Base64.decode(signatureBase64.trim(), Base64.DEFAULT))
        }
    } catch (e: Exception) {
        false
    }
}
