package com.hapiptube.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DownloadTaskEntity::class],
    version = 6,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun downloadTaskDao(): DownloadTaskDao

    companion object {
        /** v1 -> v2: batchId groups playlist downloads. Nullable TEXT, so existing rows stay valid with no backfill. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN batchId TEXT")
            }
        }

        /** v2 -> v3: chosen quality label + chosen stream key (resume support). Nullable TEXT, no backfill needed. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN quality TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN streamKey TEXT")
            }
        }

        /** v3 -> v4: direct media link + its request headers (in-app browser downloads). */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directUrl TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN directHeaders TEXT")
            }
        }

        /** v4 -> v5: thumbnail link for the lists. Nullable TEXT, no backfill (old rows simply show a placeholder). */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN thumbnailUrl TEXT")
            }
        }

        /** v5 -> v6: playlist folder/position/total, the chosen output format and audio language track. All nullable, no backfill. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN playlistName TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN playlistIndex INTEGER")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN playlistTotal INTEGER")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN outputFormat TEXT")
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN audioTrackId TEXT")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hapiptube.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build().also { INSTANCE = it }
            }
    }
}
