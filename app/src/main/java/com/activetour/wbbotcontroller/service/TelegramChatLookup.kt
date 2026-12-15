package com.activetour.wbbotcontroller.service

import com.activetour.wbbotcontroller.utils.PreferencesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.meta.api.methods.GetMe
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatMember
import org.telegram.telegrambots.meta.api.objects.User
import org.telegram.telegrambots.meta.exceptions.TelegramApiException

internal fun telegramBotDisplayName(bot: User): String {
    val name = listOfNotNull(bot.firstName, bot.lastName).joinToString(" ")
    return bot.userName?.let { "$name (@$it)" } ?: name
}

internal class TelegramChatLookup(private val prefs: PreferencesManager, private val token: String) {
    private val client = OkHttpTelegramClient(token)

    suspend fun refreshIdentityAndTitles(chatIds: Set<String>) = withContext(Dispatchers.IO) {
        try {
            prefs.saveTelegramBotName(token, telegramBotDisplayName(client.execute(GetMe())))
            for (chatId in chatIds) {
                try {
                    findChat(chatId, verifyMembership = false)
                } catch (_: TelegramApiException) {
                    // Keep the saved label when Telegram is unavailable.
                }
            }
        } catch (_: TelegramApiException) {
            // The app can show chat IDs and any saved names offline.
        }
    }

    suspend fun verify(chatId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            findChat(chatId, verifyMembership = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: TelegramApiException) {
            false
        }
    }

    private fun findChat(chatId: String, verifyMembership: Boolean): Boolean {
        if (prefs.getBotToken() != token || prefs.isTelegramChatBlocked(chatId)) return false
        val chat = client.execute(GetChat.builder().chatId(chatId).build())
        if (chat.type !in setOf("group", "supergroup", "private")) return false
        if (verifyMembership && chat.type != "private") {
            val botId = token.substringBefore(':').toLongOrNull() ?: return false
            val member = client.execute(GetChatMember.builder().chatId(chatId).userId(botId).build())
            if (member.status !in setOf("member", "administrator", "creator")) return false
        }
        val name = chat.title ?: listOfNotNull(chat.firstName, chat.lastName)
            .joinToString(" ").ifBlank { chat.userName.orEmpty() }
        prefs.rememberTelegramChat(token, chatId, name, chat.isForum == true)
        return prefs.getBotToken() == token && !prefs.isTelegramChatBlocked(chatId)
    }
}
