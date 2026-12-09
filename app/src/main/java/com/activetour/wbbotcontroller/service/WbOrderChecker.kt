package com.activetour.wbbotcontroller.service

import android.content.Context
import com.activetour.wbbotcontroller.utils.AppLog as Log
import com.activetour.wbbotcontroller.model.WBOrder
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class WbOrderChecker(private val context: Context) {

    companion object {
        private const val TAG = "WbOrderChecker"
    }

    private val client = OkHttpClient()
    private val gson = Gson()
    private val prefs = PreferencesManager(context)

    suspend fun getNewOrders(): List<WBOrder> = withContext(Dispatchers.IO) {
        val token = prefs.getWbApiToken()
        val url = prefs.getWbOrdersUrl()

        if (token.isBlank()) {
            throw IOException("Токен Wildberries не настроен.")
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        try {
            val response = client.newCall(request).execute()
            val responseBody = response.body?.string() ?: throw IOException("Wildberries не вернул список заказов.")

            Log.d(TAG, "HTTP Status: ${response.code}")

            if (!response.isSuccessful) {
                throw IOException("Wildberries отклонил запрос заказов (HTTP ${response.code}).")
            }

            parseOrdersResponse(responseBody)
        } catch (e: IOException) {
            Log.e(TAG, "Ошибка при получении заказов: ${e.message}", e)
            throw e
        }
    }

    private fun parseOrdersResponse(responseBody: String): List<WBOrder> {
        try {
            val jsonObject = JsonParser.parseString(responseBody).asJsonObject

            if (!jsonObject.has("orders")) {
                Log.w(TAG, "Ответ не содержит поля 'orders'")
                throw IOException("В ответе Wildberries отсутствует список заказов.")
            }

            val ordersArray = jsonObject.getAsJsonArray("orders")
            if (ordersArray.isEmpty()) {
                Log.i(TAG, "Нет новых заказов")
                return emptyList()
            }

            val orderListType = object : TypeToken<ArrayList<WBOrder>>() {}.type
            val orders: List<WBOrder> = gson.fromJson(ordersArray, orderListType)

            Log.i(TAG, "✅ Получено ${orders.size} новых сборочных заданий")

            orders.forEach { order ->
                Log.d(TAG, "Заказ ID: ${order.id}, Артикул: ${order.article}, Дата: ${order.createdAt}")
            }

            return orders
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка парсинга JSON: ${e.message}")
            Log.d(TAG, "Ответ сервера: $responseBody")
            throw IOException("Не удалось прочитать список заказов Wildberries.", e)
        }
    }
}