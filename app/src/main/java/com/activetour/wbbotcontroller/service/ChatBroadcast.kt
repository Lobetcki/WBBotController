package com.activetour.wbbotcontroller.service

import com.activetour.wbbotcontroller.utils.AppLog as Log
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.meta.api.methods.send.SendDocument
import org.telegram.telegrambots.meta.api.methods.send.SendMessage
import org.telegram.telegrambots.meta.api.objects.InputFile

/** Sends shared order and supply updates to configured chats across messengers. */
internal class ChatBroadcast(private val prefs: PreferencesManager) {
    private val telegramToken = prefs.getBotToken()
    private val maxToken = prefs.getMaxBotToken()
    private val telegram by lazy { OkHttpTelegramClient(telegramToken) }
    private val max by lazy { MaxBotClient(maxToken) }

    private val wbRoutingGeneration = prefs.getWbRoutingGeneration()

    val telegramOrders = prefs.getOrdersChatIds().associateWith(prefs::getOrdersThreadId)
    val telegramSupplies = prefs.getSupplyChatIds().associateWith(prefs::getSupplyThreadId)
    val maxOrders = if (MaxBotClient.AVAILABLE) prefs.getMaxOrdersChats() else emptyMap()
    val maxSupplies = if (MaxBotClient.AVAILABLE) prefs.getMaxSupplyChats() else emptyMap()

    suspend fun sendMaxBotStatus(text: String): Boolean =
        sendToAll((maxOrders.toList() + maxSupplies.toList()).toSet(), "MAX", maxToken) { chat, topic ->
            max.sendMessage(chat, text, topic)
        }

    suspend fun sendMaxOrders(text: String): Boolean =
        sendToAll(maxOrders.toList(), "MAX", maxToken) { chat, topic -> max.sendMessage(chat, text, topic) }

    suspend fun sendMaxSupplyDocument(file: File, caption: String): Boolean =
        sendToAll(maxSupplies.toList(), "MAX", maxToken) { chat, topic -> max.sendDocument(chat, file, caption, topic) }

    suspend fun sendTelegramOrders(text: String): Boolean = sendTelegramText(telegramOrders, text)

    private suspend fun sendTelegramText(destinations: Map<String, Int>, text: String): Boolean = withContext(Dispatchers.IO) {
        sendToAll(destinations.toList(), "Telegram", telegramToken) { chat, topic ->
            val request = SendMessage.builder()
                .chatId(chat).text(text).parseMode("Markdown")
                .apply { if (topic > 0) messageThreadId(topic) }
                .build()
            telegram.execute(request)
            SystemJournal.recordOutgoing("Telegram", chat, topic, text)
            true
        }
    }

    suspend fun sendTelegramSupplyDocument(file: File, caption: String): Boolean = withContext(Dispatchers.IO) {
        sendToAll(telegramSupplies.toList(), "Telegram", telegramToken) { chat, topic ->
            val request = SendDocument.builder()
                .chatId(chat).document(InputFile(file)).caption(caption)
                .apply { if (topic > 0) messageThreadId(topic) }
                .build()
            telegram.execute(request)
            SystemJournal.recordOutgoing("Telegram", chat, topic, caption, file.name)
            true
        }
    }

    private suspend fun sendToAll(
        destinations: Collection<Pair<String, Int>>,
        messenger: String,
        token: String,
        send: suspend (String, Int) -> Boolean
    ): Boolean {
        if (destinations.isEmpty()) return true
        if (token.isBlank()) {
            Log.w("Рассылка", "Не настроен токен $messenger. Рассылка в привязанные чаты невозможна.")
            return false
        }

        var allSent = true
        for ((chat, topic) in destinations) {
            if (wbRoutingGeneration != prefs.getWbRoutingGeneration()) return false
            val sent = try {
                send(chat, topic)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Рассылка", "Ошибка отправки в $messenger, чат $chat, тема $topic.", e)
                false
            }
            if (!sent) allSent = false
        }
        return allSent
    }
}
