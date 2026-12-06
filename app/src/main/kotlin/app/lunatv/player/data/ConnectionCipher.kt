package app.lunatv.player.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.lunatv.core.Connection
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class EncryptedPayload(val nonce: ByteArray, val ciphertext: ByteArray) {
    override fun toString() = "EncryptedPayload(redacted)"
}

/** AAD binds the ciphertext to the source ID. */
internal class ConnectionCipher {
    private val alias = "luna.connection.v1"
    private var cachedKey: SecretKey? = null
    @Synchronized private fun key(create: Boolean): SecretKey {
        cachedKey?.let { return it }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { cachedKey = it; return it }
        check(create) { "Connection key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey().also { cachedKey = it }
    }

    fun seal(id: String, connection: Connection): ConnectionRow {
        val data = JSONObject().apply {
            put("endpoint", connection.endpoint)
            put("username", connection.username)
            put("password", connection.password)
            put("mac", connection.mac)
            put("portalKey", connection.portalKey)
            put("userAgent", connection.userAgent)
            put("epgUrl", connection.epgUrl)
            put("serial", connection.serial)
            put("deviceId", connection.deviceId)
            put("deviceId2", connection.deviceId2)
            put("signature", connection.signature)
            put("liveFormat", connection.liveFormat)
            put("epgShiftMinutes", connection.epgShiftMinutes)
        }.toString().toByteArray(Charsets.UTF_8)
        try {
            val encrypted = sealBytes(id, data)
            return ConnectionRow(id, encrypted.nonce, encrypted.ciphertext)
        } finally { data.fill(0) }
    }

    fun sealBytes(aad: String, data: ByteArray): EncryptedPayload {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return EncryptedPayload(cipher.iv, cipher.doFinal(data))
    }

    fun openBytes(aad: String, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    fun open(row: ConnectionRow): Connection {
        val data = openBytes(row.sourceId, row.nonce, row.ciphertext)
        try {
            val json = JSONObject(data.toString(Charsets.UTF_8))
            return Connection(json.getString("endpoint"), json.getString("username"), json.getString("password"),
                json.getString("mac"), json.getString("portalKey"), json.getString("userAgent"),
                json.optString("epgUrl"), json.optString("serial"), json.optString("deviceId"),
                json.optString("deviceId2"), json.optString("signature"), json.optString("liveFormat", "AUTO"),
                json.optInt("epgShiftMinutes", 0))
        } finally { data.fill(0) }
    }
}
