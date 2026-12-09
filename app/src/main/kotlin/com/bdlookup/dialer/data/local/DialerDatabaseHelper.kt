package com.bdlookup.dialer.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class DialerDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS phone_cache (
                number TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                operator TEXT NOT NULL,
                source TEXT NOT NULL,
                cachedAt INTEGER NOT NULL,
                isSpam INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS blocked_numbers (
                number TEXT PRIMARY KEY,
                reason TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_lookups (
                number TEXT PRIMARY KEY,
                queuedAt INTEGER NOT NULL,
                attemptCount INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_phone_cache_cachedAt ON phone_cache(cachedAt DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE phone_cache ADD COLUMN isSpam INTEGER NOT NULL DEFAULT 0")
            }
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS pending_lookups (
                    number TEXT PRIMARY KEY,
                    queuedAt INTEGER NOT NULL,
                    attemptCount INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
        }
    }

    /**
     * Downgrades happen when an older build is reinstalled over a newer one. Every schema change so
     * far is additive (CREATE ... IF NOT EXISTS / ADD COLUMN), so keep the user's data instead of the
     * default behaviour of throwing and refusing to open the database.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    companion object {
        private const val DATABASE_NAME = "bd_dialer_local.db"
        private const val DATABASE_VERSION = 2
    }
}
