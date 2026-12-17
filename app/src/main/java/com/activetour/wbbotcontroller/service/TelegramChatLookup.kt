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
                    findChat(chatId, trackUnavailable = true)
                } catch (e: TelegramApiException) {
                    val reason = e.message.orEmpty()
                    if (prefs.getBotToken() == token && chatId.startsWith("-") &&
                        (reason.contains("chat not found", ignoreCase = true) ||
                            reason.contains("bot was kicked", ignoreCase = true) ||
                            reason.contains("bot is not a member", ignoreCase = true))
                    ) {
                        reportTelegramChatUnavailable(prefs, chatId)
                    }
                }
            }
        } catch (_: TelegramApiException) {
            // The app can show chat IDs and any saved names offline.
        }
    }

    suspend fun verify(chatId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            findChat(chatId, trackUnavailable = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: TelegramApiException) {
            false
        }
    }

    private fun findChat(chatId: String, trackUnavailable: Boolean): Boolean {
        if (prefs.getBotToken() != token || prefs.isTelegramChatBlocked(chatId)) return false
        val chat = client.execute(GetChat.builder().chatId(chatId).build())
        if (chat.type !in setOf("group", "supergroup", "private")) return false
        if (chat.type != "private") {
            val botId = token.substringBefore(':').toLongOrNull() ?: return false
            val member = client.execute(GetChatMember.builder().chatId(chatId).userId(botId).build())
            if (member.status in setOf("left", "kicked")) {
                if (trackUnavailable && prefs.getBotToken() == token) {
                    reportTelegramChatUnavailable(prefs, chatId, chat.title)
                }
                return false
            }
            if (member.status !in setOf("member", "administrator", "creator")) return false
        }
        val name = chat.title ?: listOfNotNull(chat.firstName, chat.lastName)
            .joinToString(" ").ifBlank { chat.userName.orEmpty() }
        if (prefs.getBotToken() != token) return false
        prefs.markTelegramChatAvailable(chatId)
        prefs.rememberTelegramChat(token, chatId, name, chat.isForum == true)
        return prefs.getBotToken() == token && !prefs.isTelegramChatBlocked(chatId)
    }
}
