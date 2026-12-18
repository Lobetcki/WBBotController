package com.activetour.wbbotcontroller

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.activetour.wbbotcontroller.utils.AppLog as Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.activetour.wbbotcontroller.ui.PendingTelegramRequestsButton
import com.activetour.wbbotcontroller.ui.TelegramBindingDialog
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.activetour.wbbotcontroller.utils.SystemJournal
import com.activetour.wbbotcontroller.utils.UserJournalMessage as Notice
import androidx.compose.runtime.saveable.rememberSaveable
import com.activetour.wbbotcontroller.ui.AppHelpDialog
import com.activetour.wbbotcontroller.ui.SystemMessagesDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.service.TelegramBotService
import com.activetour.wbbotcontroller.ui.theme.WBBotControllerTheme
import com.activetour.wbbotcontroller.utils.PreferencesManager

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var preferencesManager: PreferencesManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        Log.d(TAG, "Результат запроса разрешений: $permissions")
        if (allGranted) {
            android.widget.Toast.makeText(
                this, "Все разрешения получены", android.widget.Toast.LENGTH_SHORT
            ).show()
        } else {
            android.widget.Toast.makeText(
                this, "Некоторые разрешения не получены", android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate START")

        try {
            enableEdgeToEdge()
            Log.d(TAG, "enableEdgeToEdge OK")

            preferencesManager = PreferencesManager(this)
            Log.d(TAG, "PreferencesManager инициализирован")

            checkPermissions()
            Log.d(TAG, "checkPermissions OK")

            @Suppress("DEPRECATION")
            val appVersion = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

            setContent {
                WBBotControllerTheme {
                    val isBotRunning by TelegramBotService.runningState.collectAsState()
                    var showSystemMessages by rememberSaveable { mutableStateOf(false) }
                    if (showSystemMessages) {
                        SystemMessagesDialog(onClose = { showSystemMessages = false })
                    } else {
                        TelegramBindingDialog(this@MainActivity.lifecycle)
                    }
                    val snackbarHost = remember { SnackbarHostState() }
                    LaunchedEffect(snackbarHost, showSystemMessages) {
                        if (!showSystemMessages) {
                            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                SystemJournal.showMessages { message ->
                                    snackbarHost.showSnackbar(
                                        message,
                                        actionLabel = "ОК",
                                        withDismissAction = true
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Box {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .navigationBarsPadding(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                BotControlScreen(
                                    isBotRunning = isBotRunning,
                                    onStartBot = { startBot() },
                                    onStopBot = { stopBot() },
                                    onCheckNow = { checkNow() },
                                    onGetQRCodesAndStickers = { count ->
                                        sendToDeliveryAndGetQRCodes(
                                            count
                                        )
                                    },
                                    onOpenWbSettings = {
                                        startActivity(
                                            Intent(
                                                this@MainActivity,
                                                WbSettingsActivity::class.java
                                            )
                                        )
                                    },
                                    onOpenTelegramSettings = {
                                        startActivity(
                                            Intent(
                                                this@MainActivity,
                                                TelegramSettingsActivity::class.java
                                            )
                                        )
                                    },
                                    getCargoSpacesCount = { preferencesManager.getNumberCargoSpaces() },
                                    modifier = Modifier.weight(1f),
                                    onOpenSystemMessages = { showSystemMessages = true },
                                    pendingRequests = {
                                        PendingTelegramRequestsButton(
                                            preferencesManager
                                        )
                                    }
                                )
                                Text(
                                    text = stringResource(R.string.app_version_label, appVersion),
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 8.dp
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SnackbarHost(
                                hostState = snackbarHost,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                            )
                        }
                    }
                }
                Log.d(TAG, "setContent OK")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка в onCreate", e)
            android.widget.Toast.makeText(
                this,
                "Ошибка: ${e.message}",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        Log.d(TAG, "onCreate END")
    }

    private fun checkPermissions() {
        Log.d(TAG, "checkPermissions: начало")
        val permissions = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            Log.d(TAG, "Добавлено разрешение POST_NOTIFICATIONS")
        }
        permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        Log.d(TAG, "Добавлены разрешения для хранилища")

        if (permissions.isNotEmpty()) {
            Log.d(TAG, "Запуск запроса разрешений: $permissions")
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun startBot() {
        Log.d(TAG, "startBot: НАЧАЛО")

        try {
            val token = preferencesManager.getBotToken()

            if (token.isEmpty()) {
                Log.w(TAG, "startBot: токен пуст!")
                SystemJournal.publish(Notice.TELEGRAM_TOKEN_MISSING)
                android.widget.Toast.makeText(
                    this,
                    "Сначала настройте токен бота",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return
            }

            preferencesManager.setBotEnabled(true)
            val serviceIntent = Intent(this, TelegramBotService::class.java)
                .putExtra("command", "enableFromApp")
            Log.d(TAG, "startBot: Intent создан")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Log.d(TAG, "startBot: startForegroundService (Android 8+)")
                startForegroundService(serviceIntent)
            } else {
                Log.d(TAG, "startBot: startService (Android <8)")
                startService(serviceIntent)
            }

            Log.d(TAG, "Запрос запуска Telegram-бота передан сервису.")
        } catch (e: Exception) {
            Log.e(TAG, "startBot: ОШИБКА!", e)
            preferencesManager.setBotEnabled(false)
            preferencesManager.reportBotError("Не удалось запустить Telegram-бота.")
            SystemJournal.publish(Notice.START_FAILED)
        }
    }

    private fun stopBot() {
        Log.d(TAG, "stopBot: НАЧАЛО")

        try {
            val serviceIntent = Intent(this, TelegramBotService::class.java)
                .putExtra("command", "disableFromApp")
            startService(serviceIntent)
        } catch (e: Exception) {
            Log.e(TAG, "stopBot: ОШИБКА!", e)
            SystemJournal.publish(Notice.STOP_FAILED)
        }
    }

    private fun checkNow() {
        if (!TelegramBotService.isRunning) {
            Log.w(TAG, "Сначала нажмите «Включить бот».")
            SystemJournal.publish(Notice.BOT_REQUIRED)
            return
        }

        if (preferencesManager.getAllChatIds().isEmpty()) {
            Log.w(
                TAG,
                "Проверка заказов недоступна. Отправьте СТАРТ в чате Telegram, чтобы привязать чат."
            )
            SystemJournal.publish(Notice.CHAT_REQUIRED)
            return
        }

        val intent = Intent(this, TelegramBotService::class.java)
        intent.putExtra("command", "checkNow")
        startService(intent)
        Toast.makeText(this, "Проверка запущена", Toast.LENGTH_SHORT).show()
    }

    private fun sendToDeliveryAndGetQRCodes(cargoSpaces: Int) {
        if (!TelegramBotService.isRunning) {
            Log.w(TAG, "Сначала нажмите «Включить бот».")
            SystemJournal.publish(Notice.BOT_REQUIRED)
            return
        }
        if (cargoSpaces <= 0) {
            Log.w(TAG, "Запрос QR-кодов отклонён. Укажите количество коробок больше нуля.")
            SystemJournal.publish(Notice.BOX_COUNT_REQUIRED)
            Toast.makeText(this, "⚠️ Количество коробок должно быть больше 0!", Toast.LENGTH_LONG)
                .show()
            return
        }
        preferencesManager.setNumberCargoSpaces(cargoSpaces)
        if (preferencesManager.getAllChatIds().isEmpty()) {
            Log.w(TAG, "Запрос QR-кодов недоступен. Чат Telegram ещё не привязан.")
            SystemJournal.publish(Notice.DOCUMENT_CHAT_MISSING)
            Toast.makeText(this, "Бот не активирован в чате Telegram", Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(this, TelegramBotService::class.java)
        intent.putExtra("command", "sendToDeliveryAndGetQRCodes")
        startService(intent)
        Toast.makeText(this, "Запрос QR-кодов запущен ($cargoSpaces коробок)", Toast.LENGTH_SHORT)
            .show()
    }


}

@Composable
fun BotControlScreen(
    isBotRunning: Boolean,
    onStartBot: () -> Unit,
    onStopBot: () -> Unit,
    onCheckNow: () -> Unit,
    onGetQRCodesAndStickers: (Int) -> Unit,
    onOpenWbSettings: () -> Unit,
    onOpenTelegramSettings: () -> Unit,
    getCargoSpacesCount: () -> Int,
    modifier: Modifier = Modifier,
    onOpenSystemMessages: () -> Unit = {},
    pendingRequests: @Composable () -> Unit = {}
) {
    var showHelpDialog by rememberSaveable { mutableStateOf(false) }
    var showCargoDialog by remember { mutableStateOf(false) }
    var cargoSpacesInput by remember { mutableStateOf(getCargoSpacesCount().toString()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text(
            text = "Заказы Wildberries, стикеры и QR-коды в рабочем чате Telegram.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
        pendingRequests()
        TextButton(onClick = { showHelpDialog = true }) {
            Text("Как пользоваться")
        }
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (isBotRunning)
                    MaterialTheme.colorScheme.primaryContainer
                else
                    MaterialTheme.colorScheme.errorContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (isBotRunning) "🟢 БОТ РАБОТАЕТ" else "🔴 БОТ ОСТАНОВЛЕН",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = if (isBotRunning) "Отслеживание заказов активно" else "Нажмите «Включить бот» для старта",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Button(
                onClick = onStartBot,
                enabled = !isBotRunning,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Включить бот")
            }

            Button(
                onClick = onStopBot,
                enabled = isBotRunning,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Выключить бот")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onCheckNow,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
        ) {
            Text("🔍 Проверить заказы сейчас")
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = {
                cargoSpacesInput = getCargoSpacesCount().toString()
                showCargoDialog = true
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
        ) {
            Text("🏷 Получить QR-коды и стикеры поставки")
        }

        Spacer(modifier = Modifier.height(24.dp))

        HorizontalDivider()

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onOpenWbSettings,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
        ) {
            Text("Настройки для запросов к Wildberries")
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = onOpenTelegramSettings,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
        ) {
            Text("Настройки для запросов к Telegram")
        }

        TextButton(onClick = onOpenSystemMessages, modifier = Modifier.fillMaxWidth()) {
            Text("Журнал сообщений")
        }

        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Краткая памятка",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "• Пока бот включён и устройство в сети, приложение проверяет заказы в фоне. " +
                            "Минимальный интервал проверки — 15 минут. Он установлен по умолчанию и его можно увеличить в настройках Telegram.\n\n" +

                            "• Напишите СТАРТ в рабочем чате или теме Telegram и подтвердите заявку в этом приложении. " +

                            "Если пропустили заявку на добавление чата, нажмите „Ожидают решения“ на главном экране. Кнопка появляется, когда есть заявки требующие Вашего решения.\n " +
                            "В чат или тему, куда отправлена команда СТАРТ, будут приходить заказы и документы поставок. \n\n" +

                            "• Чтобы перенести стикеры, QR-коды и листы подбора в другую тему той же группы Telegram, " +
                            "напишите там ПОСТАВКА и подтвердите заявку.\n\n" +

                            "• " + stringResource(R.string.chat_menu_hint) + "\n\n" +

                            "• Для работы нужны интернет и токены Telegram и Wildberries. " +
                            "Как получить токены, объясняется в настройках. " +
                            "Токены хранятся в зашифрованном виде только в приложении на этом устройстве.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showHelpDialog) {
        AppHelpDialog(onDismiss = { showHelpDialog = false })
    }

    if (showCargoDialog) {
        AlertDialog(
            onDismissRequest = { showCargoDialog = false },
            title = { Text("Укажите количество коробок") },
            text = {
                Column {
                    Text("Укажите количество коробок (грузомест):")
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cargoSpacesInput,
                        onValueChange = { input ->
                            cargoSpacesInput = input.filter { it.isDigit() }
                        },
                        label = { Text("Количество коробок") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val count = cargoSpacesInput.toIntOrNull() ?: 1
                        val finalCount = if (count < 1) 1 else count
                        showCargoDialog = false
                        onGetQRCodesAndStickers(finalCount)
                    }
                ) {
                    Text("Продолжить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCargoDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}