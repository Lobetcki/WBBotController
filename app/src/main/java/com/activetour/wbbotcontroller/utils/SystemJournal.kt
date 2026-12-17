package com.activetour.wbbotcontroller.utils

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel

object SystemJournal {
    private val retentionMillis = TimeUnit.DAYS.toMillis(3)
    private const val MAX_ENTRIES = 10_000
    private val telegramToken = Regex("\\b[0-9]{6,}:[A-Za-z0-9_-]{20,}\\b")
    private val bearerToken = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+=*")
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile
    private var storage: Storage? = null

    @Volatile
    var revision = 0L
        private set

    data class Entry(
        val id: Long,
        val time: Long,
        val priority: Int,
        val message: String
    )

    fun initialize(context: Context) {
        val database = Storage(context.applicationContext)
        storage = database
        writer.execute {
            safely {
                database.prune(database.writableDatabase)
                PreferencesManager(context).migrateBotErrors()
            }
        }
    }

    fun redact(message: String): String = storage?.redact(message) ?: message

    private data class PendingMessage(
        val priority: Int,
        val tag: String,
        val text: String,
        val time: Long,
        val outgoing: Boolean = false,
        val userVisible: Boolean = false
    )

    @Volatile
    private var foregroundMessages: Channel<PendingMessage>? = null

    suspend fun showMessages(show: suspend (String) -> Unit) {
        val queue = Channel<PendingMessage>(capacity = 32, onUndeliveredElement = ::save)
        foregroundMessages = queue
        try {
            for (message in queue) {
                try {
                    show(message.text.lineSequence().first().take(240))
                } finally {
                    save(message)
                }
            }
        } finally {
            if (foregroundMessages === queue) foregroundMessages = null
            queue.cancel()
        }
    }

    fun record(priority: Int, tag: String, safeMessage: String) {
        save(PendingMessage(priority, tag, safeMessage, System.currentTimeMillis()))
    }

    internal fun recordVisible(text: String) {
        save(PendingMessage(Log.INFO, "Журнал", redact(text), System.currentTimeMillis(), userVisible = true))
    }

    fun publish(notice: UserJournalMessage) = publish(notice.text, notice.warning)

    internal fun publish(text: String, warning: Boolean) {
        val priority = if (warning) Log.WARN else Log.INFO
        val message = PendingMessage(priority, "Журнал", redact(text), System.currentTimeMillis(), userVisible = true)
        if (foregroundMessages?.trySend(message)?.isSuccess != true) save(message)
    }

    private fun isMenuOrCancellation(text: String): Boolean =
        text in setOf("Меню", "Меню:", "Действие отменено.", "❌ Действие отменено", "❌ *Действие отменено.*")

    internal fun recordOutgoing(
        messenger: String,
        chatId: String,
        threadId: Int,
        text: String,
        fileName: String? = null
    ) {
        if (fileName == null && isMenuOrCancellation(text)) return
        val content = buildString {
            append("Отправлено в чат $chatId")
            if (threadId > 0) append(", тема $threadId")
            if (fileName != null) append("\nДокумент: $fileName")
            if (text.isNotBlank()) append("\n$text")
        }
        save(PendingMessage(Log.INFO, messenger, redact(content), System.currentTimeMillis(), outgoing = true))
    }

    private fun save(message: PendingMessage) {
        val database = storage ?: return
        writer.execute {
            safely {
                val db = database.writableDatabase
                val values = ContentValues().apply {
                    put("time", message.time)
                    put("priority", message.priority)
                    put("tag", message.tag)
                    put("user_visible", if (message.userVisible) 1 else 0)
                    put("message", if (message.outgoing) message.text else message.text.take(4_000))
                }
                db.insertOrThrow("messages", null, values)
                database.prune(db)
                if (message.userVisible) revision++
            }
        }
    }

    suspend fun entries(): List<Entry> = withContext(Dispatchers.IO) {
        val database = storage ?: return@withContext emptyList()
        val db = database.writableDatabase
        database.prune(db)
        db.rawQuery(
            "SELECT id, time, priority, message FROM messages WHERE user_visible = 1 ORDER BY time DESC, id DESC",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Entry(cursor.getLong(0), cursor.getLong(1), cursor.getInt(2), cursor.getString(3)))
                }
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val database = storage ?: return@withContext
        writer.submit {
            database.writableDatabase.delete("messages", "user_visible = 1", null)
            revision++
        }.get()
        Unit
    }

    private fun safely(action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            Log.e("SystemJournal", "Не удалось записать системное сообщение", e)
        }
    }

    private class Storage(context: Context) : SQLiteOpenHelper(
        context, File(context.noBackupFilesDir, "system_messages.db").absolutePath, null, 2
    ) {
        private val prefs = context.getSharedPreferences("bot_prefs", Context.MODE_PRIVATE)

        fun redact(message: String): String {
            return prefs.all.asSequence()
                .filter { (key, value) -> key.contains("token", ignoreCase = true) && value is String }
                .map { (_, value) -> (value as String).trim() }
                .filter { it.isNotEmpty() }
                .sortedByDescending { it.length }
                .fold(message) { text, token -> text.replace(token, "[скрыто]") }
                .replace(telegramToken, "[скрыто]")
                .replace(bearerToken, "Bearer [скрыто]")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    time INTEGER NOT NULL,
                    priority INTEGER NOT NULL,
                    tag TEXT NOT NULL,
                    message TEXT NOT NULL,
                    user_visible INTEGER NOT NULL DEFAULT 0
                )"""
            )
            db.execSQL("CREATE INDEX messages_time ON messages(time)")
            createVisibilityIndex(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE messages ADD COLUMN user_visible INTEGER NOT NULL DEFAULT 0")
                createVisibilityIndex(db)
            }
        }

        private fun createVisibilityIndex(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX messages_visibility ON messages(user_visible, id)")
        }

        fun prune(db: SQLiteDatabase) {
            val cutoff = System.currentTimeMillis() - retentionMillis
            db.delete("messages", "time <= ?", arrayOf(cutoff.toString()))
            for (visibility in 0..1) {
                db.execSQL(
                    """DELETE FROM messages WHERE user_visible = ? AND id <
                       (SELECT id FROM messages WHERE user_visible = ? ORDER BY id DESC LIMIT 1 OFFSET ?)""",
                    arrayOf(visibility, visibility, MAX_ENTRIES - 1)
                )
            }
        }
    }
}
