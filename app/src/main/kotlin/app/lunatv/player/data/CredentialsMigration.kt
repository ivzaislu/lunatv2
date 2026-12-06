package app.lunatv.player.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.lunatv.core.Connection
import org.json.JSONObject

/** One-time v4 conversion. Runtime catalog readers/writers never encrypt or decrypt headers. */
internal object CredentialsMigration {
    fun fromV4(cipher: ConnectionCipher = ConnectionCipher()): Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            for (column in listOf("mac", "portalKey", "serial", "deviceId", "deviceId2", "signature"))
                db.execSQL("ALTER TABLE connections ADD COLUMN `$column` TEXT NOT NULL DEFAULT ''")

            db.query("SELECT * FROM connections").use { rows ->
                fun text(name: String) = rows.getString(rows.getColumnIndexOrThrow(name))
                while (rows.moveToNext()) {
                    val id = text("sourceId")
                    val nonce = rows.getBlob(rows.getColumnIndexOrThrow("nonce"))
                    val ciphertext = rows.getBlob(rows.getColumnIndexOrThrow("ciphertext"))
                    require((nonce == null) == (ciphertext == null))
                    val clear = if (nonce != null && ciphertext != null)
                        cipher.openBytes("credentials.v4\u0000$id", nonce, ciphertext) else null
                    try {
                        val old = if (clear == null) JSONObject() else JSONObject(clear.toString(Charsets.UTF_8))
                        val connection = Connection(text("endpoint"), old.optString("username"), old.optString("password"),
                            old.optString("mac"), old.optString("portalKey"), text("userAgent"), text("epgUrl"),
                            old.optString("serial"), old.optString("deviceId"), old.optString("deviceId2"),
                            old.optString("signature"), text("liveFormat"),
                            rows.getInt(rows.getColumnIndexOrThrow("epgShiftMinutes")))
                        val current = cipher.seal(id, connection)
                        // Keep the source revision and all unrelated catalog/library data.
                        db.execSQL("""UPDATE connections SET mac = ?, portalKey = ?, serial = ?,
                            deviceId = ?, deviceId2 = ?, signature = ?, nonce = ?, ciphertext = ? WHERE sourceId = ?""",
                            arrayOf(current.mac, current.portalKey, current.serial, current.deviceId, current.deviceId2,
                                current.signature, current.nonce, current.ciphertext, id))
                    } finally { clear?.fill(0) }
                }
            }

            // Read a bounded batch before clearing its WHERE columns. Cursor-window refills
            // must not skip eligible rows while the filtered result set shrinks.
            data class Header(val id: String, val generation: String, val ordinal: Int,
                val publicJson: String, val nonce: ByteArray, val ciphertext: ByteArray)
            while (true) {
                val batch = db.query("""SELECT sourceId, generation, ordinal, headersJson, authNonce, authCiphertext
                    FROM catalog_entries WHERE authNonce IS NOT NULL OR authCiphertext IS NOT NULL
                    ORDER BY sourceId, generation, ordinal LIMIT 32""").use { rows ->
                    buildList {
                        while (rows.moveToNext()) {
                            val nonce = rows.getBlob(4)
                            val ciphertext = rows.getBlob(5)
                            require(nonce != null && ciphertext != null)
                            add(Header(rows.getString(0), rows.getString(1), rows.getInt(2), rows.getString(3),
                                nonce, ciphertext))
                        }
                    }
                }
                if (batch.isEmpty()) break
                for (row in batch) {
                    val public = JSONObject(row.publicJson)
                    require(public.keys().asSequence().none {
                        it.equals("Authorization", true) || it.equals("Cookie", true)
                    })
                    val clear = cipher.openBytes("catalog.auth.v4\u0000${row.id}\u0000${row.generation}\u0000${row.ordinal}",
                        row.nonce, row.ciphertext)
                    try {
                        val old = JSONObject(clear.toString(Charsets.UTF_8))
                        old.keys().forEach { key ->
                            require(key.equals("Authorization", true) || key.equals("Cookie", true))
                            public.put(key, old.getString(key))
                        }
                        db.execSQL("""UPDATE catalog_entries SET headersJson = ?, authNonce = NULL, authCiphertext = NULL
                            WHERE sourceId = ? AND generation = ? AND ordinal = ?""",
                            arrayOf(public.toString(), row.id, row.generation, row.ordinal))
                    } finally { clear.fill(0) }
                }
            }
        }
    }
}
