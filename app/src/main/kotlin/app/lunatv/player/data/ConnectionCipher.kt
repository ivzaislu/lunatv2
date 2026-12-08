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
internal class ConnectionCipher(
    private val encryptPayload: ((String, ByteArray) -> EncryptedPayload)? = null,
    private val decryptPayload: ((String, ByteArray, ByteArray) -> ByteArray)? = null
) {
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
        val fields = mapOf("username" to connection.username, "password" to connection.password)
        val encrypted = if (fields.values.all { it.isEmpty() }) null else {
            val bytes = JSONObject(fields).toString().toByteArray(Charsets.UTF_8)
            try { sealBytes("credentials.v4\u0000$id", bytes) } finally { bytes.fill(0) }
        }
        return ConnectionRow(id, connection.endpoint, connection.userAgent, connection.epgUrl,
            connection.liveFormat, connection.epgShiftMinutes, encrypted?.nonce, encrypted?.ciphertext,
            mac = connection.mac, portalKey = connection.portalKey, serial = connection.serial,
            deviceId = connection.deviceId, deviceId2 = connection.deviceId2, signature = connection.signature)
    }

    internal fun sealBytes(aad: String, data: ByteArray): EncryptedPayload {
        encryptPayload?.let { return it(aad, data) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return EncryptedPayload(cipher.iv, cipher.doFinal(data))
    }

    fun openBytes(aad: String, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        decryptPayload?.let { return it(aad, nonce, ciphertext) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    fun open(row: ConnectionRow): Connection {
        require((row.nonce == null) == (row.ciphertext == null))
        val data = if (row.nonce != null && row.ciphertext != null)
            openBytes("credentials.v4\u0000${row.sourceId}", row.nonce, row.ciphertext) else null
        try {
            val json = if (data == null) JSONObject() else JSONObject(data.toString(Charsets.UTF_8))
            return Connection(row.endpoint, json.optString("username"), json.optString("password"),
                row.mac, row.portalKey, row.userAgent, row.epgUrl,
                row.serial, row.deviceId, row.deviceId2,
                row.signature, row.liveFormat, row.epgShiftMinutes)
        } finally { data?.fill(0) }
    }
}
