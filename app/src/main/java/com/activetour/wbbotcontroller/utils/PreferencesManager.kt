package com.activetour.wbbotcontroller.utils

import android.content.Context
import android.content.SharedPreferences

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("bot_prefs", Context.MODE_PRIVATE)

    fun reportBotError(message: String) {
        AppLog.e("Бот", message)
    }

    internal fun migrateBotErrors() {
        prefs.getStringSet("bot_errors", emptySet()).orEmpty().forEach(::reportBotError)
        prefs.edit().remove("bot_errors").apply()
    }

    // ==================== Telegram Settings ====================

    fun getBotToken(): String = prefs.getString("bot_token", "") ?: ""
    fun setBotToken(token: String) {
        val saved = token.trim()
        val editor = prefs.edit().putString("bot_token", saved)
        if (saved.substringBefore(':') != getBotToken().substringBefore(':')) {
            prefs.all.keys.filter {
                it.startsWith(requestPrefix(false)) || it.startsWith("deferred_${requestPrefix(false)}")
            }.forEach { editor.remove(it) }
        }
        editor.apply()
    }

    fun observeTelegramTokenChanges(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "bot_token") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // ==================== Bot ID ====================
//    fun getChatId(): String = prefs.getString("bot_id", "") ?: ""
//    fun setChatId(botId: String) = prefs.edit().putString("bot_id", botId).apply()

    fun getMessageThreadId(): Int = prefs.getInt("message_thread_id", 0)
    fun getMessageThreadId(chatId: String): Int {
        val chatThreadKey = "message_thread_id_$chatId"
        if (prefs.contains(chatThreadKey)) return prefs.getInt(chatThreadKey, 0)

        val configuredChatId = prefs.getString("message_thread_chat_id", null)
        if (configuredChatId != null && configuredChatId != chatId) return 0

        // A Telegram topic can only belong to a group/supergroup, never a private chat.
        if ((chatId.toLongOrNull() ?: 0L) >= 0L) return 0
        return getMessageThreadId()
    }

    fun setMessageThreadId(threadId: Int) = prefs.edit()
        .putInt("message_thread_id", threadId)
        .remove("message_thread_chat_id")
        .apply()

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

    // ==================== Orders & Supply Specific Chats and Threads ====================

    fun getOrdersChatIds(): Set<String> {
        val botId = getBotId()
        val set = prefs.getStringSet("orders_chat_ids", emptySet()) ?: emptySet()
        val blocked = getBlockedTelegramChatIds()
        return set.filter { it.isNotBlank() && it != botId && it !in blocked }.toSet()
    }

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

    fun getSupplyChatIds(): Set<String> {
        val botId = getBotId()
        val set = prefs.getStringSet("supply_chat_ids", emptySet()) ?: emptySet()
        val blocked = getBlockedTelegramChatIds()
        return set.filter { it.isNotBlank() && it != botId && it !in blocked }.toSet()
    }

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

    fun getOrdersChatId(): String = getOrdersChatIds().firstOrNull() ?: ""

    fun setOrdersChatId(chatId: String) {
        addOrdersChatId(chatId)
    }

    fun getSupplyChatId(): String = getSupplyChatIds().firstOrNull() ?: ""

    fun setSupplyChatId(chatId: String) {
        addSupplyChatId(chatId)
    }

    fun getOrdersThreadId(): Int {
        val chatId = getOrdersChatId()
        if (chatId.isNotEmpty()) {
            val key = "orders_thread_id_$chatId"
            if (prefs.contains(key)) return prefs.getInt(key, 0)
        }
        return prefs.getInt("orders_thread_id", getMessageThreadId())
    }

    fun setOrdersThreadId(threadId: Int) {
        val editor = prefs.edit()
            .putInt("orders_thread_id", threadId)
            .putInt("message_thread_id", threadId)
        if (threadId == 0) {
            editor.remove("orders_thread_id")
        }
        editor.apply()
    }

    fun getOrdersThreadId(chatId: String): Int {
        val key = "orders_thread_id_$chatId"
        if (prefs.contains(key)) return prefs.getInt(key, 0)
        if (prefs.contains("orders_thread_id")) return prefs.getInt("orders_thread_id", 0)
        return getMessageThreadId(chatId)
    }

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

    fun getSupplyThreadId(): Int {
        val chatId = getSupplyChatId()
        if (chatId.isNotEmpty()) {
            val key = "supply_thread_id_$chatId"
            if (prefs.contains(key)) return prefs.getInt(key, 0)
        }
        return prefs.getInt("supply_thread_id", getMessageThreadId())
    }

    fun setSupplyThreadId(threadId: Int) {
        val editor = prefs.edit().putInt("supply_thread_id", threadId)
        if (threadId == 0) {
            editor.remove("supply_thread_id")
        }
        editor.apply()
    }

    fun getSupplyThreadId(chatId: String): Int {
        val key = "supply_thread_id_$chatId"
        if (prefs.contains(key)) return prefs.getInt(key, 0)
        if (prefs.contains("supply_thread_id")) return prefs.getInt("supply_thread_id", 0)
        return getMessageThreadId(chatId)
    }

    fun setSupplyThreadId(chatId: String, threadId: Int) {
        addSupplyChatId(chatId)
        prefs.edit()
            .putInt("supply_thread_id_$chatId", threadId)
            .putInt("supply_thread_id", threadId)
            .apply()
    }


    // ==================== Multiple Chats ====================
    fun getBotId(): String {
        val token = getBotToken()
        return if (token.contains(":")) token.split(":").firstOrNull() ?: "" else ""
    }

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

    fun addChatId(chatId: String) {
        if (chatId.isBlank()) return
        val botId = getBotId()
        if (botId.isNotEmpty() && chatId == botId) return

        val current = getAllChatIds().toMutableSet()
        if (current.add(chatId)) {
            prefs.edit().putStringSet("all_chat_ids", current).apply()
        }
    }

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

    fun setTelegramTopicSupport(chatId: String, supported: Boolean) {
        prefs.edit().putBoolean("telegram_topics_$chatId", supported).apply()
    }

    fun markMaxTopicSupport(chatId: String, threadId: Int) {
        if (threadId > 0) prefs.edit().putBoolean("max_topics_$chatId", true).apply()
    }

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
        val sender: String?
    )

    private fun requestPrefix(isMax: Boolean) = if (isMax) "max_binding_request_" else "telegram_binding_request_"

    private fun requestKey(isMax: Boolean, request: ChatBindingRequest) =
        "${requestPrefix(isMax)}${request.chatId}_${request.topic}_${request.supplyOnly}"

    fun requestChatBinding(isMax: Boolean, request: ChatBindingRequest): Boolean {
        if (!isMax && isTelegramChatBlocked(request.chatId)) return false
        val key = requestKey(isMax, request)
        if (prefs.contains(key)) return false
        prefs.edit().putString(key, com.google.gson.Gson().toJson(request)).apply()
        return true
    }

    fun getChatBindingRequests(isMax: Boolean, includeDeferred: Boolean = true): List<ChatBindingRequest> {
        val gson = com.google.gson.Gson()
        val entries = prefs.all
        return entries.filterKeys { key ->
            key.startsWith(requestPrefix(isMax)) && (includeDeferred || entries["deferred_$key"] != true)
        }.values.mapNotNull { value ->
            (value as? String)?.let { gson.fromJson(it, ChatBindingRequest::class.java) }
        }.sortedWith(compareBy({ it.chatId }, { it.topic }, { it.supplyOnly }))
    }

    fun deferTelegramBindingRequest(request: ChatBindingRequest) {
        val key = requestKey(false, request)
        if (prefs.contains(key)) prefs.edit().putBoolean("deferred_$key", true).apply()
    }

    fun dismissChatBindingRequest(isMax: Boolean, request: ChatBindingRequest) {
        val key = requestKey(isMax, request)
        prefs.edit().remove(key).remove("deferred_$key").apply()
    }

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

    fun getChatTitle(isMax: Boolean, chatId: String): String? =
        prefs.getString("chat_title_${isMax}_$chatId", null)

    fun getTelegramBotName(): String? = prefs.getString("telegram_bot_name_${getBotId()}", null)

    fun saveTelegramBotName(token: String, name: String) {
        if (token == getBotToken()) {
            prefs.edit().putString("telegram_bot_name_${getBotId()}", name).apply()
        }
    }

    private fun telegramDirectoryPrefix() = "telegram_known_${getBotId()}_"

    fun getKnownTelegramChatIds(): Set<String> {
        val prefix = telegramDirectoryPrefix()
        val hidden = prefs.getStringSet(hiddenTelegramChatsKey(), emptySet()).orEmpty()
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet() - hidden
    }

    private fun hiddenTelegramChatsKey() = "telegram_hidden_chats_${getBotId()}"

    fun hideTelegramChatFromDirectory(chatId: String) {
        val key = hiddenTelegramChatsKey()
        val hidden = prefs.getStringSet(key, emptySet()).orEmpty()
        prefs.edit().putStringSet(key, hidden + chatId).apply()
    }

    fun showTelegramChatInDirectory(chatId: String) {
        val key = hiddenTelegramChatsKey()
        val hidden = prefs.getStringSet(key, emptySet()).orEmpty()
        prefs.edit().putStringSet(key, hidden - chatId).apply()
    }

    fun rememberTelegramChat(token: String, chatId: String, title: String?, supportsTopics: Boolean) {
        if (token != getBotToken()) return
        val editor = prefs.edit().putBoolean(telegramDirectoryPrefix() + chatId, true)
        if (!title.isNullOrBlank()) editor.putString("chat_title_false_$chatId", title)
        if (supportsTopics) editor.putBoolean("telegram_topics_$chatId", true)
        editor.apply()
    }

    fun forgetTelegramChat(chatId: String) {
        prefs.edit().remove(telegramDirectoryPrefix() + chatId).apply()
        removeChatId(chatId)
        getChatBindingRequests(false).filter { it.chatId == chatId }
            .forEach { dismissChatBindingRequest(false, it) }
    }

    fun getBlockedTelegramChatIds(): Set<String> =
        prefs.getStringSet("telegram_blocked_chat_ids", emptySet()).orEmpty().toSet()

    fun isTelegramChatBlocked(chatId: String): Boolean = chatId in getBlockedTelegramChatIds()

    fun blockTelegramChat(chatId: String) {
        prefs.edit().putStringSet("telegram_blocked_chat_ids", getBlockedTelegramChatIds() + chatId).apply()
        forgetTelegramChat(chatId)
    }

    fun unblockTelegramChat(chatId: String) {
        prefs.edit().putStringSet("telegram_blocked_chat_ids", getBlockedTelegramChatIds() - chatId).apply()
    }

    fun hasOrderChat(isMax: Boolean, chatId: String): Boolean =
        if (isMax) chatId in getMaxOrdersChats() else chatId in getOrdersChatIds()

    fun hasSupplyChat(isMax: Boolean, chatId: String): Boolean =
        if (isMax) chatId in getMaxSupplyChats() else chatId in getSupplyChatIds()

    fun isOrderTopic(isMax: Boolean, chatId: String, topic: Int): Boolean =
        if (isMax) getMaxOrdersChats()[chatId] == topic
        else hasOrderChat(false, chatId) && getOrdersThreadId(chatId) == topic

    fun isSupplyTopic(isMax: Boolean, chatId: String, topic: Int): Boolean =
        if (isMax) getMaxSupplyChats()[chatId] == topic
        else hasSupplyChat(false, chatId) && getSupplyThreadId(chatId) == topic

    private fun pausedRolePrefix(isMax: Boolean, supply: Boolean) = "paused_chat_role_${isMax}_${supply}_"

    fun getPausedChatRoles(isMax: Boolean, supply: Boolean): Map<String, Int> {
        val prefix = pausedRolePrefix(isMax, supply)
        return prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is Int) key.removePrefix(prefix) to value else null
        }.toMap()
    }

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

    fun observeChatBindings(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onChange()
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // ==================== Wildberries API Settings ====================

    fun getWbApiToken(): String = prefs.getString("wb_api_token", "") ?: ""
    fun setWbApiToken(token: String) = prefs.edit().putString("wb_api_token", token).apply()

    // ==================== URLs ====================

    fun getWbOrdersUrl(): String = prefs.getString(     // URL заказов
        "wb_orders_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders/new"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders/new"

    fun setWbOrdersUrl(url: String) = prefs.edit().putString("wb_orders_url", url).apply()

    fun getWbSuppliesUrl(): String = prefs.getString(       // URL поставок
        "wb_supplies_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies"

    fun setWbSuppliesUrl(url: String) = prefs.edit().putString("wb_supplies_url", url).apply()

    fun getWbAddOrdersUrl(): String = prefs.getString(   // URL добавления заказов
        "wb_add_orders_url",
        "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/orders"
    ) ?: "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/orders"

    fun setWbAddOrdersUrl(url: String) = prefs.edit().putString("wb_add_orders_url", url).apply()

    fun getWbIdOrdersInSupplyUrl(): String = prefs.getString(   // URL id всех заказов в поставке c определенным id
        "wb_id_orders_in_supply_url",
        "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/order-ids"
    ) ?: "https://marketplace-api.wildberries.ru/api/marketplace/v3/supplies/{supplyId}/order-ids"

    fun setWbIdOrdersInSupplyUrl(url: String) = prefs.edit().putString("wb_id_orders_in_supply_url", url).apply()

    fun getWbStickersUrl(): String = prefs.getString(  // URL стикеров заказов
        "wb_stickers_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders/stickers"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders/stickers"

    fun setWbStickersUrl(url: String) = prefs.edit().putString("wb_stickers_url", url).apply()

    fun getWBListBoxIDsUrl(): String = prefs.getString(   // URL Получить список id грузомест поставки
        "wb_list_ids_box_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"

    fun setWBListBoxIDsUrl(url: String) = prefs.edit().putString("wb_list_ids_box_url", url).apply()

    fun getWBQRCodeSuppliesUrl(): String = prefs.getString(   // URL QR-кода грузомест поставки
        "wb_qr_codes_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx/stickers"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx/stickers"

    fun setWBQRCodeSuppliesUrl(url: String) = prefs.edit().putString("wb_qr_codes_url", url).apply()

    fun getWbAddNumberCargoSpacesUrl(): String = prefs.getString(   // URL добавления грузомест
        "wb_add_number_cargo_spaces_url",
        "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/supplies/{supplyId}/trbx"

    fun setWbAddNumberCargoSpacesUrl(url: String) = prefs.edit().putString("wb_add_number_cargo_spaces_url", url).apply()

    fun getWBOrdersDetailsUrl(): String = prefs.getString(   // URL деталей заказов
        "wb_orders_details_url",
        "https://marketplace-api.wildberries.ru/api/v3/orders"
    ) ?: "https://marketplace-api.wildberries.ru/api/v3/orders"

    fun setOrdersDetailsUrl(url: String) = prefs.edit().putString("wb_orders_details_url", url).apply()

    // ==================== Application Settings ====================

    fun getNextForListSupplies(): Long = prefs.getLong("next_for_list_supplies", 0)
    fun setNextForListSupplies(next: Long) = prefs.edit().putLong("next_for_list_supplies", next).apply()

    fun getCheckIntervalMinutes(): Int = prefs.getInt("check_interval_minutes", 15)
    fun setCheckIntervalMinutes(minutes: Int) = prefs.edit().putInt("check_interval_minutes", minutes).apply()

    fun getNumberCargoSpaces(): Int = prefs.getInt("number_cargo_spaces", 0)
    fun setNumberCargoSpaces(numberCargoSpaces: Int) = prefs.edit().putInt("number_cargo_spaces", numberCargoSpaces).apply()

    // ==================== Supply Numbering ====================

    fun getSupplyNumberIndex(): Int = prefs.getInt("supply_number_index", 1)
    fun setSupplyNumberIndex(index: Int) = prefs.edit().putInt("supply_number_index", index).apply()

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

    fun resetSupplyNumbersIfAllDelivered(activeSuppliesCount: Int) {
        if (activeSuppliesCount <= 0) {
            prefs.edit().putInt("supply_number_index", 1).apply()
        }
    }

    fun getLimitForSelectionList(): Int = prefs.getInt("limit_for_selection_list", 1000)
    fun setLimitForSelectionList(limit: Int) = prefs.edit().putInt("limit_for_selection_list", limit).apply()

    fun getTypeFileQRCodes(): String = prefs.getString("type_file_qr_codes", "png") ?: "png"
    fun setTypeFileQRCodes(typeFileQRCodes: String) = prefs.edit().putString("type_file_qr_codes", typeFileQRCodes).apply()

    // ==================== Bot State (для автозапуска) ====================

    fun isBotEnabled(): Boolean = prefs.getBoolean("bot_enabled", false)
    fun setBotEnabled(enabled: Boolean) = prefs.edit().putBoolean("bot_enabled", enabled).apply()

    // ==================== Welcome Message ====================

    fun isWelcomeSent(): Boolean = prefs.getBoolean("welcome_sent", false)
    fun setWelcomeSent(sent: Boolean) = prefs.edit().putBoolean("welcome_sent", sent).apply()

    // ==================== Auto Create Supply ====================

    fun isAutoCreateSupply(): Boolean = prefs.getBoolean("auto_create_supply", true)
    fun setAutoCreateSupply(enabled: Boolean) = prefs.edit().putBoolean("auto_create_supply", enabled).apply()

    // ==================== MAX Messenger Settings ====================

    fun getMaxBotToken(): String = prefs.getString("max_bot_token", "") ?: ""
    fun setMaxBotToken(token: String) = prefs.edit().putString("max_bot_token", token).apply()

    fun getMaxOrdersChatId(): String = prefs.getString("max_orders_chat_id", "") ?: ""
    fun setMaxOrdersChatId(chatId: String) = prefs.edit().putString("max_orders_chat_id", chatId).apply()

    fun getMaxSupplyChatId(): String = prefs.getString("max_supply_chat_id", "") ?: ""
    fun setMaxSupplyChatId(chatId: String) = prefs.edit().putString("max_supply_chat_id", chatId).apply()

    fun getMaxOrdersThreadId(): Int = prefs.getInt("max_orders_thread_id", 0)
    fun setMaxOrdersThreadId(threadId: Int) = prefs.edit().putInt("max_orders_thread_id", threadId).apply()

    fun getMaxSupplyThreadId(): Int = prefs.getInt("max_supply_thread_id", 0)
    fun setMaxSupplyThreadId(threadId: Int) = prefs.edit().putInt("max_supply_thread_id", threadId).apply()

    fun getMaxOrdersChats(): Map<String, Int> =
        getMaxChats("max_orders_chats", getMaxOrdersChatId(), getMaxOrdersThreadId())

    fun getMaxSupplyChats(): Map<String, Int> =
        getMaxChats("max_supply_chats", getMaxSupplyChatId(), getMaxSupplyThreadId())

    fun registerMaxOrdersChat(chatId: String, threadId: Int) =
        registerMaxChat("max_orders_chats", chatId, threadId)

    fun registerMaxSupplyChat(chatId: String, threadId: Int) =
        registerMaxChat("max_supply_chats", chatId, threadId)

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

    fun clearMaxChatBindings() {
        prefs.edit().remove("max_orders_chats").remove("max_supply_chats").apply()
    }

    private fun getMaxChats(key: String, manualChatId: String, manualThreadId: Int): Map<String, Int> =
        buildMap {
            if (manualChatId.isNotBlank()) put(manualChatId.trim(), manualThreadId)
            putAll(getRegisteredMaxChats(key))
        }

    private fun getRegisteredMaxChats(key: String): Map<String, Int> =
        prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { entry ->
            val chatId = entry.substringBeforeLast(':')
            val threadId = entry.substringAfterLast(':').toIntOrNull()
            if (chatId.isBlank() || threadId == null) null else chatId to threadId
        }.toMap()

    private fun registerMaxChat(key: String, chatId: String, threadId: Int) {
        if (chatId.isBlank()) return
        val chats = getRegisteredMaxChats(key) + (chatId to threadId)
        prefs.edit().putStringSet(key, chats.map { (id, topic) -> "$id:$topic" }.toSet()).apply()
    }

    fun isMaxBotEnabled(): Boolean = prefs.getBoolean("max_bot_enabled", false)
    fun setMaxBotEnabled(enabled: Boolean) = prefs.edit().putBoolean( "max_bot_enabled", enabled).apply()

    fun getMaxCheckIntervalMinutes(): Int = prefs.getInt("max_check_interval_minutes", 15)
    fun setMaxCheckIntervalMinutes(minutes: Int) = prefs.edit().putInt("max_check_interval_minutes", minutes).apply()

    fun hasPendingAppUpdate(firstInstallTime: Long, lastUpdateTime: Long): Boolean =
        lastUpdateTime > firstInstallTime && prefs.getLong("last_announced_app_update", 0L) < lastUpdateTime

    fun markAppUpdateAnnounced(lastUpdateTime: Long) {
        prefs.edit().putLong("last_announced_app_update", lastUpdateTime).apply()
    }

    /** Restore each command's saved role and topic without generating chat replies. */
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

    // ==================== App Version Tracking ====================

    fun getLastAppVersion(): String = prefs.getString("last_app_version", "") ?: ""
    fun setLastAppVersion(version: String) = prefs.edit().putString("last_app_version", version).apply()

    // ==================== Helper Methods ====================

    fun isBotConfigured(): Boolean {
        return getBotToken().isNotEmpty() && getWbApiToken().isNotEmpty()
    }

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

    fun resetAllSettings() {
        prefs.edit().clear().apply()
    }
}