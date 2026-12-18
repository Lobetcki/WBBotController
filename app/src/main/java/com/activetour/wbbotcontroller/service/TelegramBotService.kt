package com.activetour.wbbotcontroller.service

import android.app.Notification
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
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.activetour.wbbotcontroller.MainActivity
import com.activetour.wbbotcontroller.R
import com.activetour.wbbotcontroller.model.WBOrder
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import com.activetour.wbbotcontroller.utils.UserJournalMessage as Notice
import com.activetour.wbbotcontroller.worker.CheckOrdersWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.telegram.telegrambots.meta.api.methods.GetMe
import kotlinx.coroutines.withContext
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands
import kotlinx.coroutines.sync.withLock
import org.telegram.telegrambots.meta.api.methods.send.SendDocument
import org.telegram.telegrambots.meta.api.methods.send.SendMessage
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage
import org.telegram.telegrambots.meta.api.objects.InputFile
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class TelegramBotService : Service(), LongPollingSingleThreadUpdateConsumer {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var telegramClient: OkHttpTelegramClient
    private var activeTelegramToken = ""
    private lateinit var botApplication: TelegramBotsLongPollingApplication
    private lateinit var preferencesManager: PreferencesManager

    private val orderCheckMutex = kotlinx.coroutines.sync.Mutex()

    private val pendingSupplies = java.util.concurrent.ConcurrentHashMap<ReplyTarget, String>()

    companion object {
        private const val TAG = "TelegramBotService"
        private val running = MutableStateFlow(false)
        val runningState = running.asStateFlow()
        val isRunning: Boolean get() = running.value
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "TelegramBotChannel"
        private const val PERIODIC_WORK_NAME = "telegram_bot_periodic_check"
    }

    private var wbRoutingGeneration = 0L
    private var startupRequested = false
    private var stopObservingToken: (() -> Unit)? = null
    private var stopObservingWbRouting: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        preferencesManager = PreferencesManager(this)
        wbRoutingGeneration = preferencesManager.getWbRoutingGeneration()
        stopObservingToken = preferencesManager.observeTelegramTokenChanges {
            preferencesManager.setBotEnabled(false)
            stopSelf()
            Log.i(TAG, "Токен Telegram изменён. Нажмите «Включить бот», чтобы подключить нового бота.")
            SystemJournal.publish(Notice.TELEGRAM_TOKEN_CHANGED)
        }
        stopObservingWbRouting = preferencesManager.observeWbRoutingChanges {
            stopSelf()
        }
    }

    private fun isCurrentWbRouting(): Boolean =
        wbRoutingGeneration == preferencesManager.getWbRoutingGeneration()

    private data class ReplyTarget(val chatId: String, val threadId: Int)

    private fun reply(target: ReplyTarget, message: String) {
        sendMessage(target.chatId, message, target.threadId)
    }

    private fun commandFailure(message: String, target: ReplyTarget?, notice: Notice) {
        reportError(message, notice)
        target?.let { reply(it, "⚠️ $message") }
    }

    private fun launchCommand(target: ReplyTarget, failureMessage: String, notice: Notice, operation: suspend () -> Unit) {
        serviceScope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, failureMessage, e)
                commandFailure(failureMessage, target, notice)
            }
        }
    }

    private fun reportError(message: String, notice: Notice) {
        preferencesManager.reportBotError(message)
        SystemJournal.publish(notice)
    }

    private fun startBot() {
        Log.d(TAG, "========== startBot: НАЧАЛО ==========")

        try {
            val token = preferencesManager.getBotToken()
            if (token.isEmpty()) {
                Log.e(TAG, "❌ startBot: токен ПУСТ!")
                reportError("Токен Telegram-бота не настроен.", Notice.TELEGRAM_TOKEN_MISSING)
                stopSelf()
                return
            }

            Log.d(TAG, "startBot: создание OkHttpTelegramClient...")
            activeTelegramToken = token
            telegramClient = OkHttpTelegramClient(token)
            Log.d(TAG, "✅ startBot: OkHttpTelegramClient создан")

            serviceScope.launch {
                try {
                    Log.d(TAG, "startBot: создание TelegramBotsLongPollingApplication...")
                    botApplication = TelegramBotsLongPollingApplication()
                    Log.d(TAG, "✅ startBot: TelegramBotsLongPollingApplication создан")

                    Log.d(TAG, "startBot: регистрация бота...")
                    val bot = telegramClient.execute(GetMe())
                    preferencesManager.saveTelegramBotName(token, telegramBotDisplayName(bot))
                    @Suppress("DEPRECATION")
                    val packageInfo = packageManager.getPackageInfo(packageName, 0)
                    val updated = preferencesManager.hasPendingAppUpdate(
                        packageInfo.firstInstallTime, packageInfo.lastUpdateTime
                    )
                    if (updated) preferencesManager.restoreChatBindings()
                    botApplication.registerBot(token, this@TelegramBotService)
                    running.value = true
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, createNotification())
                    if (updated) {
                        val message = getString(
                            R.string.app_updated_chat_message,
                            packageInfo.versionName.orEmpty()
                        )
                        Log.i(TAG, message)
                        SystemJournal.publish(message, warning = false)
                        sendBotStatusToBoundChats(message)
                        preferencesManager.markAppUpdateAnnounced(packageInfo.lastUpdateTime)
                    } else {
                        Log.i(TAG, "Бот запущен")
                        SystemJournal.publish(Notice.BOT_STARTED)
                        showAndroidNotification("Бот запущен", "Telegram-бот подключён.")
                        sendBotStatusToBoundChats("Бот запущен")
                    }
                    Log.d(TAG, "✅ startBot: бот успешно зарегистрирован")

                    registerBotCommands()

                    val botId = token.split(":").firstOrNull() ?: ""
                    if (botId.isNotEmpty()) {
                        Log.d(TAG, "✅ ID бота: $botId")
                    }

                    Log.d(TAG, "startBot: запуск периодической проверки...")
                    startPeriodicCheck(delayFirstCheck = updated)
                    Log.d(TAG, "✅ startBot: периодическая проверка запущена")

                    // Проверяем заказы только если уже есть активный чат
                    if (!updated && preferencesManager.getAllChatIds().isNotEmpty()) {
                        Log.d(TAG, "startBot: первая проверка заказов...")
                        withContext(Dispatchers.IO) {
                            checkAndNotifyAboutOrders()
                        }
                        Log.d(TAG, "✅ startBot: первая проверка выполнена")
                    }

                    Log.d(TAG, "Привязанные чаты: ${preferencesManager.getAllChatIds().joinToString().ifEmpty { "нет" }}.")

                } catch (e: Exception) {
                    Log.e(TAG, "❌ startBot: ОШИБКА в корутине!", e)



                    reportError("Не удалось запустить Telegram-бота. Проверьте токен и подключение к интернету.", Notice.START_FAILED)
                    stopSelf()
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "❌ startBot: ОШИБКА вне корутины!", e)
            reportError("Не удалось запустить Telegram-бота.", Notice.START_FAILED)
            stopSelf()
        }

        Log.d(TAG, "========== startBot: КОНЕЦ ==========")
    }

    /**
     * Запуск периодической проверки через WorkManager
     */
    private fun startPeriodicCheck(delayFirstCheck: Boolean) {
        Log.d(TAG, "---------- startPeriodicCheck: НАЧАЛО ----------")

        try {
            val minutes = preferencesManager.getCheckIntervalMinutes().toLong()
            val actualInterval = if (minutes < 15) 15 else minutes
            Log.d(TAG, "startPeriodicCheck: интервал = $actualInterval минут")

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val periodicWorkRequest = PeriodicWorkRequestBuilder<CheckOrdersWorker>(
                actualInterval, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .apply { if (delayFirstCheck) setInitialDelay(actualInterval, TimeUnit.MINUTES) }
                .build()

            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                if (delayFirstCheck) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
                periodicWorkRequest
            )
            Log.d(TAG, "✅ startPeriodicCheck: WorkManager выполнен")

        } catch (e: Exception) {
            Log.e(TAG, "❌ startPeriodicCheck: ОШИБКА!", e)
            reportError("Не удалось запланировать автоматическую проверку заказов.", Notice.AUTO_CHECK_FAILED)
        }

        Log.d(TAG, "---------- startPeriodicCheck: КОНЕЦ ----------")
    }

    /**
     * Автоматическая проверка заказов (отправка во все чаты)
     */
    private fun isSupplyTopic(target: ReplyTarget) =
        preferencesManager.isSupplyTopic(false, target.chatId, target.threadId)

    private fun isApprovedTopic(target: ReplyTarget) =
        isSupplyTopic(target) || preferencesManager.isOrderTopic(false, target.chatId, target.threadId)

    private suspend fun checkAndNotifyAboutOrders(target: ReplyTarget? = null, fromApp: Boolean = false) {
        if (target != null && !preferencesManager.isOrderTopic(false, target.chatId, target.threadId)) return
        if (!orderCheckMutex.tryLock()) return
        try {
            val orders = WbOrderChecker(applicationContext).getNewOrders().distinctBy { it.id }
            if (orders.isEmpty()) {
                if (target != null) reply(target, "Новых заказов нет.")
                if (target != null || fromApp) SystemJournal.publish(Notice.NO_ORDERS)
                return
            }
            val added = assignOrdersToSupplies(orders, target)
            if (fromApp && added > 0) Log.i(TAG, "Проверка завершена. Добавлено заказов в поставки: $added.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка проверки заказов Wildberries", e)
            commandFailure("Не удалось проверить заказы Wildberries.", target, Notice.ORDER_CHECK_FAILED)
        } finally {
            orderCheckMutex.unlock()
        }
    }

    private data class SupplyTraits(
        val warehouseId: Long,
        val cargoType: Int,
        val crossBorderType: Int,
        val isB2b: Boolean
    )

    private fun WBOrder.supplyTraits(): SupplyTraits? {
        return SupplyTraits(warehouseId ?: return null, cargoType ?: return null,
            crossBorderType ?: return null, options?.isB2B ?: return null)
    }

    private suspend fun assignOrdersToSupplies(orders: List<WBOrder>, target: ReplyTarget?): Int {
        val groups = orders.groupBy { it.supplyTraits() }
        groups[null]?.let {
            reportUnassignedOrders(it, "Wildberries не указал склад или признаки заказа.", target)
        }
        if (groups.keys.none { it != null }) return 0

        val checker = WbSupplyChecker(applicationContext)
        val delivery = WBDeliveryAndQRCodes(applicationContext)
        val supplies = checker.getActiveSupplyRecords(failOnError = true)
            .sortedByDescending { it.createdAt }
        if (preferencesManager.resetSupplyNumbersIfAllDelivered(supplies.size)) {
            SystemJournal.publish(Notice.SUPPLY_NUMBERING_RESET)
        }
        val supplyOrders = supplies.associate { it.id to delivery.getOrderIdsList(it.id) }
        val sampleIds = supplyOrders.values.mapNotNull { it?.firstOrNull() }.toSet()
        val knownOrders = mutableMapOf<Long, WBOrder>()
        if (sampleIds.isNotEmpty()) {
            val now = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)
            val earliest = now.minusMonths(3).toEpochSecond()
            var end = now.toEpochSecond()
            repeat(4) {
                val missingIds = sampleIds - knownOrders.keys
                if (missingIds.isNotEmpty() && end >= earliest) {
                    val start = maxOf(earliest, end - 29L * 24 * 60 * 60)
                    delivery.getOrdersDetailsBySupply(missingIds.toList(), start, end)
                        .orEmpty().associateByTo(knownOrders) { it.id }
                    end = start - 1
                }
            }
        }

        val usedSupplies = mutableSetOf<String>()
        val broadcast = ChatBroadcast(preferencesManager)
        var added = 0
        var allNotificationsSent = true
        for ((traits, group) in groups) {
            if (traits == null) continue
            val candidates = supplies.filter { it.id !in usedSupplies }
            val matching = candidates.firstOrNull { supply ->
                val sampleId = supplyOrders[supply.id]?.firstOrNull()
                sampleId?.let(knownOrders::get)?.supplyTraits() == traits
            }
            val empty = candidates.firstOrNull { supplyOrders[it.id]?.isEmpty() == true }
            val selected = matching ?: empty
            if (selected == null && candidates.any {
                    val existing = supplyOrders[it.id]
                    existing == null || (existing.isNotEmpty() &&
                        knownOrders[existing.first()]?.supplyTraits() == null)
                }
            ) {
                reportUnassignedOrders(group, "Не удалось проверить совместимость открытых поставок со складом ${traits.warehouseId}.", target)
                continue
            }

            val supplyId = selected?.id ?: checker.createSupply(
                "Поставка от ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))} · склад ${traits.warehouseId}"
            )
            if (supplyId == null) {
                reportUnassignedOrders(group, "Wildberries не создал поставку для склада ${traits.warehouseId}.", target)
                continue
            }

            usedSupplies.add(supplyId)
            val chunks = group.chunked(100)
            val assigned = mutableListOf<WBOrder>()
            for ((index, batch) in chunks.withIndex()) {
                if (!checker.addOrdersToSupply(supplyId, batch.map { it.id })) {
                    reportUnassignedOrders(chunks.drop(index).flatten(), "Не удалось подтвердить добавление в поставку $supplyId.", target)
                    break
                }
                assigned += batch
            }
            if (assigned.isEmpty()) continue

            var supplyNotificationsSent = true
            for (ordersInMessage in assigned.chunked(20)) {
                val message = buildString {
                    val supplyNumber = preferencesManager.getSupplyNumber(supplyId)
                    val label = if (selected == null) "В НОВУЮ (созданную мной) поставку" else "В поставку"
                    appendLine("$label №$supplyNumber: $supplyId добавлены заказы:")
                    for (order in ordersInMessage) {
                        appendLine()
                        appendLine("• *${order.article}*")
                        appendLine("  Номер: `${order.id}`")
                        appendLine("  Дата: ${order.createdAt?.replace("T", " ")?.replace("Z", "")}")
                    }
                    appendLine("В поставке заказов: ${supplyOrders[supplyId].orEmpty().size + assigned.size}")
                }
                val telegramSent = sendOrdersMessageToAllChats(message)
                val maxSent = broadcast.sendMaxOrders(message)
                supplyNotificationsSent = supplyNotificationsSent && telegramSent && maxSent
            }
            allNotificationsSent = allNotificationsSent && supplyNotificationsSent
            added += assigned.size
            SystemJournal.publish(Notice.ORDERS_ADDED)
            SystemJournal.publish(when {
                broadcast.telegramOrders.isEmpty() && broadcast.maxOrders.isEmpty() -> Notice.ORDER_CHAT_MISSING
                supplyNotificationsSent -> Notice.ORDERS_SENT
                else -> Notice.ORDERS_NOT_SENT
            })
        }

        if (target != null && added > 0) {
            if (!allNotificationsSent) {
                reply(target, "⚠️ Заказы добавлены, но рассылка дошла не до всех чатов. Подробности в журнале приложения.")
            } else if (target.chatId !in preferencesManager.getOrdersChatIds() ||
                target.threadId != preferencesManager.getOrdersThreadId(target.chatId)
            ) {
                reply(target, "✅ Проверка завершена. Добавлено заказов в поставки: $added.")
            }
        }
        return added
    }

    private fun reportUnassignedOrders(orders: List<WBOrder>, reason: String, target: ReplyTarget?) {
        for (batch in orders.chunked(100)) {
            val ids = batch.joinToString { it.id.toString() }
            val message = "Заказы $ids остались без подтверждённой поставки. $reason"
            SystemJournal.publish(message, warning = true)
            if (target != null) reply(target, "⚠️ $message")
        }
    }

    private fun enqueueTelegramBinding(request: PreferencesManager.ChatBindingRequest) {
        if (!preferencesManager.requestChatBinding(false, request)) return
        Log.i(TAG, "Запрос привязки Telegram. Чат ${request.chatId}, тема ${request.topic}.")
        SystemJournal.publish(Notice.TELEGRAM_BINDING_REQUEST)
        val name = request.title?.takeIf { it.isNotBlank() } ?: "Чат ${request.chatId}"
        val topic = if (request.topic > 0) ", тема ${request.topic}" else ""
        val content = if (request.supplyOnly) "стикеры, QR-коды и листы подбора"
            else "заказы и документы поставок"
        val newChat = !request.supplyOnly && !preferencesManager.isTelegramChatBound(request.chatId)
        showAndroidNotification(
            if (newChat) "Запрос на добавление чата Telegram" else "Запрос доступа Telegram",
            if (newChat) "Чат «$name»$topic хочет подключиться к приложению. Нажмите, чтобы принять решение."
            else "$name$topic хочет получать $content. Нажмите, чтобы ответить."
        )
    }

    /**
     * Обработка входящих сообщений и кнопок от Telegram
     */
    override fun consume(update: Update) {
        if (activeTelegramToken != preferencesManager.getBotToken()) return
        if (!isCurrentWbRouting()) {
            stopSelf()
            return
        }
        update.myChatMember?.let { membership ->
            val chat = membership.chat
            val chatId = chat.id.toString()
            when (membership.newChatMember.status) {
                "left", "kicked" -> if (chat.type in setOf("group", "supergroup", "private")) {
                    reportTelegramChatUnavailable(preferencesManager, chatId, chat.title ?: chat.firstName)
                }
                "member", "administrator", "creator" -> {
                    if (!preferencesManager.isTelegramChatBlocked(chatId) &&
                        chat.type in setOf("group", "supergroup", "private")
                    ) {
                        preferencesManager.rememberTelegramChat(
                            activeTelegramToken, chatId, chat.title ?: chat.firstName, chat.isForum == true
                        )
                        if (membership.oldChatMember.status in setOf("left", "kicked")) {
                            preferencesManager.markTelegramChatAvailable(chatId)
                            preferencesManager.showTelegramChatInDirectory(chatId)
                        }
                    }
                }
            }
            return
        }
        var origin: ReplyTarget? = null
        try {
            // 1. Обработка нажатий на инлайн-кнопки (CallbackQuery)
            if (update.hasCallbackQuery()) {
                val callbackQuery = update.callbackQuery
                val callbackData = callbackQuery.data
                val chatId = callbackQuery.message.chatId.toString()
                val threadId = (callbackQuery.message as? org.telegram.telegrambots.meta.api.objects.message.Message)?.messageThreadId ?: 0

                val target = ReplyTarget(chatId, threadId)
                origin = target
                if (callbackData != "cmd_cancel") {
                    Log.d(TAG, "🔔 callbackQuery: chatId=$chatId, threadId=$threadId, data=$callbackData")
                }

                try {
                    val answer = AnswerCallbackQuery.builder()
                        .callbackQueryId(callbackQuery.id)
                        .build()
                    telegramClient.execute(answer)
                } catch (e: Exception) {
                    Log.e(TAG, "Ошибка ответа на callbackQuery: ${e.message}")
                }

                if (!isApprovedTopic(target)) return
                val supplyAction = callbackData == "cmd_supply" || callbackData == "cmd_deliver" ||
                    callbackData.startsWith("cmd_select_supply_") || callbackData.startsWith("cmd_deliver_supply_")
                if (supplyAction && !isSupplyTopic(target)) return

                // Удаляем предыдущее сообщение с кнопками меню после нажатия
                deleteMessage(chatId, callbackQuery.message.messageId)

                if (callbackData.startsWith("cmd_select_supply_")) {
                    val sId = callbackData.removePrefix("cmd_select_supply_")
                    pendingSupplies[target] = sId
                    val sNum = preferencesManager.getSupplyNumber(sId)
                    val targetThread = target.threadId
                    sendMessage(chatId, "📦 *Формирование поставки №$sNum:* " +
                            "`$sId`\nУкажите количество коробок числом больше 0 или отправьте *Отмена*.", targetThread)
                    return
                }

                if (callbackData.startsWith("cmd_deliver_supply_")) {
                    val sId = callbackData.removePrefix("cmd_deliver_supply_")
                    val targetThread = target.threadId
                    launchCommand(target, "Не удалось передать поставку в доставку. Проверьте её статус перед повтором.", Notice.DELIVERY_FAILED) {
                        deliverActiveSupply(chatId, targetThread, sId)
                    }
                    return
                }

                when (callbackData) {
                    "cmd_check" -> {
//                        sendOrdersMessageToAllChats("🔍 Выполняю проверку заказов...")
                        serviceScope.launch {
                            checkAndNotifyAboutOrders(target)
                        }
                    }

                    "cmd_supply" -> requestSupplySelection(target)

                    "cmd_deliver" -> {
                        val targetThread = target.threadId
                        launchCommand(target, "Не удалось получить список поставок Wildberries. Обратитесь к владельцу бота.", Notice.SUPPLY_LIST_FAILED) {
                            val supplyChecker = WbSupplyChecker(applicationContext)
                            val activeSupplies = supplyChecker.getActiveSupplies(failOnError = true)

                            if (activeSupplies.isEmpty()) {
                                commandFailure("Нет активной поставки для передачи в доставку.", target, Notice.SUPPLY_NOT_FOUND)
                            } else if (activeSupplies.size == 1) {
                                deliverActiveSupply(chatId, targetThread, activeSupplies.first())
                            } else {
                                sendMessage(
                                    chatId,
                                    "🚚 *Найдено активных поставок: ${activeSupplies.size}*. Выберите, какую поставку передать в доставку:",
                                    targetThread,
                                    createSupplySelectionKeyboard(activeSupplies, "cmd_deliver_supply_")
                                )
                            }
                        }
                    }

                    "cmd_status" -> {
                        val targetThread = threadId ?: 0
                        val oTopic = preferencesManager.getOrdersThreadId(chatId)
                        val sTopic = preferencesManager.getSupplyThreadId(chatId)
                        sendMessage(chatId, buildString {
                            appendLine("✅ *Статус работы бота:*")
                            appendLine("• Состояние: Работает 🟢")
                            appendLine("• Время: ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss dd.MM.yyyy"))}")
                            appendLine("• Интервал проверки: ${preferencesManager.getCheckIntervalMinutes()} минут")
                            if (oTopic > 0) appendLine("• ID темы для Заказов: `$oTopic`")
                            if (sTopic > 0) appendLine("• ID темы для Поставок: `$sTopic`")
                        }, targetThread)
                    }

                    "cmd_help" -> {
                        val targetThread = threadId ?: 0
                        sendMessage(chatId, buildString {
                            appendLine("🤖 *Справка и меню управления:*")
                            appendLine("• `СТАРТ` — запросить подключение заказов и документов")
                            appendLine("• `ПОСТАВКА` — запросить перенос документов в эту тему")
//                            appendLine("• `Жиган проверь` — запустить мгновенную проверку заказов")
//                            appendLine("• `Жиган поставка` — сформировать поставку, получить лист подбора, стикеры в PDF и QR-коды")
//                            appendLine("• `Жиган в доставку` — передать активную поставку в статус 'В доставке'")
                            appendLine("• `/status` — проверить статус работы бота")
                            appendLine("• `/help` — показать эту справку и меню")
                            appendLine(getString(R.string.chat_menu_hint))
                        }, targetThread, createBotMenuKeyboard(chatId, targetThread))
                    }

                    "cmd_cancel" -> {
                        pendingSupplies.remove(target)
                    }
                }
                return
            }

            // 2. Обработка текстовых сообщений
            if (update.hasMessage() && update.message.hasText()) {

                val chatId = update.message.chatId.toString()
                if (preferencesManager.isTelegramChatBlocked(chatId)) return
                val chat = update.message.chat
                val chatTitle = chat.title ?: listOfNotNull(chat.firstName, chat.lastName)
                    .joinToString(" ").ifBlank { chat.userName.orEmpty() }
                preferencesManager.rememberTelegramChat(
                    activeTelegramToken, chatId, chatTitle, chat.isForum == true
                )
                val rawText = update.message.text.trim()
                val text = rawText.substringBefore("@").trim()
                val threadId = update.message.messageThreadId // <-- Получаем ID подгруппы
                val target = ReplyTarget(chatId, threadId ?: 0)
                origin = target

                val supplyRequest = rawText == "ПОСТАВКА"
                val startRequest = text.equals("СТАРТ", ignoreCase = true) ||
                    text.equals("СТАРТ ЗАКАЗЫ", ignoreCase = true) || text.equals("/start", ignoreCase = true)
                if (startRequest || supplyRequest) {
                    preferencesManager.markTelegramChatAvailable(chatId)
                    if (startRequest) {
                        preferencesManager.showTelegramChatInDirectory(chatId)
                        if (preferencesManager.isOrderTopic(false, chatId, target.threadId) &&
                            preferencesManager.hasSupplyChat(false, chatId)
                        ) {
                            reply(target, "Чат уже подключён. ${getString(R.string.chat_menu_hint)}")
                            return
                        }
                    }
                    if (supplyRequest && !preferencesManager.hasOrderChat(false, chatId) &&
                        !preferencesManager.hasSupplyChat(false, chatId)
                    ) {
                        reply(target, "Сначала отправьте СТАРТ и дождитесь подтверждения владельца.")
                        return
                    }
                    val request = PreferencesManager.ChatBindingRequest(
                        chatId, target.threadId, supplyRequest,
                        target.threadId > 0 || update.message.chat.isForum == true,
                        chatTitle,
                        update.message.from?.id?.toString()
                    )
                    enqueueTelegramBinding(request)
                    if (preferencesManager.isTelegramChatBlocked(chatId)) return
                    reply(
                        target,
                        "Заявка отправлена. Следует подтвердить её в приложении на мобильном устройстве."
                    )
                    return
                }

                if (!isApprovedTopic(target)) return

                // --- Чат уже активирован – обрабатываем команды ---
                val pendingSupplyId = pendingSupplies[target]
                if (pendingSupplyId != null && isSupplyTopic(target)) {
                    val trimmed = text.trim()
                    val targetThread = target.threadId
                    if (trimmed.equals("Отмена", ignoreCase = true) || trimmed.equals(
                            "/cancel",
                            ignoreCase = true
                        )
                    ) {
                        pendingSupplies.remove(target)
                        return
                    }

                    val count = trimmed.toIntOrNull()
                    if (count != null && count > 0) {
                        pendingSupplies.remove(target)
                        preferencesManager.setNumberCargoSpaces(count)
                        val sId = pendingSupplyId
                        serviceScope.launch {
                            sendToDeliveryAndGetQRCodes(sId, target, count)
                        }
                        return
                    } else {
                        SystemJournal.publish(Notice.BOX_COUNT_REQUIRED)
                        sendMessage(
                            chatId,
                            "⚠️ *Пожалуйста, укажите количество коробок числом больше 0* или отправьте *Отмена*.",
                            targetThread
                        )
                        return
                    }
                }

                // Обработка команд
                when {
                    text.contains("проверить заказы", ignoreCase = true)
                            || text.contains("проверь", ignoreCase = true)
//                            || text.contains("Жиган проверь", ignoreCase = true)
                            || text.equals("/check", ignoreCase = true) -> {
//                        sendOrdersMessageToAllChats("🔍 Выполняю проверку...")
                        serviceScope.launch {
                            checkAndNotifyAboutOrders(target)
                        }
                    }

                    text.contains("Сформировать поставку", ignoreCase = true)
//                            || text.contains("Жиган поставка", ignoreCase = true)
//                            || text.contains("Жиган qr", ignoreCase = true)
//                            || text.contains("Жиган стикеры", ignoreCase = true)
                            || text.equals("/qr", ignoreCase = true)
                            || text.equals("/supply", ignoreCase = true) -> {

                        requestSupplySelection(target)
                    }

                    text.equals("Передать в доставку", ignoreCase = true)
                            || text.equals("доставка", ignoreCase = true)
//                            || text.contains("Жиган закрыть поставку", ignoreCase = true)
//                            || text.contains("Жиган доставку", ignoreCase = true)
                            || text.equals("/deliver", ignoreCase = true) -> {

                        val targetThread = target.threadId
                        launchCommand(target, "Не удалось передать поставку в доставку. Проверьте её статус перед повтором.", Notice.DELIVERY_FAILED) {
                            deliverActiveSupply(chatId, targetThread)
                        }
                    }

                    text.contains("Статус", ignoreCase = true)
                            || text.equals("/status", ignoreCase = true) -> {
                        val targetThread = threadId ?: 0
                        val oTopic = preferencesManager.getOrdersThreadId(chatId)
                        val sTopic = preferencesManager.getSupplyThreadId(chatId)
                        sendMessage(chatId, buildString {
                            appendLine("✅ *Статус работы бота:*")
                            appendLine("• Состояние: Работает 🟢")
                            appendLine(
                                "• Время: ${
                                    LocalDateTime.now()
                                        .format(DateTimeFormatter.ofPattern("HH:mm:ss dd.MM.yyyy"))
                                }"
                            )
                            appendLine("• Интервал проверки: ${preferencesManager.getCheckIntervalMinutes()} минут")
                            if (oTopic > 0) appendLine("• ID темы для Заказов: `$oTopic`")
                            if (sTopic > 0) appendLine("• ID темы для Поставок: `$sTopic`")
                        }, targetThread)
                    }

                    text.contains("Меню", ignoreCase = true)
                            || text.contains("Справка", ignoreCase = true)
                            || text.equals("Меню", ignoreCase = true)
                            || text.equals("/help", ignoreCase = true)
                            || text.equals("/menu", ignoreCase = true) -> {
                        val targetThread = threadId ?: 0
                        // Удаляем исходящее текстовое сообщение пользователя, вызвавшее меню
                        deleteMessage(chatId, update.message.messageId)
                        sendMessage(chatId, "Меню", targetThread, createBotMenuKeyboard(chatId, targetThread))
                    }

                    else -> {
                        // Не отвечаем на обычные сообщения
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ consume: ОШИБКА!", e)
            commandFailure("Не удалось обработать команду. Откройте меню и повторите действие.", origin, Notice.COMMAND_FAILED)
        }
    }

    /**
     * Вспомогательный метод для удаления сообщения в Telegram
     */
    private fun deleteMessage(chatId: String, messageId: Int) {
        if (chatId.isBlank() || messageId <= 0) return
        if (!::telegramClient.isInitialized) return
        try {
            val deleteMsg = DeleteMessage.builder()
                .chatId(chatId)
                .messageId(messageId)
                .build()
            telegramClient.execute(deleteMsg)
        } catch (e: Exception) {
            Log.w(TAG, "Не удалось удалить сообщение $messageId в $chatId: ${e.message}")
        }
    }

    /**
     * Регистрирует стандартные команды бота в Меню Telegram (кнопка [/])
     */
    private fun registerBotCommands() {
        try {
            val commands = listOf(
                BotCommand("check", "Проверить новые заказы"),
                BotCommand("supply", "Сформировать поставку (стикеры, QR-коды)"),
                BotCommand("deliver", "Передать поставку в доставку"),
                BotCommand("status", "Статус работы бота"),
                BotCommand("help", "Справка и меню")
            )

            val setPrivateCommands = SetMyCommands.builder()
                .commands(commands)
                .scope(org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeAllPrivateChats())
                .build()
            telegramClient.execute(setPrivateCommands)

            val setGroupCommands = SetMyCommands.builder()
                .commands(commands)
                .scope(org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeAllGroupChats())
                .build()
            telegramClient.execute(setGroupCommands)

            Log.d(TAG, "✅ Команды бота зарегистрированы в меню Telegram")
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка регистрации команд бота: ${e.message}")
        }
    }

    /**
     * Создаёт адаптивное меню с инлайн-кнопками в Telegram в зависимости от подчата/чата
     */
    private fun createBotMenuKeyboard(chatId: String, threadId: Int): InlineKeyboardMarkup {
        val keyboardRows = mutableListOf<InlineKeyboardRow>()
        if (preferencesManager.isOrderTopic(false, chatId, threadId)) {
            keyboardRows.add(InlineKeyboardRow(
                InlineKeyboardButton.builder().text("🔍 Проверить заказы").callbackData("cmd_check").build()
            ))
        }
        if (preferencesManager.isSupplyTopic(false, chatId, threadId)) {
            keyboardRows.add(InlineKeyboardRow(
                InlineKeyboardButton.builder().text("📦 Сформировать поставку").callbackData("cmd_supply").build(),
                InlineKeyboardButton.builder().text("🚚 Передать в доставку").callbackData("cmd_deliver").build()
            ))
        }
        keyboardRows.add(InlineKeyboardRow(
            InlineKeyboardButton.builder().text("📊 Статус").callbackData("cmd_status").build(),
            InlineKeyboardButton.builder().text("❓ Справка").callbackData("cmd_help").build()
        ))

        // Кнопка Отмена для случайного нажатия
        keyboardRows.add(
            InlineKeyboardRow(
                InlineKeyboardButton.builder().text("❌ Отмена").callbackData("cmd_cancel").build()
            )
        )

        return InlineKeyboardMarkup.builder()
            .keyboard(keyboardRows)
            .build()
    }

    private fun createSupplySelectionKeyboard(supplies: List<String>, actionPrefix: String): InlineKeyboardMarkup {
        val rows = mutableListOf<InlineKeyboardRow>()
        for (sId in supplies) {
            val sNum = preferencesManager.getSupplyNumber(sId)
            val btnText = if (actionPrefix == "cmd_select_supply_") "📦 Поставка №$sNum ($sId)" else "🚚 Поставка №$sNum ($sId)"
            rows.add(
                InlineKeyboardRow(
                    InlineKeyboardButton.builder().text(btnText).callbackData("${actionPrefix}$sId").build()
                )
            )
        }
        rows.add(
            InlineKeyboardRow(
                InlineKeyboardButton.builder().text("❌ Отмена").callbackData("cmd_cancel").build()
            )
        )
        return InlineKeyboardMarkup.builder().keyboard(rows).build()
    }

    /**
     * Переводит активную поставку в статус 'В доставке' в WB API
     */
    private fun requestSupplySelection(target: ReplyTarget) {
        if (!isSupplyTopic(target)) return
        val chatId = target.chatId
        val targetThread = target.threadId
        launchCommand(target, "Не удалось получить список поставок Wildberries.", Notice.SUPPLY_LIST_FAILED) {
            val supplyChecker = WbSupplyChecker(applicationContext)
            val activeSupplies = supplyChecker.getActiveSupplies(failOnError = true)

            if (activeSupplies.isEmpty()) {
                commandFailure("Нет активной поставки для формирования.", target, Notice.SUPPLY_NOT_FOUND)
            } else if (activeSupplies.size == 1) {
                val sId = activeSupplies.first()
                pendingSupplies[target] = sId
                val sNum = preferencesManager.getSupplyNumber(sId)
                sendMessage(chatId, "📦 *Формирование поставки №$sNum:* `$sId`\nУкажите количество коробок числом больше 0 или отправьте *Отмена*.", targetThread)
            } else {
                sendMessage(
                    chatId,
                    "📦 *Найдено активных поставок: ${activeSupplies.size}*. Выберите поставку для формирования:",
                    targetThread,
                    createSupplySelectionKeyboard(activeSupplies, "cmd_select_supply_")
                )
            }
        }
    }

    private suspend fun deliverActiveSupply(
        chatId: String,
        threadId: Int,
        supplyIdParam: String? = null
    ): Unit = orderCheckMutex.withLock {
        val target = ReplyTarget(chatId, threadId)
        if (!isSupplyTopic(target)) return@withLock
        val supplyChecker = WbSupplyChecker(applicationContext)
        val activeSupplies = supplyChecker.getActiveSupplies(failOnError = true)

        if (activeSupplies.isEmpty()) {
            commandFailure("Нет активной поставки для передачи в доставку.", target, Notice.SUPPLY_NOT_FOUND)
            return@withLock
        }

        if (supplyIdParam != null && supplyIdParam !in activeSupplies) {
            commandFailure("Выбранная поставка уже не активна. Откройте меню и выберите другую.", target, Notice.SUPPLY_NO_LONGER_ACTIVE)
            return@withLock
        }
        if (supplyIdParam == null && activeSupplies.size > 1) {
            sendMessage(chatId, "Выберите поставку для передачи в доставку.", threadId,
                createSupplySelectionKeyboard(activeSupplies, "cmd_deliver_supply_"))
            return@withLock
        }
        val activeSupply = supplyIdParam ?: activeSupplies.first()
        val supplyNum = preferencesManager.getSupplyNumber(activeSupply)

//        sendMessage(chatId, "🚚 Передаю поставку `$activeSupply` в статус 'В доставке' (коробок: $cargoSpaces)...", threadId)
        val delivery = WBDeliveryAndQRCodes(applicationContext)
        if (!isCurrentWbRouting() || !isSupplyTopic(target)) return@withLock
        val result = delivery.sendToDeliveryWithDetails(activeSupply)

        if (result.success) {
            val message = "✅ Поставка №${supplyNum} (`$activeSupply`) успешно переведена в статус 'В доставке'!"
            reply(target, message)
            SystemJournal.publish(Notice.SUPPLY_DELIVERED)
        } else {
            commandFailure(
                result.userMessage ?: "Не удалось передать поставку №$supplyNum в доставку. Проверьте её статус перед повтором.",
                target,
                result.journalNotice ?: Notice.DELIVERY_FAILED
            )
        }
    }

    /**
     * Отправляет сообщение о заказах во все привязанные чаты и темы Заказов
     */
    private fun sendOrdersMessageToAllChats(text: String): Boolean {
        var allSent = true
        for (chatId in preferencesManager.getOrdersChatIds()) {
            val threadId = preferencesManager.getOrdersThreadId(chatId)
            if (!sendMessage(chatId, text, threadId)) allSent = false
        }
        return allSent
    }

    /**
     * Отправляет сообщение в конкретный чат и подчат (threadId)
     */
    private fun sendMessage(
        chatId: String,
        text: String,
        overrideThreadId: Int? = null,
        replyMarkup: ReplyKeyboard? = null,
        markdown: Boolean = true
    ): Boolean {
        if (chatId.isBlank() || !isCurrentWbRouting()) return false
        val botId = preferencesManager.getBotId()
        if (botId.isNotEmpty() && chatId == botId) return false
        if (!::telegramClient.isInitialized) {
            Log.w(TAG, "⚠️ sendMessage: telegramClient ещё не инициализирован")
            return false
        }

        try {
            val messageThreadId = overrideThreadId ?: preferencesManager.getMessageThreadId(chatId)
            val message = SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .apply {
                    if (markdown) parseMode("Markdown")
                    if (messageThreadId > 0) {
                        this.messageThreadId(messageThreadId) // <-- Устанавливаем ID подгруппы
                    }
                    if (replyMarkup != null) {
                        this.replyMarkup(replyMarkup)
                    }
                }
                .build()

            try {
                telegramClient.execute(message)
                SystemJournal.recordOutgoing("Telegram", chatId, messageThreadId, text)
                return true
            } catch (e: TelegramApiException) {
                if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.SocketTimeoutException }) {
                    Log.e(TAG, "Telegram не подтвердил отправку в чат $chatId, тема $messageThreadId.", e)
                    reportError("Telegram не ответил вовремя. Проверьте чат $chatId, сообщение могло быть доставлено.", Notice.CHAT_TIMEOUT)
                } else if (e.message?.contains(
                        "message thread not found",
                        ignoreCase = true
                    ) == true
                ) {
                    reportError("Тема $messageThreadId в чате $chatId недоступна. Проверьте привязку темы.", Notice.CHAT_TOPIC_UNAVAILABLE)
                } else if (e.message?.contains("bot can't send messages") == true ||
                    e.message?.contains("Forbidden") == true
                ) {
                    Log.w(TAG, "⚠️ Бот не может отправлять в $chatId")
                    reportError("Telegram запретил отправку сообщений в чат $chatId. Проверьте доступ бота.", Notice.CHAT_ACCESS_DENIED)
                } else {
                    Log.e(TAG, "❌ ошибка в $chatId", e)
                    reportError("Не удалось отправить сообщение в чат $chatId.", Notice.CHAT_SEND_FAILED)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ ошибка при создании сообщения", e)
            reportError("Не удалось подготовить сообщение для чата $chatId.", Notice.CHAT_SEND_FAILED)
        }
        return false
    }

    private fun showAndroidNotification(title: String, content: String) {
        try {
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    "bot_notifications",
                    "Уведомления бота",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Уведомления о статусе бота"
                }
                notificationManager.createNotificationChannel(channel)
            }

            val intent = Intent(this, MainActivity::class.java)
            val pendingIntent = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(this, "bot_notifications")
                .setContentTitle(title)
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            notificationManager.notify(System.currentTimeMillis().toInt(), notification)
        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка при показе уведомления", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Telegram Bot Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Сервис отслеживания заказов Wildberries"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WB Telegram Bot")
            .setContentText(if (running.value) "Бот активен и отслеживает заказы" else "Подключение к Telegram…")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopObservingToken?.invoke()
        stopObservingWbRouting?.invoke()
        super.onDestroy()
        running.value = false
        serviceScope.cancel()
        WorkManager.getInstance(this).cancelUniqueWork(PERIODIC_WORK_NAME)
        if (::botApplication.isInitialized) {
            botApplication.close()
        }
    }

    /**
     * Обработка запроса на получение стикеров и QR-кодов поставки
     */
    private suspend fun sendToDeliveryAndGetQRCodes(supplyIdParam: String? = null, target: ReplyTarget? = null, cargoCount: Int? = null): Unit = orderCheckMutex.withLock {
        if (target != null && !isSupplyTopic(target)) return@withLock
        Log.d(TAG, "========== sendToDeliveryAndGetQRCodes: supplyId=$supplyIdParam ==========")
        var incomplete = false
        val broadcast = ChatBroadcast(preferencesManager)
        fun notifyFailure(message: String, notice: Notice) {
            incomplete = true
            commandFailure(message, target, notice)
        }

        try {
            if (broadcast.telegramSupplies.isEmpty() && broadcast.maxSupplies.isEmpty()) {
                notifyFailure("Чаты для документов поставки не настроены.", Notice.DOCUMENT_CHAT_MISSING)
                return@withLock
            }
            val supplyChecker = WbSupplyChecker(applicationContext)
            val targetSupplyId = if (supplyIdParam == null) {
                supplyChecker.getLastActiveSupply(failOnError = target != null)
            } else {
                supplyIdParam.takeIf { it in supplyChecker.getActiveSupplies(failOnError = true) }
            }

            if (targetSupplyId == null) {
                notifyFailure("Активной поставки для обработки не найдено!", Notice.SUPPLY_NOT_FOUND)
                return@withLock
            }

            val supplyNum = preferencesManager.getSupplyNumber(targetSupplyId)
            val delivery = WBDeliveryAndQRCodes(applicationContext)

            preferencesManager.setPreparedSupply(targetSupplyId, null)
            var uploadFailed = false
            suspend fun sendSupplyFile(file: File, caption: String) {
                val telegramSent = broadcast.telegramSupplies.isEmpty() || sendSupplyDocumentToAllChats(file, caption)
                val maxSent = broadcast.sendMaxSupplyDocument(file, caption)
                if (!telegramSent || !maxSent) uploadFailed = true
            }

            val requestedBoxes = cargoCount ?: preferencesManager.getNumberCargoSpaces()
            val existingBoxes = delivery.getTrbxIdsForSupply(targetSupplyId)?.toSet()
            if (existingBoxes == null) {
                notifyFailure("Не удалось проверить коробки поставки в Wildberries.", Notice.BOX_CHECK_FAILED)
                return@withLock
            }
            if (requestedBoxes < 1 || existingBoxes.size > requestedBoxes) {
                notifyFailure(
                    "В Wildberries зарегистрировано коробок: ${existingBoxes.size}. Проверьте указанное количество.",
                    Notice.BOXES_NOT_ADDED
                )
                return@withLock
            }
            if (existingBoxes.size < requestedBoxes) {
                val added = delivery.addCargoLocations(targetSupplyId, requestedBoxes - existingBoxes.size)
                if (!added.success) {
                    val message = SystemJournal.redact(added.errorMessage.orEmpty().ifBlank {
                        "Не удалось добавить грузоместа."
                    })
                    SystemJournal.publish(message, warning = true)
                    target?.let { sendMessage(it.chatId, "⚠️ $message", it.threadId, markdown = false) }
                    return@withLock
                }
            }

            val contents = delivery.getSupplyContents(targetSupplyId)
            if (contents == null || contents.orders.isEmpty() || contents.boxes.size != requestedBoxes) {
                notifyFailure("Не удалось подтвердить заказы и количество коробок. Попробуйте сформировать поставку снова.",
                    Notice.SUPPLY_DOCUMENTS_REQUIRED)
                return@withLock
            }

            // 2. Получаем и отправляем QR-код самой поставки (на коробку/паллету) в формате PDF отдельным файлом
            val qrResult = delivery.getQRCodesSuppliesWithDetails(targetSupplyId)
            val qrCodeFiles = qrResult.files
            if (qrCodeFiles.size == contents.boxes.size &&
                qrCodeFiles.distinct().size == contents.boxes.size && qrCodeFiles.all { it.length() > 0 }
            ) {
                val qrPdf = delivery.createMergedQrCodesPdf(qrCodeFiles, targetSupplyId)
                if (qrPdf != null && qrPdf.exists()) {
                    sendSupplyFile(
                        qrPdf,
                        "📷 QR-стикеры коробок поставки №${supplyNum} (`$targetSupplyId`)"
                    )
                    try { qrPdf.delete() } catch (_: Exception) {}
                } else {
                    qrCodeFiles.forEachIndexed { index, qrCodeFile ->
                        sendSupplyFile(
                            qrCodeFile,
                            "📷 QR-стикер коробки ${index + 1} поставки №${supplyNum} (`$targetSupplyId`)"
                        )
                    }
                }

            } else {
                notifyFailure("Wildberries не вернул QR-коды для всех коробок поставки №$supplyNum.", Notice.QR_FAILED)
            }
            qrCodeFiles.forEach { it.delete() }

            // 3. Получаем и отправляем стикеры для заказов в поставке (в формате PDF отдельным файлом)
            val stickers = delivery.getStickersForOrders(targetSupplyId)
            val allStickers = stickers.size == contents.orders.size &&
                stickers.map { it.orderId }.toSet() == contents.orders && stickers.all { it.file.length() > 0 }
            if (allStickers) {
                val mergedPdf = delivery.createMergedStickersPdf(stickers, targetSupplyId)
                if (mergedPdf != null && mergedPdf.exists()) {
                    sendSupplyFile(
                        mergedPdf,
                        "🏷 Стикеры заказов поставки №${supplyNum} - ${stickers.size} шт."
                    )
                    try { mergedPdf.delete() } catch (_: Exception) {}
                } else {
                    stickers.forEach { sticker ->
                        sendSupplyFile(
                            sticker.file,
                            "Стикер заказа №${sticker.orderId} (${sticker.partA} ${sticker.partB})"
                        )
                    }
                }
            } else {
                notifyFailure("Wildberries не вернул стикеры для всех заказов поставки №$supplyNum.", Notice.STICKERS_FAILED)
            }
            stickers.forEach { it.file.delete() }

            // 4. Генерируем и отправляем Лист подбора (CSV)
            val excelFile = delivery.generateSelectionSheet(targetSupplyId, stickers)
            if (excelFile != null && excelFile.exists()) {
                sendSupplyFile(
                    excelFile,
                    "📋 Лист подбора поставки №${supplyNum} (`$targetSupplyId`)"
                )
                try {
                    excelFile.delete()
                } catch (_: Exception) {
                }
            } else {
                notifyFailure("Не удалось сформировать лист подбора для поставки №$supplyNum.", Notice.PICK_LIST_FAILED)
            }

            if (uploadFailed) {
                notifyFailure("Часть документов не удалось отправить. Проверьте чаты поставок и журнал приложения.", Notice.DOCUMENTS_NOT_SENT)
            }
            if (!incomplete && isCurrentWbRouting()) {
                val currentContents = delivery.getSupplyContents(targetSupplyId)
                val currentChats = preferencesManager.getSupplyChatIds().associateWith(preferencesManager::getSupplyThreadId)
                if (contents != currentContents || currentChats != broadcast.telegramSupplies) {
                    notifyFailure("Состав поставки или чаты изменились. Сформируйте поставку повторно.", Notice.SUPPLY_DOCUMENTS_REQUIRED)
                } else if (isCurrentWbRouting()) {
                    preferencesManager.setPreparedSupply(targetSupplyId, contents.fingerprint())
                    SystemJournal.publish(Notice.DOCUMENTS_SENT)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "❌ sendToDeliveryAndGetQRCodes: ОШИБКА!", e)
            notifyFailure("Ошибка при обработке поставки", Notice.SUPPLY_FAILED)
        }
    }

    /**
     * Отправление документа/файла во все привязанные чаты и темы Поставки
     */
    private fun sendSupplyDocumentToAllChats(document: File, caption: String = ""): Boolean {
        if (!document.exists() || !isCurrentWbRouting()) return false
        if (!::telegramClient.isInitialized) {
            Log.w(TAG, "⚠️ sendSupplyDocumentToAllChats: telegramClient ещё не инициализирован")
            return false
        }
        val chatIds = preferencesManager.getSupplyChatIds()
        if (chatIds.isEmpty()) return false

        var success = true
        for (chatId in chatIds) {
            val threadId = preferencesManager.getSupplyThreadId(chatId)
            if (!sendDocument(chatId, document, caption, threadId)) success = false
        }
        return success
    }

    private fun sendDocument(
        chatId: String,
        document: File,
        caption: String = "",
        overrideThreadId: Int? = null
    ): Boolean {
        if (!document.exists() || !isCurrentWbRouting()) return false
        if (!::telegramClient.isInitialized) return false
        val botId = preferencesManager.getBotId()
        if (botId.isNotEmpty() && chatId == botId) return false

        val messageThreadId = overrideThreadId ?: preferencesManager.getSupplyThreadId(chatId)
        try {
            val sendDocument = SendDocument.builder()
                .chatId(chatId)
                .document(InputFile(document))
                .caption(caption)
                .apply {
                    if (messageThreadId > 0) {
                        this.messageThreadId(messageThreadId)
                    }
                }
                .build()

            telegramClient.execute(sendDocument)
            SystemJournal.recordOutgoing("Telegram", chatId, messageThreadId, caption, document.name)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка отправки документа в чат $chatId, тема $messageThreadId.", e)
            preferencesManager.reportBotError("Не удалось отправить документ в чат $chatId. Проверьте привязку темы $messageThreadId.")

        }
        return false
    }

    private suspend fun sendBotStatusToBoundChats(message: String) {
        val broadcast = ChatBroadcast(preferencesManager)
        val destinations = (broadcast.telegramOrders.toList() + broadcast.telegramSupplies.toList()).toSet()
        var telegramSent = true
        for ((chatId, threadId) in destinations) {
            if (!sendMessage(chatId, message, threadId)) telegramSent = false
        }
        val maxSent = broadcast.sendMaxBotStatus(message)
        if (!telegramSent || !maxSent) {
            reportError("Статус «$message» дошёл не до всех привязанных чатов и тем.", Notice.STATUS_NOT_SENT)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = intent?.getStringExtra("command")
        if (command != "enableFromApp" && !startupRequested) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        when (command) {
            "enableFromApp" -> {
                if (startupRequested) return START_NOT_STICKY
                startupRequested = true
                try {
                    createNotificationChannel()
                    startForeground(NOTIFICATION_ID, createNotification())
                    startBot()
                } catch (e: Exception) {
                    Log.e(TAG, "Не удалось запустить сервис Telegram.", e)
                    reportError("Не удалось запустить Telegram-бота.", Notice.START_FAILED)
                    stopSelf()
                    return START_NOT_STICKY
                }
            }

            "disableFromApp" -> {
                preferencesManager.setBotEnabled(false)
                serviceScope.launch {
                    try {
                        sendBotStatusToBoundChats("Бот остановлен")
                    } finally {
                        if (!preferencesManager.isBotEnabled()) {
                            stopSelf()
                            Log.i(TAG, "Бот остановлен")
                            SystemJournal.publish(Notice.BOT_STOPPED)
                        }
                    }
                }
            }

            "checkNow" -> {
                serviceScope.launch {
                    checkAndNotifyAboutOrders(fromApp = true)
                }
            }

            "sendToDeliveryAndGetQRCodes" -> {
                serviceScope.launch {
                    sendToDeliveryAndGetQRCodes()
                }
            }

            "autoCheck" -> {
                serviceScope.launch {
                    if (preferencesManager.isBotEnabled()) checkAndNotifyAboutOrders()
                }
            }


        }
        return START_NOT_STICKY
    }
}
