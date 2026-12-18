package com.activetour.wbbotcontroller.utils

import android.content.Context
import android.content.SharedPreferences

class PreferencesManager(context: Context) {
    companion object {
        /** Официальная инструкция Wildberries по выпуску и обновлению токена WB API. */
        const val WB_TOKEN_GUIDE_URL = "https://seller.wildberries.ru/instructions/ru/ru/material/how-to-create-update-or-delete-a-wb-api-token"

        /** Официальная инструкция Telegram по получению токена бота через BotFather. */
        const val TELEGRAM_TOKEN_GUIDE_URL = "https://core.telegram.org/bots/tutorial#obtain-your-bot-token"
    }

    private val prefs: SharedPreferences = context.getSharedPreferences("bot_prefs", Context.MODE_PRIVATE)

    /** Передаёт сообщение об ошибке бота в лог приложения. */
    fun reportBotError(message: String) {
        AppLog.e("Бот", message)
    }

    /** Переносит сохранённые ошибки из старых настроек в лог и удаляет прежний ключ. */
    internal fun migrateBotErrors() {
        prefs.getStringSet("bot_errors", emptySet()).orEmpty().forEach(::reportBotError)
        prefs.edit().remove("bot_errors").apply()
    }

    // ==================== Настройки Telegram ====================

    /** Возвращает сохранённый токен бота Telegram. */
    fun getBotToken(): String = TokenStorage.read(prefs, "bot_token")
    /** Сохраняет токен Telegram и очищает ожидающие заявки при смене бота. */
    fun setBotToken(token: String) {
        val saved = token.trim()
        val previous = getBotToken()
        if (saved == previous) return
        val editor = prefs.edit()
        TokenStorage.write(editor, "bot_token", saved)
        if (saved.substringBefore(':') != previous.substringBefore(':')) {
            prefs.all.keys.filter {
                it.startsWith(requestPrefix(false)) || it.startsWith("deferred_${requestPrefix(false)}")
            }.forEach { editor.remove(it) }
        }
        editor.apply()
    }

    /** Подписывает на изменение токена Telegram и возвращает функцию отписки. */
    fun observeTelegramTokenChanges(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "encrypted_bot_token") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // ==================== Темы Telegram ====================
//    fun getChatId(): String = prefs.getString("bot_id", "") ?: ""
//    fun setChatId(botId: String) = prefs.edit().putString("bot_id", botId).apply()

    /** Возвращает ID темы Telegram из общих настроек. */
    fun getMessageThreadId(): Int = prefs.getInt("message_thread_id", 0)
    /** Возвращает ID темы для указанного чата с учётом старых настроек. */
    fun getMessageThreadId(chatId: String): Int {
        val chatThreadKey = "message_thread_id_$chatId"
        if (prefs.contains(chatThreadKey)) return prefs.getInt(chatThreadKey, 0)

        val configuredChatId = prefs.getString("message_thread_chat_id", null)
        if (configuredChatId != null && configuredChatId != chatId) return 0

        // Резервная тема из общих настроек применяется только к группам и супергруппам.
        if ((chatId.toLongOrNull() ?: 0L) >= 0L) return 0
        return getMessageThreadId()
    }

    /** Сохраняет общий ID темы Telegram. */
    fun setMessageThreadId(threadId: Int) = prefs.edit()
        .putInt("message_thread_id", threadId)
        .remove("message_thread_chat_id")
        .apply()

    /** Сохраняет ID темы для указанного чата и обновляет общие настройки темы. */
    fun setMessageThreadId(chatId: String, threadId: Int) {
        val editor = prefs.edit().putInt("message_thread_id_$chatId", threadId)
        if (threadId > 0) {
            editor.putString("message_thread_chat_id", chatId)
                .putInt("message_thread_id", threadId)
        } else if (prefs.getString("message_thread_chat_id", null) == chatId) {
            editor.putInt("message_thread_id", 0)
                .remove("message_thread_chat_id")
        }
        editor.apply()
    }

    /** Сбрасывает темы чата и общую тему, если её ID совпадает с переданным. */
    fun clearMessageThreadId(chatId: String, threadId: Int) {
        val editor = prefs.edit().putInt("message_thread_id_$chatId", 0)
            .putInt("orders_thread_id_$chatId", 0)
            .putInt("supply_thread_id_$chatId", 0)
        if (prefs.getString("message_thread_chat_id", null) == chatId && getMessageThreadId() == threadId) {
            editor.putInt("message_thread_id", 0).remove("message_thread_chat_id")
        } else if (prefs.getString("message_thread_chat_id", null) == null && getMessageThreadId() == threadId) {
            editor.putInt("message_thread_id", 0)
        }
        editor.apply()
    }

    // ==================== Чаты и темы для заказов и поставок ====================

    /** Возвращает ID чатов Telegram с включённой рассылкой заказов. */
    fun getOrdersChatIds(): Set<String> {
        val botId = getBotId()
        val set = prefs.getStringSet("orders_chat_ids", emptySet()) ?: emptySet()
        val blocked = getBlockedTelegramChatIds()
        return set.filter { it.isNotBlank() && it != botId && it !in blocked }.toSet()
    }

    /** Добавляет чат Telegram в рассылку заказов. */
    fun addOrdersChatId(chatId: String) {
        if (chatId.isBlank()) return
        val botId = getBotId()
        if (botId.isNotEmpty() && chatId == botId) return
        val current = (prefs.getStringSet("orders_chat_ids", emptySet()) ?: emptySet()).toMutableSet()
        if (current.add(chatId)) {
            prefs.edit().putStringSet("orders_chat_ids", current).apply()
        }
        addChatId(chatId)
    }

    /** Возвращает ID чатов Telegram с включённой рассылкой документов поставок. */
    fun getSupplyChatIds(): Set<String> {
        val botId = getBotId()
        val set = prefs.getStringSet("supply_chat_ids", emptySet()) ?: emptySet()
        val blocked = getBlockedTelegramChatIds()
        return set.filter { it.isNotBlank() && it != botId && it !in blocked }.toSet()
    }

