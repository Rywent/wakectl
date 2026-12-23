package dev.wakectl.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

internal data class CachedHostSystem(val address: String, val payload: String, val fetchedAt: Long)

@Singleton
internal class HostSystemCache @Inject constructor(@ApplicationContext context: Context) :
    SQLiteOpenHelper(context, "host_system.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE host_system (
                computer_id TEXT PRIMARY KEY NOT NULL,
                agent_address TEXT NOT NULL,
                payload TEXT NOT NULL,
                fetched_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    suspend fun read(computerId: String): CachedHostSystem? = withContext(Dispatchers.IO) {
        readableDatabase.query(
            "host_system", arrayOf("agent_address", "payload", "fetched_at"),
            "computer_id = ?", arrayOf(computerId), null, null, null,
        ).use { cursor ->
            if (cursor.moveToFirst()) CachedHostSystem(cursor.getString(0), cursor.getString(1), cursor.getLong(2))
            else null
        }
    }

    suspend fun save(computerId: String, snapshot: CachedHostSystem) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("computer_id", computerId)
            put("agent_address", snapshot.address)
            put("payload", snapshot.payload)
            put("fetched_at", snapshot.fetchedAt)
        }
        ensureActive()
        db.replaceOrThrow("host_system", null, values)
    }
}
