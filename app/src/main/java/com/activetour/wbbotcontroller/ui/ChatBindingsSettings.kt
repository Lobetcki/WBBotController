package com.activetour.wbbotcontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.service.TelegramChatLookup
import com.activetour.wbbotcontroller.service.TelegramChatNotices
import com.activetour.wbbotcontroller.utils.PreferencesManager

private data class ChatBinding(
    val chatId: String,
    val title: String?,
    val ordersTopic: Int?,
    val supplyTopic: Int?,
    val supportsTopics: Boolean
)

@Composable
internal fun ChatBindingsSettings(prefs: PreferencesManager) {
    var bindings by remember { mutableStateOf(emptyList<ChatBinding>()) }
    var chatToBlock by remember { mutableStateOf<String?>(null) }
    var chatToRemove by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var candidates by remember { mutableStateOf(emptyList<String>()) }
    var unavailable by remember { mutableStateOf(emptyList<String>()) }
    var blocked by remember { mutableStateOf(emptyList<String>()) }
    var showPicker by remember { mutableStateOf(false) }

    DisposableEffect(prefs) {
        val unregister = prefs.observeChatBindings {
            token = prefs.getBotToken()
            blocked = prefs.getBlockedTelegramChatIds().sorted()
            unavailable = prefs.getUnavailableTelegramChatIds().sorted()
            candidates = (prefs.getKnownTelegramChatIds() - prefs.getOrdersChatIds() -
                prefs.getSupplyChatIds() - prefs.getPausedChatRoles(false).keys -
                prefs.getPausedChatRoles(true).keys - blocked.toSet()).sorted()
            val orders = prefs.getOrdersChatIds().associateWith(prefs::getOrdersThreadId)
            val supplies = prefs.getSupplyChatIds().associateWith(prefs::getSupplyThreadId)
            val pausedOrders = prefs.getPausedChatRoles(supply = false)
            val pausedSupplies = prefs.getPausedChatRoles(supply = true)
            bindings = (orders.keys + supplies.keys + pausedOrders.keys + pausedSupplies.keys).sorted().map { chatId ->
                ChatBinding(chatId, prefs.getChatTitle(chatId), orders[chatId], supplies[chatId],
                    prefs.supportsChatTopics(chatId, orders[chatId] ?: pausedOrders[chatId],
                        supplies[chatId] ?: pausedSupplies[chatId]))
            }
        }
        onDispose { unregister() }
    }

    LaunchedEffect(prefs, token) {
        if (token.isNotBlank()) {
            TelegramChatLookup(prefs, token).refreshIdentityAndTitles(
                prefs.getOrdersChatIds() + prefs.getSupplyChatIds() +
                    prefs.getPausedChatRoles(false).keys + prefs.getPausedChatRoles(true).keys
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Привязанные чаты", style = MaterialTheme.typography.titleMedium)
        if (bindings.isEmpty()) {
            Text("Отправьте «СТАРТ» боту в чате, который нужно добавить.")
        }
        for (binding in bindings) {
            key(binding.chatId) {
                val chatId = binding.chatId
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(binding.title?.let { "$it · ID $chatId" } ?: "Чат · ID $chatId",
                            style = MaterialTheme.typography.titleSmall)
                        if (binding.supportsTopics) {
                            if (binding.ordersTopic != null) TopicField("ID темы заказов", binding.ordersTopic) { topic ->
                                prefs.setOrdersThreadId(chatId, topic)
                            }
                            if (binding.supplyTopic != null) TopicField("ID темы поставок", binding.supplyTopic) { topic ->
                                prefs.setSupplyThreadId(chatId, topic)
                            }
                        } else {
                            if (binding.ordersTopic != null) Text("Заказы → основной чат")
                            if (binding.supplyTopic != null) Text("Поставки → основной чат")
                        }
                        if (binding.ordersTopic != null) {
                            TextButton(onClick = {
                                val topic = binding.ordersTopic
                                prefs.removeChatRole(chatId, supply = false)
                                TelegramChatNotices.send(prefs, chatId, setOf(topic), "Рассылка заказов отключена.")
                            }) {
                                Text("Отключить рассылку заказов")
                            }
                        } else {
                            TextButton(onClick = {
                                val topic = prefs.getPausedChatRoles(false)[chatId] ?: 0
                                prefs.enableChatRole(chatId, supply = false)
                                TelegramChatNotices.send(prefs, chatId, setOf(topic), "Рассылка заказов включена.")
                            }) {
                                Text("Включить рассылку заказов")
                            }
                        }
                        if (binding.supplyTopic != null) {
                            TextButton(onClick = {
                                val topic = binding.supplyTopic
                                prefs.removeChatRole(chatId, supply = true)
                                TelegramChatNotices.send(prefs, chatId, setOf(topic), "Рассылка документов поставок отключена.")
                            }) {
                                Text("Отключить рассылку поставок")
                            }
                        } else {
                            TextButton(onClick = {
                                val topic = prefs.getPausedChatRoles(true)[chatId] ?: 0
                                prefs.enableChatRole(chatId, supply = true)
                                TelegramChatNotices.send(prefs, chatId, setOf(topic), "Рассылка документов поставок включена.")
                            }) {
                                Text("Включить рассылку поставок")
                            }
                        }
                        TextButton(onClick = { chatToRemove = chatId }) { Text("Удалить чат") }
                        TextButton(onClick = { chatToBlock = chatId }) { Text("Заблокировать") }
                    }
                }
            }
        }
        TextButton(enabled = token.isNotBlank(), onClick = { showPicker = true }) {
            Text("Добавить чаты Telegram")
        }
        BlockedTelegramChats(prefs, blocked)
    }

    if (showPicker && token.isNotBlank()) {
        TelegramChatPicker(prefs, token, candidates, blocked, unavailable, onClose = { showPicker = false })
    }

    chatToBlock?.let { chatId ->
        TelegramBlockChatDialog(prefs, chatId, onClose = { chatToBlock = null })
    }

    chatToRemove?.let { chatId ->
        AlertDialog(
            onDismissRequest = { chatToRemove = null },
            title = { Text("Удалить привязку чата?") },
            text = {
                val name = prefs.getChatTitle(chatId) ?: "Чат"
                Text("$name (ID $chatId) перестанет получать заказы и документы поставок.")
            },
            confirmButton = {
                TextButton(onClick = {
                    val topics = prefs.getTelegramChatNoticeTopics(chatId)
                    prefs.removeChatId(chatId)
                    prefs.hideTelegramChatFromDirectory(chatId)
                    prefs.getChatBindingRequests().filter { it.chatId == chatId }
                        .forEach { prefs.dismissChatBindingRequest(it) }
                    TelegramChatNotices.send(prefs, chatId, topics, "Чат отключён. Заказы и документы больше не будут приходить.")
                    chatToRemove = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { chatToRemove = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun TopicField(label: String, topic: Int?, onSave: (Int) -> Unit) {
    val saved = topic?.takeIf { it > 0 }?.toString().orEmpty()
    var text by remember(topic) { mutableStateOf(saved) }
    val entered = if (text.isBlank() && topic != null) 0 else text.trim().toIntOrNull()?.takeIf { it > 0 }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        supportingText = {
            Text(if (topic == null) "Рассылка не привязана" else "Пустое поле — основной чат")
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = text.isNotBlank() && entered == null,
        modifier = Modifier.fillMaxWidth()
    )
    if (text != saved) {
        TextButton(enabled = entered != null, onClick = { entered?.let(onSave) }) {
            Text("Сохранить тему")
        }
    }
}