    /** Добавляет чат Telegram в рассылку документов поставок. */
    fun addSupplyChatId(chatId: String) {
        if (chatId.isBlank()) return
        val botId = getBotId()
        if (botId.isNotEmpty() && chatId == botId) return
        val current = (prefs.getStringSet("supply_chat_ids", emptySet()) ?: emptySet()).toMutableSet()
        if (current.add(chatId)) {
            prefs.edit().putStringSet("supply_chat_ids", current).apply()
        }
        addChatId(chatId)
    }

    /** Возвращает первый чат Telegram для заказов для совместимости со старым кодом. */
    fun getOrdersChatId(): String = getOrdersChatIds().firstOrNull() ?: ""

    /** Добавляет чат Telegram в список получателей заказов. */
    fun setOrdersChatId(chatId: String) {
        addOrdersChatId(chatId)
    }

    /** Возвращает первый чат Telegram для документов поставок для совместимости со старым кодом. */
    fun getSupplyChatId(): String = getSupplyChatIds().firstOrNull() ?: ""

    /** Добавляет чат Telegram в список получателей документов поставок. */
    fun setSupplyChatId(chatId: String) {
        addSupplyChatId(chatId)
    }

    /** Возвращает тему заказов первого привязанного чата или общую тему. */
    fun getOrdersThreadId(): Int {
        val chatId = getOrdersChatId()
        if (chatId.isNotEmpty()) {
            val key = "orders_thread_id_$chatId"
            if (prefs.contains(key)) return prefs.getInt(key, 0)
        }
        return prefs.getInt("orders_thread_id", getMessageThreadId())
    }

    /** Сохраняет общий ID темы заказов. */
    fun setOrdersThreadId(threadId: Int) {
        val editor = prefs.edit()
            .putInt("orders_thread_id", threadId)
            .putInt("message_thread_id", threadId)
        if (threadId == 0) {
            editor.remove("orders_thread_id")
        }
        editor.apply()
    }

    /** Возвращает ID темы заказов конкретного чата с учётом старых настроек. */
    fun getOrdersThreadId(chatId: String): Int {
        val key = "orders_thread_id_$chatId"
        if (prefs.contains(key)) return prefs.getInt(key, 0)
        if (prefs.contains("orders_thread_id")) return prefs.getInt("orders_thread_id", 0)
        return getMessageThreadId(chatId)
    }

    /** Включает рассылку заказов в чате и сохраняет ID её темы. */
    fun setOrdersThreadId(chatId: String, threadId: Int) {
        addOrdersChatId(chatId)
        val editor = prefs.edit()
            .putInt("orders_thread_id_$chatId", threadId)
            .putInt("orders_thread_id", threadId)
            .putInt("message_thread_id_$chatId", threadId)
        if (threadId > 0) {
            editor.putString("message_thread_chat_id", chatId)
                .putInt("message_thread_id", threadId)
        }
        editor.apply()
    }

    /** Возвращает тему поставок первого привязанного чата или общую тему. */
    fun getSupplyThreadId(): Int {
        val chatId = getSupplyChatId()
        if (chatId.isNotEmpty()) {
            val key = "supply_thread_id_$chatId"
            if (prefs.contains(key)) return prefs.getInt(key, 0)
        }
        return prefs.getInt("supply_thread_id", getMessageThreadId())
    }

    /** Сохраняет общий ID темы поставок. */
    fun setSupplyThreadId(threadId: Int) {
        val editor = prefs.edit().putInt("supply_thread_id", threadId)
        if (threadId == 0) {
            editor.remove("supply_thread_id")
        }
        editor.apply()
    }

    /** Возвращает ID темы документов поставок конкретного чата с учётом старых настроек. */
    fun getSupplyThreadId(chatId: String): Int {
        val key = "supply_thread_id_$chatId"
        if (prefs.contains(key)) return prefs.getInt(key, 0)
        if (prefs.contains("supply_thread_id")) return prefs.getInt("supply_thread_id", 0)
        return getMessageThreadId(chatId)
    }

    /** Включает рассылку документов в чате и сохраняет ID её темы. */
    fun setSupplyThreadId(chatId: String, threadId: Int) {
        addSupplyChatId(chatId)
        prefs.edit()
            .putInt("supply_thread_id_$chatId", threadId)
            .putInt("supply_thread_id", threadId)
            .apply()
    }


    // ==================== Подключённые чаты ====================
    /** Извлекает ID бота Telegram из сохранённого токена. */
    fun getBotId(): String {
        val token = getBotToken()
        return if (token.contains(":")) token.split(":").firstOrNull() ?: "" else ""
    }

    /** Возвращает сохранённый набор подключённых чатов Telegram. */
    fun getAllChatIds(): Set<String> {
        val botId = getBotId()
        val all = prefs.getStringSet("all_chat_ids", emptySet()) ?: emptySet()
        if (botId.isNotEmpty() && all.contains(botId)) {
            val cleaned = all.filter { it != botId }.toSet()
            prefs.edit().putStringSet("all_chat_ids", cleaned).apply()
            return cleaned
        }
        return all
    }

    /** Привязывает заказы и документы поставок к указанным чату и теме Telegram. */
    internal fun registerTelegramChat(chatId: String, threadId: Int): Boolean {
        if (chatId.isBlank() || chatId == getBotId() || isTelegramChatBlocked(chatId)) return false

        val editor = prefs.edit()
            .putStringSet("all_chat_ids", getAllChatIds() + chatId)
            .putStringSet("orders_chat_ids", prefs.getStringSet("orders_chat_ids", emptySet()).orEmpty() + chatId)
            .putStringSet("supply_chat_ids", prefs.getStringSet("supply_chat_ids", emptySet()).orEmpty() + chatId)
            .putInt("orders_thread_id_$chatId", threadId)
            .putInt("supply_thread_id_$chatId", threadId)
            .putInt("message_thread_id_$chatId", threadId)
            .putInt("orders_thread_id", threadId)
            .putInt("supply_thread_id", threadId)
            .putBoolean("welcome_sent", true)
        if (threadId > 0) {
            editor.putString("message_thread_chat_id", chatId)
                .putInt("message_thread_id", threadId)
        }
        return editor.commit()
    }

