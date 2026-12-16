package com.activetour.wbbotcontroller

import android.os.Bundle
import com.activetour.wbbotcontroller.ui.ChatBindingsSettings
import com.activetour.wbbotcontroller.ui.OtherPhonesBotWarning
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import com.activetour.wbbotcontroller.ui.TelegramBindingDialog
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.ui.theme.WBBotControllerTheme
import com.activetour.wbbotcontroller.utils.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TelegramSettingsActivity : ComponentActivity() {

    private lateinit var preferencesManager: PreferencesManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        preferencesManager = PreferencesManager(this)

        setContent {
            WBBotControllerTheme {
                TelegramBindingDialog(this@TelegramSettingsActivity.lifecycle)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    TelegramSettingsScreen(
                        preferencesManager = preferencesManager,
                        onBack = { finish() }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramSettingsScreen(
    preferencesManager: PreferencesManager,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var botName by remember(preferencesManager) { mutableStateOf(preferencesManager.getTelegramBotName()) }
    DisposableEffect(preferencesManager) {
        val unregister = preferencesManager.observeChatBindings {
            botName = preferencesManager.getTelegramBotName()
        }
        onDispose { unregister() }
    }

    // Telegram Settings State
    var botToken by remember { mutableStateOf(preferencesManager.getBotToken()) }
    var checkInterval by remember { mutableStateOf(preferencesManager.getCheckIntervalMinutes().toString()) }

    var isModified by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showTokenInfoDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showOtherPhonesWarning by rememberSaveable { mutableStateOf(false) }
    var leaveAfterWarning by rememberSaveable { mutableStateOf(false) }
    var saveSuccess by remember { mutableStateOf(false) }

    fun saveAllSettings(exitAfterSave: Boolean = false) {
        val newToken = botToken.trim()
        val tokenChanged = newToken.isNotEmpty() && newToken != preferencesManager.getBotToken()
        if (tokenChanged) {
            leaveAfterWarning = exitAfterSave
            showOtherPhonesWarning = true
        }
        preferencesManager.setBotToken(botToken)



        checkInterval.toIntOrNull()?.let {
            if (it >= 15) {
                preferencesManager.setCheckIntervalMinutes(it)
            } else {
                Toast.makeText(context, "Интервал не может быть меньше 15 минут", Toast.LENGTH_SHORT).show()
            }
        }

        isModified = false
        saveSuccess = true
        Toast.makeText(context, "Настройки Telegram сохранены", Toast.LENGTH_SHORT).show()

        CoroutineScope(Dispatchers.Main).launch {
            delay(2000)
            saveSuccess = false
        }
        if (exitAfterSave && !tokenChanged) onBack()
    }

    fun handleBackPress() {
        if (isModified) {
            showUnsavedDialog = true
        } else {
            onBack()
        }
    }

    BackHandler {
        handleBackPress()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("🤖 Настройки Telegram Бота") },
                navigationIcon = {
                    IconButton(onClick = { handleBackPress() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    IconButton(onClick = { saveAllSettings() }) {
                        Icon(Icons.Default.Check, contentDescription = "Сохранить", tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // КНОПКА СОХРАНИТЬ В САМОМ ВЕРХУ ФОРМЫ
            Button(
                onClick = { saveAllSettings() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Сохранить настройки Telegram")
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (saveSuccess) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Text(
                        text = "✅ Настройки Telegram Бота сохранены!",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // === КНОПКА ВСПЛЫВАЮЩЕЙ ИНФОРМАЦИИ О ТОКЕНЕ TELEGRAM ===
            OutlinedButton(
                onClick = { showTokenInfoDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Info, contentDescription = null)
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Text("Как получить токен Telegram")
            }

            Spacer(modifier = Modifier.height(16.dp))

            // === Telegram Bot Credentials ===
            Text(
                text = "Бот Telegram" + botName.orEmpty().takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(vertical = 8.dp)
            )

            OutlinedTextField(
                value = botToken,
                onValueChange = {
                    botToken = it
                    isModified = true
                },
                label = { Text("Токен бота Telegram") },
                placeholder = { Text("Введите токен от @BotFather") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Токен, с помощью которого приложение управляет вашим ботом") }
            )

            Spacer(modifier = Modifier.height(8.dp))

            ChatBindingsSettings(preferencesManager, isMax = false)

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()

            // === Application Settings ===
            Text(
                text = "Автоматическая проверка заказов",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(vertical = 8.dp)
            )

            OutlinedTextField(
                value = checkInterval,
                onValueChange = {
                    checkInterval = it
                    isModified = true
                },
                label = { Text("Интервал проверки заказов, мин") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Минимум 15 минут. Время фоновой проверки определяет Android.") }
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Кнопки сохранения и сброса внизу
            Button(
                onClick = { saveAllSettings() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Сохранить настройки Telegram")
            }

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Памятка по рабочему чату",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• Добавьте бота в рабочую группу через «Добавить участников».\n" +
                                "• Включите бота и напишите СТАРТ в чате или теме для заказов.\n" +
                                "• Хотите получать стикеры, QR-коды и листы подбора в другой теме этой группы? " +
                                "Напишите там ПОСТАВКА.\n" +
                                "• Разрешите подключение в открывшемся окне. Пропущенные заявки можно открыть на главном экране по кнопке «Ожидают решения».\n" +
                                "• " + stringResource(R.string.chat_menu_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text("🔄 Сбросить настройки Telegram")
            }
        }
    }

    // ВСПЛЫВАЮЩИЙ ДИАЛОГ - КАК ПОЛУЧИТЬ ТОКЕН TELEGRAM
    if (showTokenInfoDialog) {
        AlertDialog(
            onDismissRequest = { showTokenInfoDialog = false },
            title = { Text("Как получить токен Telegram") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "ШАГ 1. СОЗДАНИЕ БОТА\n" +
                                "1. Откройте Telegram и найдите официального бота @BotFather " +
                                "(у него синяя галочка).\n" +
                                "2. Отправьте ему команду /newbot.\n" +
                                "3. Задайте уникальное название бота (например, «Мои заказы») — это то, что увидят люди.\n" +
                                "4. Задайте уникальное имя пользователя, которое заканчивается на bot " +
                                "(например, my_orders_bot). Если имя занято, попробуйте другое.\n" +
                                "5. @BotFather пришлёт длинный токен (ключ). Скопируйте его, вставьте " +
                                "в поле «Токен бота Telegram» и нажмите «Сохранить настройки Telegram». " +
                                "Никому не показывайте этот токен. Все токены хранятся на Вашем устройстве в этом приложении\n\n" +

                                "ШАГ 2. ДОБАВЛЕНИЕ БОТА В ЧАТ/ГРУППУ\n" +
                                "1. В @BotFather отправьте команду /setprivacy, выберите своего бота " +
                                "и нажмите Disable. Это отключит режим приватности — иначе бот не увидит " +
                                "сообщения в группе. Используйте закрытую рабочую группу.\n\n" +

                                "2. " + stringResource(R.string.telegram_add_bot_to_group) + " " +
                                "Если бот уже в группе, после изменения настройки удалите его и добавьте снова. " +
                                "Имя пользователя бота можно посмотреть через /mybots в @BotFather.\n\n" +

                                "ШАГ 3. ЗАПУСК БОТА В ПРИЛОЖЕНИИ\n" +
                                "1. На главном экране нажмите «Включить бот».\n" +
                                "2. В чате Telegram или теме(подчате) где хотите получать информацию о заказах напишите СТАРТ или /start.\n" +
                                "3. Разрешите подключение во всплывающем окне приложения. " +
                                "Если пропустили окно, нажмите «Ожидают решения» на главном экране.\n\n" +

                                stringResource(R.string.token_storage_notice) + " " +
                                "Для авторизации приложение отправляет токен напрямую в Telegram по HTTPS. " +
                                "Храните токен в секрете. ",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showTokenInfoDialog = false }) {
                    Text("Понятно")
                }
            },
            dismissButton = {
                TextButton(onClick = { uriHandler.openUri(PreferencesManager.TELEGRAM_TOKEN_GUIDE_URL) }) {
                    Text("Инструкция Telegram")
                }
            }
        )
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text("Несохраненные изменения") },
            text = { Text("Вы изменили настройки. Нажмите 'Сохранить', чтобы сохранить изменения перед выходом.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnsavedDialog = false
                        saveAllSettings(exitAfterSave = true)
                    }
                ) {
                    Text("Сохранить и выйти")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showUnsavedDialog = false
                        onBack()
                    }
                ) {
                    Text("Выйти без сохранения", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }

    if (showOtherPhonesWarning) {
        OtherPhonesBotWarning {
            showOtherPhonesWarning = false
            if (leaveAfterWarning) onBack()
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Сброс настроек Telegram") },
            text = { Text("Вы уверены, что хотите сбросить настройки Telegram Бота?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        preferencesManager.setBotToken("")
                        (preferencesManager.getAllChatIds() + preferencesManager.getOrdersChatIds() +
                            preferencesManager.getSupplyChatIds()).forEach(preferencesManager::removeChatId)
                        preferencesManager.setOrdersThreadId(0)
                        preferencesManager.setSupplyThreadId(0)
                        botToken = ""
                        checkInterval = "15"
                        isModified = false
                        showResetDialog = false
                        Toast.makeText(context, "Настройки Telegram сброшены", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Сбросить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}