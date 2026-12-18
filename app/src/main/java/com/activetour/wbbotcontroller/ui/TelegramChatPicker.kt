package com.activetour.wbbotcontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.activetour.wbbotcontroller.service.TelegramChatNotices
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.service.TelegramChatLookup
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import com.activetour.wbbotcontroller.utils.UserJournalMessage
import kotlinx.coroutines.launch

@Composable
internal fun TelegramChatPicker(
    prefs: PreferencesManager,
    token: String,
    candidates: List<String>,
    blocked: List<String>,
    unavailable: List<String>,
    onClose: () -> Unit
) {
    var selected by remember(token) { mutableStateOf(emptySet<String>()) }
    var enteredId by remember(token) { mutableStateOf("") }
    var busy by remember(token) { mutableStateOf(false) }
    var result by remember(token) { mutableStateOf("") }
    var chatToBlock by remember(token) { mutableStateOf<String?>(null) }
    var chatToRemove by remember(token) { mutableStateOf<String?>(null) }
    var chatToDelete by remember(token) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lookup = remember(prefs, token) { TelegramChatLookup(prefs, token) }

    LaunchedEffect(lookup) {
        lookup.refreshIdentityAndTitles(prefs.getKnownTelegramChatIds())
    }

    fun addChats(chatIds: Collection<String>) {
        busy = true
        result = ""
        scope.launch {
            try {
                var added = 0
                for (id in chatIds) {
                    if (prefs.hasOrderChat(id) || prefs.hasSupplyChat(id)) continue
                    if (lookup.verify(id) && prefs.getBotToken() == token &&
                        prefs.registerTelegramChat(id, 0)
                    ) {
                        prefs.getChatBindingRequests().filter { it.chatId == id }
                            .forEach { prefs.dismissChatBindingRequest(it) }
                        TelegramChatNotices.send(prefs, id, setOf(0), "Чат подключён. Чтобы открыть меню бота, напишите МЕНЮ.")
                        added++
                    }
                }
                if (added > 0) SystemJournal.publish(UserJournalMessage.BINDING_APPROVED)
                if (added == chatIds.size) onClose()
                else result = "Добавлено: $added из ${chatIds.size}. Проверьте доступ бота к остальным чатам."
            } finally {
                busy = false
            }
        }
    }

    chatToBlock?.let { id ->
        TelegramBlockChatDialog(prefs, id, onClose = { chatToBlock = null })
    }
    val removingId = chatToDelete ?: chatToRemove
    if (removingId != null) {
        val permanent = chatToDelete != null
        val closeConfirmation = {
            chatToRemove = null
            chatToDelete = null
        }
        AlertDialog(
            onDismissRequest = closeConfirmation,
            title = { Text(if (permanent) "Удалить чат навсегда?" else "Удалить чат из списка?") },
            text = {
                val name = prefs.getChatTitle(removingId) ?: "Чат"
                Text(
                    if (permanent) {
                        val blockNotice = if (prefs.isTelegramChatBlocked(removingId)) " Блокировка чата тоже будет удалена." else ""
                        "$name (ID $removingId) и его настройки будут удалены из приложения. " +
                            "Восстановить прежние привязки нельзя.$blockNotice Записи в журнале останутся. " +
                            "Если бота снова добавят в чат, его можно будет подключить заново."
                    } else {
                        "$name (ID $removingId) исчезнет из списка доступных чатов. " +
                            "Чтобы вернуть его в список, найдите чат по ID."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (permanent) {
                        prefs.deleteUnavailableTelegramChat(removingId)
                    } else {
                        val topics = prefs.getTelegramChatNoticeTopics(removingId)
                        prefs.hideTelegramChatFromDirectory(removingId)
                        prefs.getChatBindingRequests().filter { it.chatId == removingId }
                            .forEach { prefs.dismissChatBindingRequest(it) }
                        TelegramChatNotices.send(prefs, removingId, topics, "Чат удалён из списка в приложении.")
                    }
                    selected = selected - removingId
                    closeConfirmation()
                }) { Text(if (permanent) "Удалить навсегда" else "Удалить") }
            },
            dismissButton = {
                TextButton(onClick = closeConfirmation) { Text("Отмена") }
            }
        )
        return
    }

    val eligibleSelection = candidates.filter { it in selected }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Добавить чаты Telegram") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Здесь показаны чаты, которые видел бот. " +
                        "При добавлении заказы и документы будут отправляться в основной чат. Темы можно выбрать после добавления."
                )
                PendingTelegramRequestsButton(prefs)
                if (candidates.isEmpty()) Text("Добавьте бота в группу или найдите чат по ID.")
                for (id in candidates) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = id in selected,
                            enabled = !busy,
                            onCheckedChange = { checked -> selected = if (checked) selected + id else selected - id }
                        )
                        Text("${prefs.getChatTitle(id) ?: "Чат"} · $id",
                            modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { chatToRemove = id }) {
                            Text("Удалить")
                        }
                    }
                    TextButton(enabled = !busy, onClick = { chatToBlock = id }) {
                        Text("Заблокировать")
                    }
                }
                OutlinedTextField(
                    value = enteredId,
                    onValueChange = { enteredId = it },
                    enabled = !busy,
                    label = { Text("ID чата") },
                    singleLine = true
                )
                val chatId = enteredId.trim().toLongOrNull()?.toString()
                TextButton(enabled = !busy && chatId != null, onClick = {
                    val id = chatId ?: return@TextButton
                    busy = true
                    result = ""
                    scope.launch {
                        try {
                            result = when {
                                prefs.isTelegramChatBlocked(id) -> "Сначала разблокируйте чат."
                                prefs.hasOrderChat(id) || prefs.hasSupplyChat(id) ->
                                    "Этот чат уже привязан."
                                lookup.verify(id) -> {
                                    prefs.showTelegramChatInDirectory(id)
                                    selected = selected + id
                                    ""
                                }
                                else -> "Чат недоступен. Проверьте ID и доступ бота."
                            }
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Найти чат") }
                if (unavailable.isNotEmpty()) {
                    Text("Недоступные чаты")
                    Text("Чтобы восстановить доступ, снова добавьте бота в группу.")
                    for (id in unavailable) {
                        Text("${prefs.getChatTitle(id) ?: "Чат"} · $id")
                        TextButton(enabled = !busy, onClick = { chatToDelete = id }) {
                            Text("Удалить навсегда")
                        }
                    }
                }
                BlockedTelegramChats(prefs, blocked, enabled = !busy)
                if (busy) Text("Проверяем доступ бота…")
                if (result.isNotBlank()) Text(result)
                TextButton(enabled = !busy && candidates.isNotEmpty(), onClick = { addChats(candidates) }) {
                    Text("Добавить все")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && eligibleSelection.isNotEmpty(), onClick = {
                addChats(eligibleSelection)
            }) { Text("Добавить выбранные") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Закрыть") } }
    )
}
