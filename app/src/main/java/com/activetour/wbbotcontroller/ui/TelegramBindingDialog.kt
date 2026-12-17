package com.activetour.wbbotcontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.activetour.wbbotcontroller.service.TelegramChatNotices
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
    var requests by remember { mutableStateOf(emptyList<PreferencesManager.ChatBindingRequest>()) }

    DisposableEffect(prefs, lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        val unregister = prefs.observeChatBindings {
            requests = prefs.getChatBindingRequests(false, includeDeferred = false)
        }
        onDispose {
            unregister()
            lifecycle.removeObserver(observer)
        }
    }

    if (!resumed || requests.isEmpty()) return
    var blocking by remember { mutableStateOf<PreferencesManager.ChatBindingRequest?>(null) }
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp / 4).coerceAtLeast(190.dp)
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()).padding(12.dp)
            ) {
                Text("Запросы Telegram", style = MaterialTheme.typography.titleMedium)
                requests.forEachIndexed { index, pending ->
                    if (index > 0) HorizontalDivider()
                    Row {
                        Text(
                            requestDescription(prefs, pending),
                            modifier = Modifier.weight(1f).padding(top = 8.dp)
                        )
                        TextButton(
                            onClick = { prefs.deferTelegramBindingRequest(pending) },
                            modifier = Modifier.semantics { contentDescription = "Отложить запрос" }
                        ) { Text("×") }
                    }
                    FlowRow {
                        TextButton(onClick = { decideTelegramRequest(prefs, pending, approve = true) }) {
                            Text("Разрешить")
                        }
                        TextButton(onClick = { decideTelegramRequest(prefs, pending, approve = false) }) {
                            Text("Отклонить")
                        }
                        TextButton(onClick = { blocking = pending }) { Text("Заблокировать") }
                    }
                }
                Text(
                    "Решить можно позже в настройках Telegram, в разделе «Добавить чаты Telegram».",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
    blocking?.takeIf { it in requests }?.let {
        TelegramBlockChatDialog(prefs, it.chatId, onClose = { blocking = null })
    }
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

private fun chatName(prefs: PreferencesManager, pending: PreferencesManager.ChatBindingRequest): String =
    pending.title?.takeIf { it.isNotBlank() } ?: prefs.getChatTitle(false, pending.chatId) ?: "Чат"

private fun requestDescription(prefs: PreferencesManager, pending: PreferencesManager.ChatBindingRequest): String {
    val topic = if (pending.topic > 0) "тема ${pending.topic}" else "основной чат"
    val data = if (pending.supplyOnly) "стикеры, QR-коды и листы подбора" else "заказы и документы поставок"
    val name = chatName(prefs, pending)
    return if (pending.fromMembership) {
        "Бота добавили в «$name». Разрешить получать $data в основном чате?"
    } else if (!pending.supplyOnly && !prefs.isTelegramChatBound(pending.chatId)) {
        "Чат «$name» ($topic) хочет подключиться к приложению и получать $data."
    } else {
        "«$name» ($topic) хочет получать $data."
    }
}

private fun decideTelegramRequest(
    prefs: PreferencesManager,
    pending: PreferencesManager.ChatBindingRequest,
    approve: Boolean
): Boolean {
    if (approve) {
        if (!prefs.approveChatBindingRequest(false, pending)) {
            SystemJournal.publish(UserJournalMessage.BINDING_SAVE_FAILED)
            return false
        }
    } else {
        prefs.dismissChatBindingRequest(false, pending)
    }
    val topic = if (pending.topic > 0) "тема ${pending.topic}" else "основной чат"
    val data = if (pending.supplyOnly) "документы поставок" else "заказы и документы поставок"
    val action = if (approve) "разрешены $data" else "отклонён запрос на $data"
    SystemJournal.recordVisible("Чат «${chatName(prefs, pending)}» (ID ${pending.chatId}, $topic) — $action.")
    val message = when {
        !approve && pending.supplyOnly -> "Запрос на перенос документов поставок отклонён."
        !approve -> "Запрос на подключение чата отклонён."
        pending.supplyOnly -> "Документы поставок будут приходить в эту тему."
        else -> "Чат подключён. Чтобы открыть меню бота, напишите МЕНЮ."
    }
    TelegramChatNotices.send(prefs, pending.chatId, setOf(pending.topic), message)
    return true
}

@Composable
internal fun TelegramBlockChatDialog(
    prefs: PreferencesManager,
    chatId: String,
    onClose: () -> Unit
) {
    val name = prefs.getChatTitle(false, chatId) ?: "Чат"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Заблокировать чат?") },
        text = {
            Text(
                "$name (ID $chatId) перестанет получать заказы и документы. " +
                    "Приложение перестанет принимать заявки от этого чата.\n\n" +
                    "Снять блокировку можно в настройках Telegram, в списке «Заблокированные чаты». " +
                    "После этого подключите чат снова, чтобы возобновить рассылку."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val topics = prefs.getTelegramChatNoticeTopics(chatId)
                prefs.blockTelegramChat(chatId)
                TelegramChatNotices.send(prefs, chatId, topics, "Чат заблокирован владельцем приложения.")
                SystemJournal.recordVisible("Чат «$name» (ID $chatId) — заблокирован, рассылка отключена.")
                onClose()
            }) { Text("Заблокировать") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } }
    )
}

@Composable
internal fun BlockedTelegramChats(prefs: PreferencesManager, blocked: List<String>, enabled: Boolean = true) {
    if (blocked.isEmpty()) return
    Text("Заблокированные чаты", style = MaterialTheme.typography.titleSmall)
    for (id in blocked) {
        Text("${prefs.getChatTitle(false, id) ?: "Чат"} · $id")
        TextButton(enabled = enabled, onClick = {
            prefs.unblockTelegramChat(id)
            TelegramChatNotices.send(prefs, id, setOf(0), "Чат разблокирован. Для подключения отправьте СТАРТ.")
        }) {
            Text("Разблокировать")
        }
    }
}

@Composable
private fun TelegramRequestDecision(
    prefs: PreferencesManager,
    pending: PreferencesManager.ChatBindingRequest,
    onClose: () -> Unit
) {
    var confirmingBlock by remember(pending) { mutableStateOf(false) }
    if (confirmingBlock) {
        TelegramBlockChatDialog(prefs, pending.chatId, onClose = { confirmingBlock = false })
        return
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Запрос доступа Telegram") },
        text = {
            Column {
                Text(requestDescription(prefs, pending))
                TextButton(onClick = {
                    decideTelegramRequest(prefs, pending, approve = false)
                    onClose()
                }) { Text("Отклонить") }
                TextButton(onClick = { confirmingBlock = true }) { Text("Заблокировать") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (decideTelegramRequest(prefs, pending, approve = true)) onClose()
            }) { Text("Разрешить") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Назад") } }
    )
}
