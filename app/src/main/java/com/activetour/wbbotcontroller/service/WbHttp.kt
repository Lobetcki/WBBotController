package com.activetour.wbbotcontroller.service

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

internal object WbHttp {
    internal fun isAllowed(url: HttpUrl): Boolean =
        url.isHttps && url.host == "marketplace-api.wildberries.ru" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()

    val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            if (!isAllowed(request.url)) throw IOException("Адрес WB API недопустим. Восстановите стандартные адреса в настройках.")
            chain.proceed(request)
        }
        .build()
}