    /** Сохраняет ID в общем списке чатов Telegram. */
    fun addChatId(chatId: String) {
        if (chatId.isBlank()) return
        val botId = getBotId()
        if (botId.isNotEmpty() && chatId == botId) return

        val current = getAllChatIds().toMutableSet()
        if (current.add(chatId)) {
            prefs.edit().putStringSet("all_chat_ids", current).apply()
        }
    }

    /** Удаляет привязки чата Telegram, темы и данные об отключённых рассылках. */
    fun removeChatId(chatId: String) {
        prefs.edit()
            .remove(pausedRolePrefix(false, false) + chatId)
            .remove(pausedRolePrefix(false, true) + chatId)
            .putStringSet("all_chat_ids", getAllChatIds() - chatId)
            .putStringSet("orders_chat_ids", getOrdersChatIds() - chatId)
            .putStringSet("supply_chat_ids", getSupplyChatIds() - chatId)
            .remove("orders_thread_id_$chatId")
            .remove("supply_thread_id_$chatId")
            .remove("message_thread_id_$chatId")
            .remove("telegram_topics_$chatId")
            .apply()
    }

    /** Сохраняет признак наличия тем в чате Telegram. */
    fun setTelegramTopicSupport(chatId: String, supported: Boolean) {
        prefs.edit().putBoolean("telegram_topics_$chatId", supported).apply()
    }

    /** Отмечает поддержку тем в чате MAX, когда известен ненулевой ID темы. */
    fun markMaxTopicSupport(chatId: String, threadId: Int) {
        if (threadId > 0) prefs.edit().putBoolean("max_topics_$chatId", true).apply()
    }

    /** Возвращает сохранённый признак поддержки тем или определяет его по ID тем. */
    fun supportsChatTopics(isMax: Boolean, chatId: String, ordersTopic: Int?, supplyTopic: Int?): Boolean {
        val key = if (isMax) "max_topics_$chatId" else "telegram_topics_$chatId"
        return prefs.getBoolean(key, (ordersTopic ?: 0) > 0 || (supplyTopic ?: 0) > 0)
    }

    data class ChatBindingRequest(
        val chatId: String,
        val topic: Int,
        val supplyOnly: Boolean,
        val supportsTopics: Boolean,
        val title: String?,
        val sender: String?,
        val receivedAt: Long = 0L,
        val fromMembership: Boolean = false
    )

    /** Возвращает префикс ключей заявок для выбранного мессенджера. */
    private fun requestPrefix(isMax: Boolean) = if (isMax) "max_binding_request_" else "telegram_binding_request_"

    /** Формирует ключ заявки по мессенджеру, чату, теме и виду рассылки. */
    private fun requestKey(isMax: Boolean, request: ChatBindingRequest) =
        "${requestPrefix(isMax)}${request.chatId}_${request.topic}_${request.supplyOnly}"

    /** Сохраняет новую заявку на подключение чата или перенос документов. */
    fun requestChatBinding(isMax: Boolean, request: ChatBindingRequest): Boolean {
        if (!isMax && isTelegramChatBlocked(request.chatId)) return false
        val key = requestKey(isMax, request)
        val gson = com.google.gson.Gson()
        val pending = getChatBindingRequests(isMax)
        if (request.fromMembership && pending.any { it.chatId == request.chatId && !it.supplyOnly }) return false
        val provisional = if (!isMax && !request.supplyOnly && !request.fromMembership) {
            pending.firstOrNull { it.chatId == request.chatId && it.fromMembership }
        } else null
        val provisionalKey = provisional?.let { requestKey(isMax, it) }
        if (prefs.contains(key) && key != provisionalKey) return false
        val receivedAt = provisional?.receivedAt ?: maxOf(
            System.currentTimeMillis(), (pending.maxOfOrNull { it.receivedAt } ?: 0L) + 1
        )
        val editor = prefs.edit()
        if (provisionalKey != null && provisionalKey != key) {
            editor.remove(provisionalKey).remove("deferred_$provisionalKey")
        }
        editor.putString(key, gson.toJson(request.copy(receivedAt = receivedAt))).apply()
        if (key == provisionalKey) return false
        return true
    }

    /** Возвращает ожидающие заявки и при необходимости исключает отложенные. */
    fun getChatBindingRequests(isMax: Boolean, includeDeferred: Boolean = true): List<ChatBindingRequest> {
        val gson = com.google.gson.Gson()
        val entries = prefs.all
        return entries.filterKeys { key ->
            key.startsWith(requestPrefix(isMax)) && (includeDeferred || entries["deferred_$key"] != true)
        }.values.mapNotNull { value ->
            (value as? String)?.let { gson.fromJson(it, ChatBindingRequest::class.java) }
        }.sortedWith(compareBy({ it.receivedAt }, { it.chatId }, { it.topic }, { it.supplyOnly }))
    }

    /** Откладывает заявку Telegram, сохраняя её в списке ожидающих. */
    fun deferTelegramBindingRequest(request: ChatBindingRequest) {
        val key = requestKey(false, request)
        if (prefs.contains(key)) prefs.edit().putBoolean("deferred_$key", true).apply()
    }

    /** Удаляет заявку и отметку о том, что её отложили. */
    fun dismissChatBindingRequest(isMax: Boolean, request: ChatBindingRequest) {
        val key = requestKey(isMax, request)
        prefs.edit().remove(key).remove("deferred_$key").apply()
    }

