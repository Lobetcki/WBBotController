package com.activetour.wbbotcontroller.service

import okhttp3.HttpUrl
import com.activetour.wbbotcontroller.utils.PreferencesManager
import okhttp3.OkHttpClient
import java.io.IOException

internal object WbHttp {
    internal fun isAllowed(url: HttpUrl): Boolean =
        url.isHttps && url.host == PreferencesManager.WB_API_HOST && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()

    val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            if (!isAllowed(request.url)) throw IOException("Недопустимый адрес WB API.")
            chain.proceed(request)
        }
        .build()
}
