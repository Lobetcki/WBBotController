package com.activetour.wbbotcontroller.ui

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SystemMessagesDialog(prefs: PreferencesManager, onClose: () -> Unit) {
    var entries by remember { mutableStateOf<List<SystemJournal.Entry>?>(null) }
    var errorsOnly by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var isClearing by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val formatter = remember {
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())
    }

    LaunchedEffect(Unit) {
        var lastRevision: Long? = null
        var lastRead = 0L
        while (true) {
            val revision = SystemJournal.revision
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastRevision != revision || now - lastRead >= 60_000) {
                try {
                    entries = SystemJournal.entries()
                    failure = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failure = "Не удалось загрузить системные сообщения."
                }
                lastRevision = revision
                lastRead = now
            }
            delay(1_000)
        }
    }

    val visibleEntries = remember(entries, errorsOnly) {
        entries.orEmpty().filter { !errorsOnly || it.priority >= Log.WARN }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Журнал сообщений") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                JournalPendingRequestsButton(prefs)
                Text("История за последние 3 дня")
                FilterChip(
                    selected = errorsOnly,
                    onClick = { errorsOnly = !errorsOnly },
                    label = { Text("Ошибки и предупреждения") }
                )
                when {
                    failure != null -> Text(failure.orEmpty(), color = MaterialTheme.colorScheme.error)
                    entries == null -> Text("Загрузка…")
                    visibleEntries.isEmpty() -> Text(
                        if (errorsOnly) "Ошибок и предупреждений нет." else "Сообщений пока нет."
                    )
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleEntries, key = { it.id }) { entry ->
                            Text(
                                entry.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (entry.priority >= Log.WARN) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                formatter.format(Instant.ofEpochMilli(entry.time)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("ОК") } },
        dismissButton = {
            TextButton(
                enabled = entries.orEmpty().isNotEmpty() && !isClearing,
                onClick = { confirmClear = true }
            ) { Text("Очистить") }
        }
    )

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Очистить журнал сообщений?") },
            text = { Text("История будет удалена. Запросы, ожидающие решения, останутся доступны.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    isClearing = true
                    scope.launch {
                        try {
                            SystemJournal.clear()
                            entries = SystemJournal.entries()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failure = "Не удалось очистить системные сообщения."
                        } finally {
                            isClearing = false
                        }
                    }
                }) { Text("Очистить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Отмена") }
            }
        )
    }
}
