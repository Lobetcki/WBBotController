package com.activetour.wbbotcontroller.service

import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.meta.api.methods.send.SendMessage
import org.telegram.telegrambots.meta.exceptions.TelegramApiException

internal object TelegramChatNotices {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun send(
        prefs: PreferencesManager,
        chatId: String,
        topics: Set<Int>,
        message: String
    ) {
        val token = prefs.getBotToken()
        if (token.isBlank()) return
        val name = prefs.getChatTitle(false, chatId) ?: chatId
        scope.launch {
            if (prefs.getBotToken() != token) return@launch
            val client = OkHttpTelegramClient(token)
            for (topic in topics) {
                if (prefs.getBotToken() != token) return@launch
                val request = SendMessage.builder()
                    .chatId(chatId)
                    .text(message)
                    .apply { if (topic > 0) messageThreadId(topic) }
                    .build()
                try {
                    client.execute(request)
                    SystemJournal.recordOutgoing("Telegram", chatId, topic, message)
                } catch (_: TelegramApiException) {
                    val destination = if (topic > 0) "«$name», тема $topic" else "«$name»"
                    SystemJournal.recordVisible("Telegram не подтвердил доставку уведомления в чат $destination. «$message»")
                }
            }
        }
    }
}

internal fun reportTelegramChatUnavailable(prefs: PreferencesManager, chatId: String, title: String? = null) {
    val name = title ?: prefs.getChatTitle(false, chatId) ?: chatId
    if (prefs.markTelegramChatUnavailable(chatId, title)) {
        SystemJournal.recordVisible(
            "Чат Telegram «$name» (ID $chatId) недоступен. Бот больше не может отправлять туда сообщения."
        )
    }
}
