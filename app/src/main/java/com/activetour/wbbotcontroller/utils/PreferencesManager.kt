package com.activetour.wbbotcontroller.utils

import android.content.Context
import android.content.SharedPreferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class PreferencesManager(context: Context) {
    companion object {
        /** Официальный хост API маркетплейса Wildberries. */
        internal const val WB_API_HOST = "marketplace-api.wildberries.ru"

        /** Список сборочных заданий для листа подбора. */
        internal val wbOrdersUrl = "https://$WB_API_HOST/api/v3/orders".toHttpUrl()

        /** Новые сборочные задания FBS. */
        internal val wbNewOrdersUrl = wbOrdersUrl.newBuilder().addPathSegment("new").build()

        /** Стикеры отдельных заказов FBS. */
        internal val wbOrderStickersUrl = wbOrdersUrl.newBuilder().addPathSegment("stickers").build()

        /** Получение списка и создание поставок FBS. */
        internal val wbSuppliesUrl = "https://$WB_API_HOST/api/v3/supplies".toHttpUrl()

        /** Базовый путь операций с заказами внутри поставки. */
        private val wbMarketplaceSuppliesUrl = "https://$WB_API_HOST/api/marketplace/v3/supplies".toHttpUrl()

        /** Добавление сборочных заданий в поставку. */
        internal fun wbSupplyOrdersUrl(supplyId: String): HttpUrl =
            supplyEndpoint(wbMarketplaceSuppliesUrl, supplyId, "orders")

        /** Получение идентификаторов заказов в поставке. */
        internal fun wbSupplyOrderIdsUrl(supplyId: String): HttpUrl =
            supplyEndpoint(wbMarketplaceSuppliesUrl, supplyId, "order-ids")

        /** Получение списка и добавление грузомест поставки. */
        internal fun wbSupplyBoxesUrl(supplyId: String): HttpUrl =
            supplyEndpoint(wbSuppliesUrl, supplyId, "trbx")

        /** Получение QR-стикеров коробок поставки. */
        internal fun wbSupplyBoxStickersUrl(supplyId: String): HttpUrl =
            wbSupplyBoxesUrl(supplyId).newBuilder().addPathSegment("stickers").build()

        /** Передача готовой поставки в доставку. */
        internal fun wbDeliverSupplyUrl(supplyId: String): HttpUrl =
            supplyEndpoint(wbSuppliesUrl, supplyId, "deliver")

        private fun supplyEndpoint(base: HttpUrl, supplyId: String, operation: String): HttpUrl =
            base.newBuilder().addPathSegment(supplyId).addPathSegment(operation).build()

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
                it.startsWith(requestPrefix) || it.startsWith("deferred_$requestPrefix")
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
            .remove(pausedRolePrefix(false) + chatId)
            .remove(pausedRolePrefix(true) + chatId)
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

    /** Возвращает сохранённый признак поддержки тем или определяет его по ID тем. */
    fun supportsChatTopics(chatId: String, ordersTopic: Int?, supplyTopic: Int?): Boolean {
        val key = "telegram_topics_$chatId"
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

    private val requestPrefix = "telegram_binding_request_"

    /** Формирует ключ заявки по чату, теме и виду рассылки. */
    private fun requestKey(request: ChatBindingRequest) =
        "$requestPrefix${request.chatId}_${request.topic}_${request.supplyOnly}"

    /** Сохраняет новую заявку на подключение чата или перенос документов. */
    fun requestChatBinding(request: ChatBindingRequest): Boolean {
        if (isTelegramChatBlocked(request.chatId)) return false
        val key = requestKey(request)
        val gson = com.google.gson.Gson()
        val pending = getChatBindingRequests()
        if (request.fromMembership && pending.any { it.chatId == request.chatId && !it.supplyOnly }) return false
        val provisional = if (!request.supplyOnly && !request.fromMembership) {
            pending.firstOrNull { it.chatId == request.chatId && it.fromMembership }
        } else null
        val provisionalKey = provisional?.let { requestKey(it) }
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
    fun getChatBindingRequests(includeDeferred: Boolean = true): List<ChatBindingRequest> {
        val gson = com.google.gson.Gson()
        val entries = prefs.all
        return entries.filterKeys { key ->
            key.startsWith(requestPrefix) && (includeDeferred || entries["deferred_$key"] != true)
        }.values.mapNotNull { value ->
            (value as? String)?.let { gson.fromJson(it, ChatBindingRequest::class.java) }
        }.sortedWith(compareBy({ it.receivedAt }, { it.chatId }, { it.topic }, { it.supplyOnly }))
    }

    /** Откладывает заявку Telegram, сохраняя её в списке ожидающих. */
    fun deferTelegramBindingRequest(request: ChatBindingRequest) {
        val key = requestKey(request)
        if (prefs.contains(key)) prefs.edit().putBoolean("deferred_$key", true).apply()
    }

    /** Удаляет заявку и отметку о том, что её отложили. */
    fun dismissChatBindingRequest(request: ChatBindingRequest) {
        val key = requestKey(request)
        prefs.edit().remove(key).remove("deferred_$key").apply()
    }

    /** Применяет настройки подтверждённой заявки и удаляет её из очереди. */
    fun approveChatBindingRequest(request: ChatBindingRequest): Boolean {
        if (!prefs.contains(requestKey(request))) return false
        val (chatId, topic, supplyOnly) = request
        if (isTelegramChatBlocked(chatId)) return false
        if (supplyOnly && !hasOrderChat(chatId) && !hasSupplyChat(chatId)) return false
        if (supplyOnly) setSupplyThreadId(chatId, topic)
        else if (!registerTelegramChat(chatId, topic)) return false
        setTelegramTopicSupport(chatId, request.supportsTopics)
        request.title?.takeIf { it.isNotBlank() }?.let {
            prefs.edit().putString("chat_title_false_$chatId", it).apply()
        }
        dismissChatBindingRequest(request)
        return true
    }

    /** Возвращает сохранённое название чата Telegram. */
    fun getChatTitle(chatId: String): String? =
        prefs.getString("chat_title_false_$chatId", null)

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

    /** Удаляет локальные данные недоступного чата и его привязки. */
    fun deleteUnavailableTelegramChat(chatId: String) {
        val unavailable = getUnavailableTelegramChatIds()
        if (chatId !in unavailable) return

        forgetTelegramChat(chatId)
        val hiddenKey = hiddenTelegramChatsKey()
        val editor = prefs.edit()
            .putStringSet(unavailableTelegramChatsKey(), unavailable - chatId)
            .putStringSet(hiddenKey, prefs.getStringSet(hiddenKey, emptySet()).orEmpty() - chatId)
            .putStringSet("telegram_blocked_chat_ids", getBlockedTelegramChatIds() - chatId)
            .remove("chat_title_false_$chatId")
        if (prefs.getString("message_thread_chat_id", null) == chatId) {
            editor.remove("message_thread_chat_id").remove("message_thread_id")
        }
        editor.apply()
    }

    /** Возвращает темы, в которых ожидают решение или получают рассылку. */
    fun getTelegramChatNoticeTopics(chatId: String): Set<Int> = buildSet {
        if (hasOrderChat(chatId)) add(getOrdersThreadId(chatId))
        if (hasSupplyChat(chatId)) add(getSupplyThreadId(chatId))
        getPausedChatRoles(false)[chatId]?.let { add(it) }
        getPausedChatRoles(true)[chatId]?.let { add(it) }
        getChatBindingRequests().filter { it.chatId == chatId }.forEach { add(it.topic) }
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
        getChatBindingRequests().filter { it.chatId == chatId }
            .forEach { dismissChatBindingRequest(it) }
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
        hasOrderChat(chatId) || hasSupplyChat(chatId) ||
            prefs.contains(pausedRolePrefix(false) + chatId) ||
            prefs.contains(pausedRolePrefix(true) + chatId)

    /** Проверяет, включена ли рассылка заказов для чата. */
    fun hasOrderChat(chatId: String): Boolean =
        chatId in getOrdersChatIds()

    /** Проверяет, включена ли рассылка документов поставок для чата. */
    fun hasSupplyChat(chatId: String): Boolean =
        chatId in getSupplyChatIds()

    /** Проверяет, привязана ли рассылка заказов к указанным чату и теме. */
    fun isOrderTopic(chatId: String, topic: Int): Boolean =
        hasOrderChat(chatId) && getOrdersThreadId(chatId) == topic

    /** Проверяет, привязана ли рассылка документов к указанным чату и теме. */
    fun isSupplyTopic(chatId: String, topic: Int): Boolean =
        hasSupplyChat(chatId) && getSupplyThreadId(chatId) == topic

    /** Формирует префикс отключённых рассылок по виду данных. Ключ совместим с прежними версиями. */
    private fun pausedRolePrefix(supply: Boolean) = "paused_chat_role_false_${supply}_"

    /** Возвращает ID чатов и сохранённые темы отключённой рассылки. */
    fun getPausedChatRoles(supply: Boolean): Map<String, Int> {
        val prefix = pausedRolePrefix(supply)
        return prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is Int) key.removePrefix(prefix) to value else null
        }.toMap()
    }

    /** Включает рассылку в сохранённой теме или в основном чате. */
    fun enableChatRole(chatId: String, supply: Boolean) {
        if (isTelegramChatBlocked(chatId)) return
        val key = pausedRolePrefix(supply) + chatId
        val topic = prefs.getInt(key, 0)
        when {
            supply -> setSupplyThreadId(chatId, topic)
            else -> setOrdersThreadId(chatId, topic)
        }
        prefs.edit().remove(key).apply()
    }

    /** Отключает указанную рассылку и запоминает её тему для повторного включения. */
    fun removeChatRole(chatId: String, supply: Boolean) {
        val topic = when {
            supply && hasSupplyChat(chatId) -> getSupplyThreadId(chatId)
            !supply && hasOrderChat(chatId) -> getOrdersThreadId(chatId)
            else -> null
        } ?: return
        val pausedKey = pausedRolePrefix(supply) + chatId
        val role = if (supply) "supply" else "orders"
        val retained = (if (supply) getSupplyChatIds() else getOrdersChatIds()) - chatId
        prefs.edit().putInt(pausedKey, topic).putStringSet("${role}_chat_ids", retained)
            .remove("${role}_thread_id_$chatId").apply()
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
            "supply_number_index"
        )
        val routePrefixes = listOf(
            "orders_thread_id_", "supply_thread_id_", "message_thread_id_", "paused_chat_role_",
            requestPrefix, "deferred_$requestPrefix", "supply_num_", "prepared_supply_"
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

    /** Удаляет сохранённые настройки ранее удалённого мессенджера MAX. */
    internal fun removeRetiredSettings() {
        val obsolete = prefs.all.keys.filter { key ->
            key == "encrypted_max_bot_token" ||
                key.startsWith("max_") || key.startsWith("deferred_max_binding_request_") ||
                key.startsWith("paused_chat_role_true_") || key.startsWith("chat_title_true_")
        }
        if (obsolete.isNotEmpty()) {
            val editor = prefs.edit()
            obsolete.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    /** Очищает все настройки, сохранённые в хранилище приложения. */
    fun resetAllSettings() {
        prefs.edit().clear().apply()
    }
}