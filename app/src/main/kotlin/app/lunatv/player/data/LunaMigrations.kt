package app.lunatv.player.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object LunaMigrations {
    val FROM_1_TO_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS `catalog_runs` (
                `sourceId` TEXT NOT NULL, `requestedGeneration` TEXT, `publishedGeneration` TEXT,
                `entries` INTEGER NOT NULL, `skipped` INTEGER NOT NULL, `unsupported` INTEGER NOT NULL,
                `headerNonce` BLOB, `headerCiphertext` BLOB, PRIMARY KEY(`sourceId`),
                FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS `catalog_entries` (
                `sourceId` TEXT NOT NULL, `generation` TEXT NOT NULL, `ordinal` INTEGER NOT NULL,
                `nonce` BLOB NOT NULL, `ciphertext` BLOB NOT NULL,
                PRIMARY KEY(`sourceId`, `generation`, `ordinal`),
                FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        }
    }
    val FROM_2_TO_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS `library_entries` (
                `sourceId` TEXT NOT NULL, `kind` TEXT NOT NULL, `mediaKey` TEXT NOT NULL,
                `nonce` BLOB NOT NULL, `ciphertext` BLOB NOT NULL,
                `favoriteAt` INTEGER, `watchedAt` INTEGER, PRIMARY KEY(`sourceId`, `kind`, `mediaKey`),
                FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        }
    }
}
