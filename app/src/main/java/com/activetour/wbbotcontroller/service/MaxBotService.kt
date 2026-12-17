package com.activetour.wbbotcontroller.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.activetour.wbbotcontroller.utils.AppLog as Log
import androidx.core.app.NotificationCompat
import com.activetour.wbbotcontroller.MainActivity
import com.activetour.wbbotcontroller.R
import com.activetour.wbbotcontroller.model.StickerForOrder
import com.activetour.wbbotcontroller.model.WBOrder
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import com.activetour.wbbotcontroller.utils.UserJournalMessage as Notice
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class MaxBotService : Service() {

    companion object {
        private const val TAG = "MaxBotService"
        private const val NOTIFICATION_ID = 2002
        private const val CHANNEL_ID = "MaxBotChannel"

        var isRunning = false
            private set
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var preferencesManager: PreferencesManager
    private var maxClient: MaxBotClient? = null
    private val pendingSupplies = mutableMapOf<Pair<String, Int>, String>()
    private var lastUpdateOffset: Long = 0

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate: запуск MAX Bot Service")
        preferencesManager = PreferencesManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = intent?.getStringExtra("command")
        Log.d(TAG, "onStartCommand: command = $command")

        if (!isRunning) {
            startForegroundServiceNotification()
            isRunning = true
            startMaxBotWorker()
        }

        if (command == "checkNow") {
            serviceScope.launch {
                checkAndNotifyAboutOrders()
            }
        }

        return START_STICKY
    }

    private fun startMaxBotWorker() {
        serviceScope.launch {
            val token = preferencesManager.getMaxBotToken()
            if (token.isBlank()) {
                Log.w(TAG, "Токен MAX Мессенджера пуст")
                SystemJournal.publish(Notice.MAX_TOKEN_MISSING)
                return@launch
            }

            maxClient = MaxBotClient(token)
            Log.d(TAG, "✅ MAX Bot Client инициализирован")

            // Фоновый опрос Long Polling для MAX
            while (isRunning) {
                try {
                    val updatesJson = maxClient?.getUpdates(lastUpdateOffset)
                    if (!updatesJson.isNullOrBlank()) {
                        processMaxUpdates(updatesJson)
                    }
                    delay(3000)
                } catch (e: Exception) {
                    Log.e(TAG, "Ошибка опроса MAX API: ${e.message}")
                    delay(10000)
                }
            }
        }
    }

    private suspend fun processMaxUpdates(json: String) {
        try {
            val root = JsonParser.parseString(json).asJsonObject
            if (!root.has("result")) return

            val array = root.getAsJsonArray("result")
            for (elem in array) {
                val updateObj = elem.asJsonObject
                val updateId = updateObj.get("update_id").asLong
                if (updateId >= lastUpdateOffset) {
                    lastUpdateOffset = updateId + 1
                }

                if (updateObj.has("message")) {
                    val msg = updateObj.getAsJsonObject("message")
                    val chatId = msg.get("chat_id").asString
                    val text = msg.get("text")?.asString.orEmpty().trim()
                    val threadId = msg.get("thread_id")?.asInt ?: 0

                    preferencesManager.markMaxTopicSupport(chatId, threadId)
                    val title = msg.get("chat_title")?.takeIf { it.isJsonPrimitive }?.asString
                    val sender = msg.get("sender")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.get("user_id")?.takeIf { it.isJsonPrimitive }?.asString
                    handleChatAction(chatId, threadId) { handleMaxMessage(chatId, text, threadId, title, sender) }
                } else if (updateObj.has("callback")) {
                    val cb = updateObj.getAsJsonObject("callback")
                    val chatId = cb.get("chat_id").asString
                    val payload = cb.get("payload")?.asString.orEmpty()
                    val threadId = cb.get("thread_id")?.asInt ?: 0

                    preferencesManager.markMaxTopicSupport(chatId, threadId)
                    handleChatAction(chatId, threadId) { handleMaxCallback(chatId, payload, threadId) }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка обработки входящих сообщений MAX: ${e.message}")
        }
    }

    private suspend fun handleChatAction(chatId: String, threadId: Int, action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка выполнения команды MAX.", e)
            SystemJournal.publish(Notice.COMMAND_FAILED)
            sendMaxMessage(chatId, "⚠️ Не удалось выполнить команду. Если это передача в доставку, проверьте статус поставки перед повтором.", threadId)
        }
    }

    private suspend fun commandFailure(chatId: String, threadId: Int, message: String, notice: Notice) {
        Log.w(TAG, message)
        SystemJournal.publish(notice)
        sendMaxMessage(chatId, "⚠️ $message", threadId)
    }

    private fun isApprovedTopic(chatId: String, threadId: Int) =
        preferencesManager.isOrderTopic(true, chatId, threadId) ||
            preferencesManager.isSupplyTopic(true, chatId, threadId)

    private suspend fun handleMaxMessage(chatId: String, text: String, threadId: Int, title: String?, sender: String?) {
        val cleanText = text.substringBefore("@").trim()
        val supplyRequest = text == "ПОСТАВКА"
        val startRequest = cleanText.equals("СТАРТ", ignoreCase = true) || cleanText.equals("/start", ignoreCase = true)
        if (startRequest || supplyRequest) {
            if (supplyRequest && !preferencesManager.hasOrderChat(true, chatId) &&
                !preferencesManager.hasSupplyChat(true, chatId)
            ) {
                sendMaxMessage(chatId, "Сначала отправьте СТАРТ и дождитесь подтверждения владельца.", threadId)
                return
            }
            val request = PreferencesManager.ChatBindingRequest(chatId, threadId, supplyRequest, threadId > 0, title, sender)
            if (preferencesManager.requestChatBinding(true, request)) {
                Log.i(TAG, "Запрос привязки MAX. Чат $chatId, тема $threadId.")
                SystemJournal.publish(Notice.BINDING_REQUEST)
            }
            sendMaxMessage(
                chatId,
                "Заявка отправлена. После подтверждения владельцем меню станет доступно.\n\n" +
                    getString(R.string.chat_menu_hint),
                threadId
            )
            return
        }

        if (!isApprovedTopic(chatId, threadId)) return
        val origin = chatId to threadId
        val pendingSupply = pendingSupplies[origin]
        if (pendingSupply != null && preferencesManager.isSupplyTopic(true, chatId, threadId)) {
            val count = cleanText.toIntOrNull()
            when {
                cleanText.equals("Отмена", ignoreCase = true) || cleanText.equals("/cancel", ignoreCase = true) -> {
                    pendingSupplies.remove(origin)
                }
                count != null && count > 0 -> {
                    pendingSupplies.remove(origin)
                    preferencesManager.setNumberCargoSpaces(count)
                    sendToDeliveryAndGetQRCodes(chatId, threadId, pendingSupply, count)
                }
                else -> {
                    SystemJournal.publish(Notice.BOX_COUNT_REQUIRED)
                    sendMaxMessage(chatId, "Укажите количество коробок числом больше 0 или отправьте «Отмена».", threadId)
                }
            }
            return
        }

        when {
            cleanText.contains("проверить заказы", ignoreCase = true) || cleanText.equals("/check", ignoreCase = true) -> {
                checkAndNotifyAboutOrders(chatId, threadId)
            }

            cleanText.contains("сформировать поставку", ignoreCase = true) || cleanText.equals("/supply", ignoreCase = true) -> {
                selectSupply(chatId, threadId, forDelivery = false)
            }

            cleanText.contains("передать в доставку", ignoreCase = true) || cleanText.equals("/deliver", ignoreCase = true) -> {
                selectSupply(chatId, threadId, forDelivery = true)
            }

            cleanText.equals("Меню", ignoreCase = true) || cleanText.equals("/menu", ignoreCase = true) -> {
                sendMaxMessage(chatId, "Меню:", threadId, createMaxBotMenu(chatId, threadId))
            }

            cleanText.equals("/status", ignoreCase = true) -> {
                sendMaxMessage(
                    chatId,
                    "✅ *Статус MAX Бота: Работает 🟢*\nВремя: ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss dd.MM.yyyy"))}",
                    threadId
                )
            }
        }
    }

    private suspend fun handleMaxCallback(chatId: String, payload: String, threadId: Int) {
        if (!isApprovedTopic(chatId, threadId)) return
        if (payload.startsWith("select_supply:")) {
            prepareSupply(chatId, threadId, payload.removePrefix("select_supply:"))
            return
        }
        if (payload.startsWith("deliver_supply:")) {
            deliverActiveSupply(chatId, threadId, payload.removePrefix("deliver_supply:"))
            return
        }
        when (payload) {
            "cmd_check" -> checkAndNotifyAboutOrders(chatId, threadId)
            "cmd_supply" -> selectSupply(chatId, threadId, forDelivery = false)
            "cmd_deliver" -> selectSupply(chatId, threadId, forDelivery = true)
            "cmd_status" -> {
                sendMaxMessage(
                    chatId,
                    "✅ *Статус MAX Бота: Работает 🟢*\nВремя: ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss dd.MM.yyyy"))}",
                    threadId
                )
            }
            "cmd_cancel" -> {
                pendingSupplies.remove(chatId to threadId)
            }
        }
    }

    private fun createMaxBotMenu(chatId: String, threadId: Int): List<List<MaxButton>> {
        val ordersThread = preferencesManager.getMaxOrdersChats()[chatId]
        val supplyThread = preferencesManager.getMaxSupplyChats()[chatId]
        return buildList {
            if (ordersThread == threadId) {
                add(listOf(MaxButton("🔍 Проверить заказы", "cmd_check")))
            }
            if (supplyThread == threadId) {
                add(listOf(MaxButton("📦 Сформировать поставку", "cmd_supply"), MaxButton("🚚 Передать в доставку", "cmd_deliver")))
            }
            add(listOf(MaxButton("📊 Статус", "cmd_status"), MaxButton("❌ Отмена", "cmd_cancel")))
        }
    }

    private suspend fun sendMaxMessage(chatId: String, text: String, threadId: Int = 0, buttons: List<List<MaxButton>>? = null) {
        maxClient?.sendMessage(chatId, text, threadId, buttons)
    }

    private suspend fun checkAndNotifyAboutOrders(chatId: String? = null, threadId: Int = 0) {
        if (chatId != null && !preferencesManager.isOrderTopic(true, chatId, threadId)) return
        try {
            val orderChecker = WbOrderChecker(applicationContext)
            val newOrders = orderChecker.getNewOrders()

            if (newOrders.isEmpty()) {
                if (chatId != null) {
                    sendMaxMessage(chatId, "Новых заказов нет.", threadId)
                    SystemJournal.publish(Notice.NO_ORDERS)
                }
                return
            }

            val ordersMessage = buildString {
                newOrders.forEach { order ->
                    appendLine()
                    appendLine("• *${order.article}*")
                    appendLine("  Номер: `${order.id}`")
                    appendLine("  Дата: ${order.createdAt}")
                }
            }

            val broadcast = ChatBroadcast(preferencesManager)
            val message = "📦 *Поступили новые заказы WB:*$ordersMessage"
            val maxSent = broadcast.sendMaxOrders(message)
            val telegramSent = broadcast.sendTelegramOrders(message)
            SystemJournal.publish(when {
                broadcast.maxOrders.isEmpty() && broadcast.telegramOrders.isEmpty() -> Notice.ORDER_CHAT_MISSING
                maxSent && telegramSent -> Notice.ORDERS_SENT
                else -> Notice.ORDERS_NOT_SENT
            })
            if (chatId != null) {
                if (broadcast.maxOrders.isEmpty() && broadcast.telegramOrders.isEmpty()) {
                    sendMaxMessage(chatId, "Найдены новые заказы, но чаты для рассылки не настроены.", threadId)
                } else if (!maxSent || !telegramSent) {
                    sendMaxMessage(chatId, "⚠️ Новые заказы найдены, но рассылка дошла не до всех чатов. Подробности в журнале приложения.", threadId)
                } else if (broadcast.maxOrders[chatId] != threadId) {
                    sendMaxMessage(chatId, "✅ Проверка завершена. Найдено новых заказов: ${newOrders.size}.", threadId)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка проверки заказов в MAX.", e)
            SystemJournal.publish(Notice.ORDER_CHECK_FAILED)
            if (chatId != null) {
                sendMaxMessage(chatId, "⚠️ Не удалось проверить заказы Wildberries.", threadId)
            }
        }
    }

    private suspend fun selectSupply(chatId: String, threadId: Int, forDelivery: Boolean) {
        if (!preferencesManager.isSupplyTopic(true, chatId, threadId)) return
        val supplies = WbSupplyChecker(applicationContext).getActiveSupplies(failOnError = true)
        val action = if (forDelivery) "передачи в доставку" else "формирования"
        when (supplies.size) {
            0 -> commandFailure(chatId, threadId, "Нет активных поставок для $action.", Notice.SUPPLY_NOT_FOUND)
            1 -> if (forDelivery) {
                deliverActiveSupply(chatId, threadId, supplies.single())
            } else {
                prepareSupply(chatId, threadId, supplies.single())
            }
            else -> {
                val prefix = if (forDelivery) "deliver_supply:" else "select_supply:"
                val buttons = supplies.map { id -> listOf(MaxButton(id, prefix + id)) }
                sendMaxMessage(chatId, "Выберите поставку для $action.", threadId, buttons)
            }
        }
    }

    private suspend fun prepareSupply(chatId: String, threadId: Int, supplyId: String) {
        if (!preferencesManager.isSupplyTopic(true, chatId, threadId)) return
        pendingSupplies[chatId to threadId] = supplyId
        sendMaxMessage(chatId, "Поставка $supplyId. Укажите количество коробок числом больше 0 или отправьте «Отмена».", threadId)
    }

    private suspend fun sendToDeliveryAndGetQRCodes(chatId: String, threadId: Int, activeSupply: String, cargoSpaces: Int) {
        if (!preferencesManager.isSupplyTopic(true, chatId, threadId)) return
        var incomplete = false
        var uploadFailed = false
        val broadcast = ChatBroadcast(preferencesManager)

        suspend fun notifyFailure(message: String, notice: Notice) {
            incomplete = true
            commandFailure(chatId, threadId, message, notice)
        }

        suspend fun sendSupplyFile(file: File, caption: String) {
            val maxSent = broadcast.sendMaxSupplyDocument(file, caption)
            val telegramSent = broadcast.sendTelegramSupplyDocument(file, caption)
            if (!maxSent || !telegramSent) uploadFailed = true
        }

        try {
            if (broadcast.maxSupplies.isEmpty() && broadcast.telegramSupplies.isEmpty()) {
                notifyFailure("Чаты для документов поставки не настроены.", Notice.DOCUMENT_CHAT_MISSING)
                return
            }
            if (activeSupply !in WbSupplyChecker(applicationContext).getActiveSupplies(failOnError = true)) {
                notifyFailure("Выбранная поставка уже не активна. Выберите другую.", Notice.SUPPLY_NO_LONGER_ACTIVE)
                return
            }

            val delivery = WBDeliveryAndQRCodes(applicationContext)
            val addCargoResult = delivery.addCargoLocations(activeSupply, cargoSpaces)
            if (!addCargoResult.success) {
                incomplete = true
                val message = SystemJournal.redact(addCargoResult.errorMessage.orEmpty().ifBlank {
                    "Не удалось добавить грузоместа."
                })
                SystemJournal.publish(message, warning = true)
                sendMaxMessage(chatId, "⚠️ $message", threadId)
            }

            val qrResult = delivery.getQRCodesSuppliesWithDetails(activeSupply)
            if (qrResult.files.isNotEmpty()) {
                qrResult.files.forEachIndexed { idx, file ->
                    sendSupplyFile(file, "📷 QR-стикер коробки ${idx + 1} поставки `$activeSupply`")
                }
            } else {
                Log.e(TAG, "Не удалось получить QR-код поставки $activeSupply. Причина: ${qrResult.errorMessage.orEmpty()}")
                notifyFailure("Не удалось получить QR-код поставки.", Notice.QR_FAILED)
            }

            val stickers = delivery.getStickersForOrders(activeSupply)
            if (stickers.isNotEmpty()) {
                val mergedPdf = delivery.createMergedStickersPdf(stickers, activeSupply)
                if (mergedPdf != null && mergedPdf.exists()) {
                    sendSupplyFile(mergedPdf, "🏷 Стикеры заказов - ${stickers.size} шт.")
                } else {
                    stickers.forEach { sticker ->
                        sendSupplyFile(sticker.file, "🏷 Стикер заказа №${sticker.orderId}")
                    }
                }
            } else {
                notifyFailure("Стикеры для заказов в поставке не найдены.", Notice.STICKERS_FAILED)
            }

            val excelFile = delivery.generateSelectionSheet(activeSupply, stickers)
            if (excelFile != null && excelFile.exists()) {
                sendSupplyFile(excelFile, "📋 Лист подбора")
            } else {
                notifyFailure("Не удалось сформировать лист подбора.", Notice.PICK_LIST_FAILED)
            }
            if (uploadFailed) {
                notifyFailure("Часть документов не удалось отправить. Проверьте привязку чата поставок.", Notice.DOCUMENTS_NOT_SENT)
            }
            if (!incomplete) {
                SystemJournal.publish(Notice.DOCUMENTS_SENT)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка обработки поставки MAX.", e)
            notifyFailure("Не удалось сформировать поставку. Обратитесь к владельцу бота.", Notice.SUPPLY_FAILED)
        }
    }

    private suspend fun deliverActiveSupply(chatId: String, threadId: Int, activeSupply: String) {
        if (!preferencesManager.isSupplyTopic(true, chatId, threadId)) return
        val supplyChecker = WbSupplyChecker(applicationContext)
        if (activeSupply !in supplyChecker.getActiveSupplies(failOnError = true)) {
            commandFailure(chatId, threadId, "Выбранная поставка уже не активна. Выберите другую.", Notice.SUPPLY_NO_LONGER_ACTIVE)
            return
        }

        val delivery = WBDeliveryAndQRCodes(applicationContext)
        val result = delivery.sendToDeliveryWithDetails(activeSupply)

        if (result.success) {
            sendMaxMessage(
                chatId,
                "✅ Поставка `$activeSupply` успешно переведена в статус 'В доставке' в MAX!",
                threadId
            )
            Log.i(TAG, "Поставка $activeSupply переведена в доставку (MAX).")
            SystemJournal.publish(Notice.SUPPLY_DELIVERED)
        } else {
            Log.e(TAG, "Не удалось перевести поставку $activeSupply в доставку. Причина: ${result.errorMessage.orEmpty()}")
            SystemJournal.publish(result.journalNotice ?: Notice.DELIVERY_FAILED)
            sendMaxMessage(
                chatId,
                "⚠️ " + (result.userMessage ?: "Не удалось передать поставку в доставку. Проверьте её статус перед повтором."),
                threadId
            )
        }
    }

    private fun startForegroundServiceNotification() {
        val channelId = CHANNEL_ID
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "MAX Bot Service",
                NotificationManager.IMPORTANCE_LOW
            )
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("WB MAX Bot Controller")
            .setContentText("MAX Мессенджер бот запущен")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        serviceScope.cancel()
    }
}