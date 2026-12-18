package com.activetour.wbbotcontroller.utils

import com.google.gson.JsonParser
import java.util.Base64
import java.util.UUID

/** Используется для сравнения кабинетов. Подлинность токена проверяет WB API при запросе. */
internal fun wbSellerId(token: String): UUID? = runCatching {
    val parts = token.split('.')
    require(parts.size == 3 && parts.all(String::isNotBlank))
    val payload = Base64.getUrlDecoder().decode(parts[1]).decodeToString()
    val value = JsonParser.parseString(payload).asJsonObject.get("sid").asString
    UUID.fromString(value).takeIf { it.toString().equals(value, ignoreCase = true) }
}.getOrNull()
