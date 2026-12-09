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
        val tag: String,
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
        val outgoing: Boolean = false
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
        val message = PendingMessage(priority, tag, safeMessage, System.currentTimeMillis())
        if (priority >= Log.INFO && safeMessage.isNotBlank() &&
            foregroundMessages?.trySend(message)?.isSuccess == true
        ) return
        save(message)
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
                    put("message", if (message.outgoing) message.text else message.text.take(4_000))
                }
                db.insertOrThrow("messages", null, values)
                database.prune(db)
                revision++
            }
        }
    }

    suspend fun entries(): List<Entry> = withContext(Dispatchers.IO) {
        val database = storage ?: return@withContext emptyList()
        val db = database.writableDatabase
        database.prune(db)
        db.rawQuery(
            "SELECT id, time, priority, tag, message FROM messages ORDER BY time DESC, id DESC",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val tag = cursor.getString(3)
                    val message = cursor.getString(4)
                    if ((tag == "Telegram" || tag == "MAX") && message.startsWith("Отправлено в чат ") &&
                        isMenuOrCancellation(message.substringAfter('\n', ""))
                    ) continue
                    if (tag == "TelegramBotService" && message.endsWith("data=cmd_cancel")) continue
                    add(Entry(cursor.getLong(0), cursor.getLong(1), cursor.getInt(2), tag, message))
                }
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val database = storage ?: return@withContext
        writer.submit {
            database.writableDatabase.delete("messages", null, null)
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
        context, File(context.noBackupFilesDir, "system_messages.db").absolutePath, null, 1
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
                    message TEXT NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX messages_time ON messages(time)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        fun prune(db: SQLiteDatabase) {
            val cutoff = System.currentTimeMillis() - retentionMillis
            db.delete("messages", "time <= ?", arrayOf(cutoff.toString()))
            db.execSQL(
                "DELETE FROM messages WHERE id < (SELECT id FROM messages ORDER BY time DESC, id DESC LIMIT 1 OFFSET ?)",
                arrayOf(MAX_ENTRIES - 1)
            )
        }
    }
}
