package com.activetour.wbbotcontroller.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun OtherPhonesBotWarning(onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Сохранён новый токен бота") },
        text = {
            Text(
                "На этом телефоне приложение поддерживает одного бота. " +
                    "Если другой телефон уже обрабатывает заказы этого кабинета Wildberries, " +
                    "выключите на нём бота перед запуском нового. " +
                    "Для заказов другого продавца укажите токен его кабинета WB. " +
                    "Приложение НЕ может проверить, какие боты работают на других телефонах."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("ОК") }
        }
    )
}