    /** Применяет настройки подтверждённой заявки и удаляет её из очереди. */
    fun approveChatBindingRequest(isMax: Boolean, request: ChatBindingRequest): Boolean {
        if (!prefs.contains(requestKey(isMax, request))) return false
        val (chatId, topic, supplyOnly) = request
        if (!isMax && isTelegramChatBlocked(chatId)) return false
        if (supplyOnly && !hasOrderChat(isMax, chatId) && !hasSupplyChat(isMax, chatId)) return false
        if (isMax) {
            if (!supplyOnly) registerMaxOrdersChat(chatId, topic)
            registerMaxSupplyChat(chatId, topic)
            markMaxTopicSupport(chatId, topic)
        } else {
            if (supplyOnly) setSupplyThreadId(chatId, topic)
            else if (!registerTelegramChat(chatId, topic)) return false
            setTelegramTopicSupport(chatId, request.supportsTopics)
        }
        request.title?.takeIf { it.isNotBlank() }?.let {
            prefs.edit().putString("chat_title_${isMax}_$chatId", it).apply()
        }
        dismissChatBindingRequest(isMax, request)
        return true
    }

    /** Возвращает сохранённое название чата выбранного мессенджера. */
    fun getChatTitle(isMax: Boolean, chatId: String): String? =
        prefs.getString("chat_title_${isMax}_$chatId", null)

    /** Возвращает сохранённое имя бота Telegram для текущего токена. */
    fun getTelegramBotName(): String? = prefs.getString("telegram_bot_name_${getBotId()}", null)

    /** Сохраняет имя бота, если токен за время запроса сохранил прежнее значение. */
    fun saveTelegramBotName(token: String, name: String) {
        if (token == getBotToken()) {
            prefs.edit().putString("telegram_bot_name_${getBotId()}", name).apply()
        }
    }

    /** Формирует префикс списка известных чатов для текущего бота Telegram. */
    private fun telegramDirectoryPrefix() = "telegram_known_${getBotId()}_"

    /** Возвращает ID известных боту чатов, доступных в списке выбора. */
    fun getKnownTelegramChatIds(): Set<String> {
        val prefix = telegramDirectoryPrefix()
        val hidden = prefs.getStringSet(hiddenTelegramChatsKey(), emptySet()).orEmpty()
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet() - hidden - getUnavailableTelegramChatIds()
    }

    /** Формирует ключ скрытых чатов для текущего бота Telegram. */
    private fun hiddenTelegramChatsKey() = "telegram_hidden_chats_${getBotId()}"

    /** Хранит недоступные чаты отдельно от доступных для подключения. */
    private fun unavailableTelegramChatsKey() = "telegram_unavailable_chats_${getBotId()}"

    fun getUnavailableTelegramChatIds(): Set<String> =
        prefs.getStringSet(unavailableTelegramChatsKey(), emptySet()).orEmpty().toSet()

    /** Убирает рассылки и заявки, когда Telegram подтверждает потерю доступа. */
    fun markTelegramChatUnavailable(chatId: String, title: String?): Boolean {
        val unavailable = getUnavailableTelegramChatIds()
        if (chatId in unavailable) return false
        val editor = prefs.edit().putStringSet(unavailableTelegramChatsKey(), unavailable + chatId)
        if (!title.isNullOrBlank()) editor.putString("chat_title_false_$chatId", title)
        editor.apply()
        forgetTelegramChat(chatId)
        return true
    }

    /** Убирает отметку о недоступности после подтверждения доступа. */
    fun markTelegramChatAvailable(chatId: String) {
        val unavailable = getUnavailableTelegramChatIds()
        if (chatId in unavailable) {
            prefs.edit().putStringSet(unavailableTelegramChatsKey(), unavailable - chatId).apply()
        }
    }

    /** Возвращает темы, в которых ожидают решение или получают рассылку. */
    fun getTelegramChatNoticeTopics(chatId: String): Set<Int> = buildSet {
        if (hasOrderChat(false, chatId)) add(getOrdersThreadId(chatId))
        if (hasSupplyChat(false, chatId)) add(getSupplyThreadId(chatId))
        getPausedChatRoles(false, false)[chatId]?.let { add(it) }
        getPausedChatRoles(false, true)[chatId]?.let { add(it) }
        getChatBindingRequests(false).filter { it.chatId == chatId }.forEach { add(it.topic) }
        if (isEmpty()) add(0)
    }

    /** Скрывает чат из списка доступных для добавления. */
    fun hideTelegramChatFromDirectory(chatId: String) {
        val key = hiddenTelegramChatsKey()
        val hidden = prefs.getStringSet(key, emptySet()).orEmpty()
        prefs.edit().putStringSet(key, hidden + chatId).apply()
    }

    /** Возвращает скрытый чат в список доступных для добавления. */
    fun showTelegramChatInDirectory(chatId: String) {
        val key = hiddenTelegramChatsKey()
        val hidden = prefs.getStringSet(key, emptySet()).orEmpty()
        prefs.edit().putStringSet(key, hidden - chatId).apply()
    }

    /** Запоминает известный чат, его название и наличие тем для текущего бота. */
    fun rememberTelegramChat(token: String, chatId: String, title: String?, supportsTopics: Boolean) {
        if (token != getBotToken()) return
        val editor = prefs.edit().putBoolean(telegramDirectoryPrefix() + chatId, true)
        if (!title.isNullOrBlank()) editor.putString("chat_title_false_$chatId", title)
        if (supportsTopics) editor.putBoolean("telegram_topics_$chatId", true)
        editor.apply()
    }

    /** Удаляет чат из списка известных, убирает привязки и ожидающие заявки. */
    fun forgetTelegramChat(chatId: String) {
        prefs.edit().remove(telegramDirectoryPrefix() + chatId).apply()
        removeChatId(chatId)
        getChatBindingRequests(false).filter { it.chatId == chatId }
            .forEach { dismissChatBindingRequest(false, it) }
    }

    /** Возвращает ID локально заблокированных чатов Telegram. */
    fun getBlockedTelegramChatIds(): Set<String> =
        prefs.getStringSet("telegram_blocked_chat_ids", emptySet()).orEmpty().toSet()

    /** Проверяет, заблокирован ли указанный чат Telegram. */
    fun isTelegramChatBlocked(chatId: String): Boolean = chatId in getBlockedTelegramChatIds()

