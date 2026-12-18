package com.activetour.wbbotcontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.activetour.wbbotcontroller.R

@Composable
fun AppHelpDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Как пользоваться") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "Для магазинов, которые хранят товары у себя и сами привозят " +
                        "заказы в пункт приёмки Wildberries (модель FBS). " +
                        "Владелец включает бота на одном рабочем телефоне, а команда работает в чате Telegram."
                )

                HelpSection(
                    title = "Подключите Wildberries и Telegram",
                    body = "Откройте настройки и сохраните токены — ключи доступа к заказам и боту. " +
                        "Где их взять, объясняется в разделах «Настройки Wildberries» и «Настройки Telegram». " +
                        "Затем на главном экране нажмите «Включить бот»."
                )

                HelpSection(
                    title = "Подтвердите рабочий чат",
                    body = "Настройте доступ бота к сообщениям группы по подсказке «Как получить токен Telegram». " +
                        stringResource(R.string.telegram_add_bot_to_group) + "\n\n" +
                        "Напишите СТАРТ или /start в чате или теме для заказов. " +
                        "Разрешите подключение во всплывающем окне. Пропущенные заявки можно разрешить или отклонить " +
                        "на главном экране по кнопке «Ожидают решения». " +
                        "Чтобы получать документы в другой теме этой группы, отправьте там ПОСТАВКА " +
                        "и подтвердите заявку."
                )

                HelpSection(
                    title = "Проверьте заказы",
                    body = "Нажмите «Проверить заказы сейчас» на телефоне. " +
                        "Пока бот включён и телефон в сети, приложение также проверяет заказы в фоне " +
                        "и отправляет новые в подтверждённые чаты."
                )

                HelpSection(
                    title = "Подготовьте поставку",
                    body = stringResource(R.string.chat_menu_hint) + " " +
                        "В чате или теме для поставок нажмите «Сформировать поставку». " +
                        "Выберите нужную поставку, если их несколько, и укажите число коробок. " +
                        "Соберите товары по листу подбора. Наклейте стикеры на упакованные заказы, " +
                        "а QR-коды — на соответствующие коробки. Когда весь комплект отправлен в чат, " +
                        "любой участник привязанной темы может нажать «Передать в доставку». Затем отвезите коробки " +
                        "в пункт, который принимает ваши заказы."
                )

                HelpSection(
                    title = "Если что-то не получается",
                    body = "Откройте «Журнал сообщений» на главном экране. " +
                        "Если Wildberries просит указать параметры отгрузки или маркировку, " +
                        "проверьте поставку в кабинете продавца."
                )

                HelpSection(
                    title = "Как перейти на новый телефон",
                    body = "На старом телефоне нажмите «Выключить бот» и дождитесь его остановки. " +
                        "Затем сохраните ключи на новом телефоне, включите бота и заново подтвердите " +
                        "рабочие чаты и темы. Проверьте заказы вручную."
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenSettings) {
                Text("Открыть настройки")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        }
    )
}

@Composable
private fun HelpSection(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall
        )
        Text(text = body)
    }
}
