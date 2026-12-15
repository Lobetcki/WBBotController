package com.activetour.wbbotcontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import com.activetour.wbbotcontroller.utils.UserJournalMessage

@Composable
internal fun TelegramBindingDialog(lifecycle: Lifecycle) {
    val context = LocalContext.current
    val prefs = remember(context) { PreferencesManager(context.applicationContext) }
    var resumed by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var request by remember { mutableStateOf<PreferencesManager.ChatBindingRequest?>(null) }

    DisposableEffect(prefs, lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        val unregister = prefs.observeChatBindings {
            request = prefs.getChatBindingRequests(false, includeDeferred = false).firstOrNull()
        }
        onDispose {
            unregister()
            lifecycle.removeObserver(observer)
        }
    }

    val pending = request ?: return
    if (!resumed) return
    TelegramRequestDecision(prefs, pending, onClose = {})
}

@Composable
internal fun PendingTelegramRequestsButton(prefs: PreferencesManager) {
    var requests by remember(prefs) { mutableStateOf(emptyList<PreferencesManager.ChatBindingRequest>()) }
    var showRequests by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<PreferencesManager.ChatBindingRequest?>(null) }

    DisposableEffect(prefs) {
        val unregister = prefs.observeChatBindings { requests = prefs.getChatBindingRequests(false) }
        onDispose { unregister() }
    }

    if (requests.isNotEmpty()) {
        FilledTonalButton(onClick = { showRequests = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Ожидают решения (${requests.size})")
        }
    }

    if (!showRequests) return
    val current = selected?.takeIf { it in requests }
    if (current != null) {
        TelegramRequestDecision(prefs, current, onClose = { selected = null })
        return
    }
    AlertDialog(
        onDismissRequest = { showRequests = false },
        title = { Text("Запросы на подключение") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (requests.isEmpty()) Text("Нет запросов, ожидающих решения.")
                for (pending in requests) {
                    val name = pending.title?.takeIf { it.isNotBlank() }
                        ?: prefs.getChatTitle(false, pending.chatId) ?: "Чат"
                    val topic = if (pending.topic > 0) "тема ${pending.topic}" else "основной чат"
                    TextButton(onClick = { selected = pending }, modifier = Modifier.fillMaxWidth()) {
                        Column {
                            Text("$name · ID ${pending.chatId}", style = MaterialTheme.typography.titleSmall)
                            val data = if (pending.supplyOnly) "Документы поставок" else "Заказы и документы"
                            Text("$data · $topic", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showRequests = false }) { Text("Закрыть") } }
    )
}

@Composable
private fun TelegramRequestDecision(
    prefs: PreferencesManager,
    pending: PreferencesManager.ChatBindingRequest,
    onClose: () -> Unit
) {
    val chat = pending.title?.takeIf { it.isNotBlank() } ?: prefs.getChatTitle(false, pending.chatId) ?: "Чат"
    val topic = if (pending.topic > 0) "тема ${pending.topic}" else "основной чат"
    val data = if (pending.supplyOnly) "стикеры, QR-коды и листы подбора" else "заказы и документы поставок"

    val journalChat = "Чат «$chat» (ID ${pending.chatId}, $topic)"
    val requestedData = if (pending.supplyOnly) "документы поставок" else "заказы и документы поставок"

    var confirmingBlock by remember(pending) { mutableStateOf(false) }
    if (confirmingBlock) {
        AlertDialog(
            onDismissRequest = { confirmingBlock = false },
            title = { Text("Заблокировать чат?") },
            text = {
                Text(
                    "$chat (ID ${pending.chatId}) перестанет получать заказы и документы. " +
                        "Новые запросы от этого чата будут скрыты.\n\n" +
                        "Чтобы снять блокировку, откройте «Настройки Telegram» → «Добавить чаты Telegram». " +
                        "В разделе «Заблокированные чаты» нажмите «Разблокировать». " +
                        "Чтобы возобновить рассылку, подключите чат снова."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.blockTelegramChat(pending.chatId)
                    confirmingBlock = false
                    SystemJournal.recordVisible("Чат «$chat» (ID ${pending.chatId}) — заблокирован, рассылка отключена.")
                    onClose()
                }) { Text("Заблокировать") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingBlock = false }) { Text("Отмена") }
            }
        )
        return
    }

    val postpone = {
        prefs.deferTelegramBindingRequest(pending)
        onClose()
    }
    AlertDialog(
        onDismissRequest = postpone,
        title = { Text("Запрос доступа Telegram") },
        text = {
            Column {
                Text(
                    "$chat (ID ${pending.chatId}, $topic) хочет получать $data.\n\n" +
                        "Отложенные запросы можно открыть на главном экране по кнопке «Ожидают решения»."
                )
                TextButton(onClick = {
                    prefs.dismissChatBindingRequest(false, pending)
                    SystemJournal.recordVisible("$journalChat — отклонён запрос на $requestedData.")
                    onClose()
                }) { Text("Отклонить") }
                TextButton(onClick = { confirmingBlock = true }) { Text("Заблокировать") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val approved = prefs.approveChatBindingRequest(false, pending)
                if (approved) {
                    SystemJournal.recordVisible("$journalChat — разрешены $requestedData.")
                    onClose()
                } else {
                    SystemJournal.publish(UserJournalMessage.BINDING_SAVE_FAILED)
                }
            }) { Text("Разрешить") }
        },
        dismissButton = { TextButton(onClick = postpone) { Text("Позже") } }
    )
}