    /** Блокирует чат Telegram и удаляет его привязки и ожидающие заявки. */
    fun blockTelegramChat(chatId: String) {
        prefs.edit().putStringSet("telegram_blocked_chat_ids", getBlockedTelegramChatIds() + chatId).apply()
        forgetTelegramChat(chatId)
    }

    /** Снимает локальную блокировку чата Telegram. */
    fun unblockTelegramChat(chatId: String) {
        prefs.edit().putStringSet("telegram_blocked_chat_ids", getBlockedTelegramChatIds() - chatId).apply()
    }

    /** Проверяет, есть ли чат в списке привязанных, включая приостановленные рассылки. */
    fun isTelegramChatBound(chatId: String): Boolean =
        hasOrderChat(false, chatId) || hasSupplyChat(false, chatId) ||
            prefs.contains(pausedRolePrefix(false, false) + chatId) ||
            prefs.contains(pausedRolePrefix(false, true) + chatId)

    /** Проверяет, включена ли рассылка заказов для чата. */
    fun hasOrderChat(isMax: Boolean, chatId: String): Boolean =
        if (isMax) chatId in getMaxOrdersChats() else chatId in getOrdersChatIds()

    /** Проверяет, включена ли рассылка документов поставок для чата. */
    fun hasSupplyChat(isMax: Boolean, chatId: String): Boolean =
        if (isMax) chatId in getMaxSupplyChats() else chatId in getSupplyChatIds()

    /** Проверяет, привязана ли рассылка заказов к указанным чату и теме. */
    fun isOrderTopic(isMax: Boolean, chatId: String, topic: Int): Boolean =
        if (isMax) getMaxOrdersChats()[chatId] == topic
        else hasOrderChat(false, chatId) && getOrdersThreadId(chatId) == topic

    /** Проверяет, привязана ли рассылка документов к указанным чату и теме. */
    fun isSupplyTopic(isMax: Boolean, chatId: String, topic: Int): Boolean =
        if (isMax) getMaxSupplyChats()[chatId] == topic
        else hasSupplyChat(false, chatId) && getSupplyThreadId(chatId) == topic

    /** Формирует префикс отключённых рассылок по мессенджеру и виду данных. */
    private fun pausedRolePrefix(isMax: Boolean, supply: Boolean) = "paused_chat_role_${isMax}_${supply}_"

    /** Возвращает ID чатов и сохранённые темы отключённой рассылки. */
    fun getPausedChatRoles(isMax: Boolean, supply: Boolean): Map<String, Int> {
        val prefix = pausedRolePrefix(isMax, supply)
        return prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is Int) key.removePrefix(prefix) to value else null
        }.toMap()
    }

    /** Включает рассылку в сохранённой теме или в основном чате. */
    fun enableChatRole(isMax: Boolean, chatId: String, supply: Boolean) {
        if (!isMax && isTelegramChatBlocked(chatId)) return
        val key = pausedRolePrefix(isMax, supply) + chatId
        val topic = prefs.getInt(key, 0)
        when {
            isMax && supply -> registerMaxSupplyChat(chatId, topic)
            isMax -> registerMaxOrdersChat(chatId, topic)
            supply -> setSupplyThreadId(chatId, topic)
            else -> setOrdersThreadId(chatId, topic)
        }
        prefs.edit().remove(key).apply()
    }

    /** Отключает указанную рассылку и запоминает её тему для повторного включения. */
    fun removeChatRole(isMax: Boolean, chatId: String, supply: Boolean) {
        val topic = when {
            isMax && supply -> getMaxSupplyChats()[chatId]
            isMax -> getMaxOrdersChats()[chatId]
            supply && hasSupplyChat(false, chatId) -> getSupplyThreadId(chatId)
            !supply && hasOrderChat(false, chatId) -> getOrdersThreadId(chatId)
            else -> null
        } ?: return
        val pausedKey = pausedRolePrefix(isMax, supply) + chatId
        if (isMax) {
            val key = if (supply) "max_supply_chats" else "max_orders_chats"
            val legacyId = if (supply) getMaxSupplyChatId() else getMaxOrdersChatId()
            val retained = getRegisteredMaxChats(key) - chatId
            val editor = prefs.edit().putInt(pausedKey, topic)
                .putStringSet(key, retained.map { (id, thread) -> "$id:$thread" }.toSet())
            if (legacyId.trim() == chatId) {
                val role = if (supply) "supply" else "orders"
                editor.remove("max_${role}_chat_id").remove("max_${role}_thread_id")
            }
            editor.apply()
        } else {
            val role = if (supply) "supply" else "orders"
            val retained = (if (supply) getSupplyChatIds() else getOrdersChatIds()) - chatId
            prefs.edit().putInt(pausedKey, topic).putStringSet("${role}_chat_ids", retained)
                .remove("${role}_thread_id_$chatId").apply()
        }
    }

    /** Подписывает на изменения локальных настроек и возвращает функцию отписки. */
    fun observeChatBindings(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onChange()
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // ==================== Настройки API Wildberries ====================

    /** Возвращает сохранённый токен WB API. */
    fun getWbApiToken(): String = TokenStorage.read(prefs, "wb_api_token")
    /** Сохраняет токен WB API для авторизации запросов. */
    fun setWbApiToken(token: String): Boolean {
        val saved = token.trim()
        val previous = getWbApiToken()
        if (saved == previous) return false
        val sellerId = wbSellerId(saved)
        val sameSeller = sellerId != null && wbSellerId(previous) == sellerId
        val editor = prefs.edit()
        TokenStorage.write(editor, "wb_api_token", saved)
        val routeKeys = setOf(
            "all_chat_ids", "orders_chat_ids", "supply_chat_ids", "message_thread_id",
            "message_thread_chat_id", "orders_thread_id", "supply_thread_id",
            "max_orders_chats", "max_supply_chats", "max_orders_chat_id", "max_supply_chat_id",
            "max_orders_thread_id", "max_supply_thread_id", "supply_number_index"
        )
        val routePrefixes = listOf(
            "orders_thread_id_", "supply_thread_id_", "message_thread_id_", "paused_chat_role_",
            requestPrefix(false), requestPrefix(true), "deferred_${requestPrefix(false)}",
            "deferred_${requestPrefix(true)}", "supply_num_", "prepared_supply_"
        )
        val routes = prefs.all.keys.filter { key ->
            key in routeKeys || routePrefixes.any(key::startsWith)
        }
        if (!sameSeller) {
            routes.forEach { editor.remove(it) }
            editor.putLong("wb_routing_generation", getWbRoutingGeneration() + 1)
        }
        editor.apply()
        return !sameSeller && routes.isNotEmpty()
    }

    // ==================== Адреса WB API ====================

    /** Возвращает адрес GET для получения новых сборочных заданий FBS. */
    fun getWbOrdersUrl(): String = prefs.getString(
        "wb_orders_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders/new"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders/new"

    /** Сохраняет адрес получения новых сборочных заданий FBS. */
    fun setWbOrdersUrl(url: String) = prefs.edit().putString("wb_orders_url", url).apply()

    /** Возвращает общий адрес поставок FBS для GET списка и POST создания. От него строится PATCH /{supplyId}/deliver для передачи в доставку. */
    fun getWbSuppliesUrl(): String = prefs.getString(
        "wb_supplies_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies"

    /** Сохраняет общий адрес списка, создания и передачи поставок в доставку. */
    fun setWbSuppliesUrl(url: String) = prefs.edit().putString("wb_supplies_url", url).apply()

    /** Возвращает адрес PATCH для добавления сборочных заданий в поставку {supplyId}. */
    fun getWbAddOrdersUrl(): String = prefs.getString(
        "wb_add_orders_url",
        "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/orders"
    ) ?: "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/orders"

    /** Сохраняет шаблон адреса добавления заказов в поставку. */
    fun setWbAddOrdersUrl(url: String) = prefs.edit().putString("wb_add_orders_url", url).apply()

    /** Возвращает адрес GET для получения ID сборочных заданий в поставке {supplyId}. */
    fun getWbIdOrdersInSupplyUrl(): String = prefs.getString(
        "wb_id_orders_in_supply_url",
        "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/order-ids"
    ) ?: "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/order-ids"

    /** Сохраняет шаблон адреса получения ID заказов в поставке. */
    fun setWbIdOrdersInSupplyUrl(url: String) = prefs.edit().putString("wb_id_orders_in_supply_url", url).apply()

    /** Возвращает адрес POST для получения стикеров отдельных заказов FBS. */
    fun getWbStickersUrl(): String = prefs.getString(
        "wb_stickers_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders/stickers"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders/stickers"

    /** Сохраняет адрес получения стикеров заказов. */
    fun setWbStickersUrl(url: String) = prefs.edit().putString("wb_stickers_url", url).apply()

    /** Возвращает адрес GET для получения зарегистрированных грузомест поставки {supplyId}. */
    fun getWBListBoxIDsUrl(): String = prefs.getString(
        "wb_list_ids_box_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"

    /** Сохраняет шаблон адреса списка грузомест поставки. */
    fun setWBListBoxIDsUrl(url: String) = prefs.edit().putString("wb_list_ids_box_url", url).apply()

    /** Возвращает адрес POST для получения QR-стикеров зарегистрированных грузомест поставки {supplyId}. */
    fun getWBQRCodeSuppliesUrl(): String = prefs.getString(
        "wb_qr_codes_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx/stickers"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx/stickers"

    /** Сохраняет шаблон адреса получения QR-стикеров грузомест. */
    fun setWBQRCodeSuppliesUrl(url: String) = prefs.edit().putString("wb_qr_codes_url", url).apply()

    /** Возвращает адрес POST для добавления грузомест в поставку {supplyId}. */
    fun getWbAddNumberCargoSpacesUrl(): String = prefs.getString(
        "wb_add_number_cargo_spaces_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"

    /** Сохраняет шаблон адреса добавления грузомест. */
    fun setWbAddNumberCargoSpacesUrl(url: String) = prefs.edit().putString("wb_add_number_cargo_spaces_url", url).apply()

    /** Возвращает адрес GET списка сборочных заданий, из которого загружаются данные для листа подбора. */
    fun getWBOrdersDetailsUrl(): String = prefs.getString(
        "wb_orders_details_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders"

    /** Сохраняет адрес получения данных о заказах для листа подбора. */
    fun setOrdersDetailsUrl(url: String) = prefs.edit().putString("wb_orders_details_url", url).apply()

    // ==================== Настройки приложения ====================

    /** Возвращает сохранённый курсор пагинации списка поставок. */
    fun getNextForListSupplies(): Long = prefs.getLong("next_for_list_supplies", 0)
    /** Сохраняет курсор пагинации списка поставок. */
    fun setNextForListSupplies(next: Long) = prefs.edit().putLong("next_for_list_supplies", next).apply()

    /** Возвращает интервал автоматической проверки заказов для Telegram в минутах. */
    fun getCheckIntervalMinutes(): Int = prefs.getInt("check_interval_minutes", 15)
    /** Сохраняет интервал проверки заказов для Telegram в минутах. */
    fun setCheckIntervalMinutes(minutes: Int) = prefs.edit().putInt("check_interval_minutes", minutes).apply()

    /** Возвращает сохранённое количество грузомест. */
    fun getNumberCargoSpaces(): Int = prefs.getInt("number_cargo_spaces", 0)
    /** Сохраняет введённое количество грузомест. */
    fun setNumberCargoSpaces(numberCargoSpaces: Int) = prefs.edit().putInt("number_cargo_spaces", numberCargoSpaces).apply()

    /** Хранит состав поставки, для которого был отправлен полный комплект. */
    fun getPreparedSupply(supplyId: String): String? =
        prefs.getString("prepared_supply_$supplyId", null)

    fun setPreparedSupply(supplyId: String, contents: String?) {
        prefs.edit().putString("prepared_supply_$supplyId", contents).apply()
    }

    // ==================== Нумерация поставок ====================

    /** Возвращает номер, который получит следующая поставка. */
    fun getSupplyNumberIndex(): Int = prefs.getInt("supply_number_index", 1)
    /** Сохраняет следующий локальный номер поставки. */
    fun setSupplyNumberIndex(index: Int) = prefs.edit().putInt("supply_number_index", index).apply()

    /** Возвращает локальный номер поставки или присваивает следующий номер по её ID Wildberries. */
    fun getSupplyNumber(supplyId: String): Int {
        val key = "supply_num_$supplyId"
        if (prefs.contains(key)) return prefs.getInt(key, 1)

        val nextIndex = getSupplyNumberIndex()
        prefs.edit()
            .putInt(key, nextIndex)
            .putInt("supply_number_index", nextIndex + 1)
            .apply()
        return nextIndex
    }

    /** Возвращает счётчик номеров к единице, когда активных поставок больше нет. */
    fun resetSupplyNumbersIfAllDelivered(activeSuppliesCount: Int): Boolean {
        if (activeSuppliesCount > 0 || getSupplyNumberIndex() == 1) return false
        prefs.edit().putInt("supply_number_index", 1).apply()
        return true
    }

    /** Возвращает размер страницы при получении данных для листа подбора. */
    fun getLimitForSelectionList(): Int = prefs.getInt("limit_for_selection_list", 1000)
    /** Сохраняет размер страницы для получения данных листа подбора. */
    fun setLimitForSelectionList(limit: Int) = prefs.edit().putInt("limit_for_selection_list", limit).apply()

    /** Возвращает сохранённый формат файлов QR-кодов. */
    fun getTypeFileQRCodes(): String = prefs.getString("type_file_qr_codes", "png") ?: "png"
    /** Сохраняет формат файлов QR-кодов. */
    fun setTypeFileQRCodes(typeFileQRCodes: String) = prefs.edit().putString("type_file_qr_codes", typeFileQRCodes).apply()

    // ==================== Состояние бота ====================

    /** Возвращает сохранённый признак включения бота Telegram. */
    fun isBotEnabled(): Boolean = prefs.getBoolean("bot_enabled", false)
    /** Сохраняет признак включения бота Telegram. */
    fun setBotEnabled(enabled: Boolean) = prefs.edit().putBoolean("bot_enabled", enabled).apply()

    // ==================== Приветствие ====================

    /** Проверяет сохранённую отметку об отправке приветствия. */
    fun isWelcomeSent(): Boolean = prefs.getBoolean("welcome_sent", false)
    /** Сохраняет отметку об отправке приветствия. */
    fun setWelcomeSent(sent: Boolean) = prefs.edit().putBoolean("welcome_sent", sent).apply()

    // ==================== Автоматическое создание поставок ====================

    /** Возвращает сохранённую настройку автоматического создания поставки. */
    fun isAutoCreateSupply(): Boolean = prefs.getBoolean("auto_create_supply", true)
    /** Сохраняет настройку автоматического создания поставки. */
    fun setAutoCreateSupply(enabled: Boolean) = prefs.edit().putBoolean("auto_create_supply", enabled).apply()

    // ==================== Настройки MAX ====================

    /** Возвращает сохранённый токен бота MAX. */
    fun getMaxBotToken(): String = TokenStorage.read(prefs, "max_bot_token")
    /** Сохраняет токен бота MAX. */
    fun setMaxBotToken(token: String) {
        val editor = prefs.edit()
        TokenStorage.write(editor, "max_bot_token", token.trim())
        editor.apply()
    }

    /** Возвращает ID чата заказов из старых одиночных настроек MAX. */
    fun getMaxOrdersChatId(): String = prefs.getString("max_orders_chat_id", "") ?: ""
    /** Сохраняет ID чата заказов в одиночных настройках MAX. */
    fun setMaxOrdersChatId(chatId: String) = prefs.edit().putString("max_orders_chat_id", chatId).apply()

    /** Возвращает ID чата поставок из старых одиночных настроек MAX. */
    fun getMaxSupplyChatId(): String = prefs.getString("max_supply_chat_id", "") ?: ""
    /** Сохраняет ID чата поставок в одиночных настройках MAX. */
    fun setMaxSupplyChatId(chatId: String) = prefs.edit().putString("max_supply_chat_id", chatId).apply()

    /** Возвращает ID темы заказов из одиночных настроек MAX. */
    fun getMaxOrdersThreadId(): Int = prefs.getInt("max_orders_thread_id", 0)
    /** Сохраняет ID темы заказов в одиночных настройках MAX. */
    fun setMaxOrdersThreadId(threadId: Int) = prefs.edit().putInt("max_orders_thread_id", threadId).apply()

    /** Возвращает ID темы поставок из одиночных настроек MAX. */
    fun getMaxSupplyThreadId(): Int = prefs.getInt("max_supply_thread_id", 0)
    /** Сохраняет ID темы поставок в одиночных настройках MAX. */
    fun setMaxSupplyThreadId(threadId: Int) = prefs.edit().putInt("max_supply_thread_id", threadId).apply()

    /** Возвращает привязки чатов и тем для рассылки заказов в MAX. */
    fun getMaxOrdersChats(): Map<String, Int> =
        getMaxChats("max_orders_chats", getMaxOrdersChatId(), getMaxOrdersThreadId())

    /** Возвращает привязки чатов и тем для рассылки документов в MAX. */
    fun getMaxSupplyChats(): Map<String, Int> =
        getMaxChats("max_supply_chats", getMaxSupplyChatId(), getMaxSupplyThreadId())

    /** Включает рассылку заказов в указанном чате и теме MAX. */
    fun registerMaxOrdersChat(chatId: String, threadId: Int) =
        registerMaxChat("max_orders_chats", chatId, threadId)

    /** Включает рассылку документов в указанном чате и теме MAX. */
    fun registerMaxSupplyChat(chatId: String, threadId: Int) =
        registerMaxChat("max_supply_chats", chatId, threadId)

    /** Удаляет привязки чата MAX, включая одиночные настройки и отключённые рассылки. */
    fun removeMaxChat(chatId: String) {
        val editor = prefs.edit().remove("max_topics_$chatId")
            .remove(pausedRolePrefix(true, false) + chatId)
            .remove(pausedRolePrefix(true, true) + chatId)
        for (key in listOf("max_orders_chats", "max_supply_chats")) {
            val retained = getRegisteredMaxChats(key) - chatId
            editor.putStringSet(key, retained.map { (id, topic) -> "$id:$topic" }.toSet())
        }
        if (getMaxOrdersChatId().trim() == chatId) {
            editor.remove("max_orders_chat_id").remove("max_orders_thread_id")
        }
        if (getMaxSupplyChatId().trim() == chatId) {
            editor.remove("max_supply_chat_id").remove("max_supply_thread_id")
        }
        editor.apply()
    }

    /** Очищает списки зарегистрированных чатов MAX для заказов и поставок. */
    fun clearMaxChatBindings() {
        prefs.edit().remove("max_orders_chats").remove("max_supply_chats").apply()
    }

    /** Объединяет одиночную настройку MAX со списком, отдавая приоритет списку. */
    private fun getMaxChats(key: String, manualChatId: String, manualThreadId: Int): Map<String, Int> =
        buildMap {
            if (manualChatId.isNotBlank()) put(manualChatId.trim(), manualThreadId)
            putAll(getRegisteredMaxChats(key))
        }

    /** Разбирает сохранённые пары ID чата и темы MAX. */
    private fun getRegisteredMaxChats(key: String): Map<String, Int> =
        prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { entry ->
            val chatId = entry.substringBeforeLast(':')
            val threadId = entry.substringAfterLast(':').toIntOrNull()
            if (chatId.isBlank() || threadId == null) null else chatId to threadId
        }.toMap()

    /** Сохраняет тему чата MAX в списке указанного вида рассылки. */
    private fun registerMaxChat(key: String, chatId: String, threadId: Int) {
        if (chatId.isBlank()) return
        val chats = getRegisteredMaxChats(key) + (chatId to threadId)
        prefs.edit().putStringSet(key, chats.map { (id, topic) -> "$id:$topic" }.toSet()).apply()
    }

    /** Возвращает сохранённый признак включения бота MAX. */
    fun isMaxBotEnabled(): Boolean = prefs.getBoolean("max_bot_enabled", false)
    /** Сохраняет признак включения бота MAX. */
    fun setMaxBotEnabled(enabled: Boolean) = prefs.edit().putBoolean( "max_bot_enabled", enabled).apply()

    /** Возвращает интервал проверки заказов для MAX в минутах. */
    fun getMaxCheckIntervalMinutes(): Int = prefs.getInt("max_check_interval_minutes", 15)
    /** Сохраняет интервал проверки заказов для MAX в минутах. */
    fun setMaxCheckIntervalMinutes(minutes: Int) = prefs.edit().putInt("max_check_interval_minutes", minutes).apply()

    /** Проверяет, было ли установлено обновление, о котором бот ещё не сообщил. */
    fun hasPendingAppUpdate(firstInstallTime: Long, lastUpdateTime: Long): Boolean =
        lastUpdateTime > firstInstallTime && prefs.getLong("last_announced_app_update", 0L) < lastUpdateTime

    /** Сохраняет время установки версии, о которой бот сообщил. */
    fun markAppUpdateAnnounced(lastUpdateTime: Long) {
        prefs.edit().putLong("last_announced_app_update", lastUpdateTime).apply()
    }

    /** Восстанавливает сохранённые привязки чатов и тем после обновления приложения. */
    fun restoreChatBindings() {
        val orders = getOrdersChatIds()
        val supplies = getSupplyChatIds()
        val editor = prefs.edit().putStringSet("all_chat_ids", getAllChatIds() + orders + supplies)
        for (chatId in orders) editor.putInt("orders_thread_id_$chatId", getOrdersThreadId(chatId))
        for (chatId in supplies) editor.putInt("supply_thread_id_$chatId", getSupplyThreadId(chatId))
        editor.putStringSet("max_orders_chats", getMaxOrdersChats().map { (id, topic) -> "$id:$topic" }.toSet())
        editor.putStringSet("max_supply_chats", getMaxSupplyChats().map { (id, topic) -> "$id:$topic" }.toSet())
        editor.apply()
    }

    // ==================== Версия приложения ====================

    /** Возвращает сохранённое имя предыдущей версии приложения. */
    fun getLastAppVersion(): String = prefs.getString("last_app_version", "") ?: ""
    /** Сохраняет имя версии приложения в локальных настройках. */
    fun setLastAppVersion(version: String) = prefs.edit().putString("last_app_version", version).apply()

    // ==================== Проверка и сброс настроек ====================

    /** Возвращает поколение привязок кабинета WB для отсечения результатов старых запросов. */
    fun getWbRoutingGeneration(): Long = prefs.getLong("wb_routing_generation", 0)

    /** Подписывает сервис на смену кабинета WB. */
    fun observeWbRoutingChanges(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "wb_routing_generation") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** Проверяет, заполнены ли токены Telegram и Wildberries. */
    fun isBotConfigured(): Boolean {
        return getBotToken().isNotEmpty() && getWbApiToken().isNotEmpty()
    }

    /** Удаляет пользовательские адреса WB API, чтобы снова использовать адреса по умолчанию. */
    fun resetUrlsToDefaults() {
        prefs.edit()
            .remove("wb_orders_url")
            .remove("wb_supplies_url")
            .remove("wb_add_orders_url")
            .remove("wb_id_orders_in_supply_url")
            .remove("wb_stickers_url")
            .remove("wb_list_ids_box_url")
            .remove("wb_qr_codes_url")
            .remove("wb_add_number_cargo_spaces_url")
            .remove("wb_orders_details_url")
            .apply()
    }

    /** Очищает все настройки, сохранённые в хранилище приложения. */
    fun resetAllSettings() {
        prefs.edit().clear().apply()
    }
}