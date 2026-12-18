package com.activetour.wbbotcontroller.service

import android.content.Context
import android.util.Base64
import com.activetour.wbbotcontroller.utils.AppLog as Log
import com.activetour.wbbotcontroller.model.StickerForOrder
import com.activetour.wbbotcontroller.model.WBOrder
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.UserJournalMessage
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class WBDeliveryAndQRCodes(private val context: Context) {

    companion object {
        private const val TAG = "WBDeliveryAndQRCodes"
    }

    private val client = WbHttp.client
    private val gson = Gson()
    private val prefs = PreferencesManager(context)
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Получить список ID всех заказов в поставке
     */
    suspend fun getOrderIdsList(supplyId: String): List<Long>? = withContext(Dispatchers.IO) {
        val token = prefs.getWbApiToken()
        if (token.isBlank()) {
            Log.e(TAG, "❌ WB API токен не настроен!")
            return@withContext null
        }

        val urlStr = prefs.getWbIdOrdersInSupplyUrl().replace("{supplyId}", supplyId).replace("%s", supplyId)
        val request = Request.Builder()
            .url(urlStr)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        return@withContext try {
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val body = response.body?.string() ?: return@withContext null
                val jsonObject = JsonParser.parseString(body).asJsonObject
                val orderIdsArray = jsonObject.getAsJsonArray("orderIds") ?: return@withContext null
                val orderIds = orderIdsArray.map { it.asLong }
                Log.i(TAG, "✅ Получены ID заказов поставки $supplyId: $orderIds")
                orderIds
            } else {
                Log.e(TAG, "❌ Ошибка получения ID заказов поставки $supplyId. Код: ${response.code}")
                null
            }
        } catch (e: IOException) {
            Log.e(TAG, "❌ Ошибка получения ID заказов: ${e.message}", e)
            null
        }
    }

    /**
     * Получение информации о деталях заказов в поставке
     */
    suspend fun getOrdersDetailsBySupply(
        orderIds: List<Long>,
        dateFrom: Long? = null,
        dateTo: Long? = null
    ): List<WBOrder>? = withContext(Dispatchers.IO) {
        if (orderIds.isEmpty()) return@withContext emptyList()

        val token = prefs.getWbApiToken()
        if (token.isBlank()) {
            Log.e(TAG, "❌ WB API токен не настроен!")
            return@withContext null
        }

        val orderIdSet = orderIds.toSet()
        val matchedOrders = mutableListOf<WBOrder>()
        var nextCursor: String? = "0"

        do {
            val url = prefs.getWBOrdersDetailsUrl().toHttpUrlOrNull()
                ?.newBuilder()
                ?.addQueryParameter("limit", prefs.getLimitForSelectionList().toString())
                ?.addQueryParameter("next", nextCursor)
                ?.apply {
                    dateFrom?.let { addQueryParameter("dateFrom", it.toString()) }
                    dateTo?.let { addQueryParameter("dateTo", it.toString()) }
                }
                ?.build() ?: return@withContext null

            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $token")
                .get()
                .build()

            try {
                val response = client.newCall(request).execute()
                if (!response.isSuccessful) {
                    Log.e(TAG, "❌ Ошибка API при получении деталей заказов. Код: ${response.code}")
                    return@withContext null
                }
                val body = response.body?.string() ?: return@withContext null
                val jsonObject = JsonParser.parseString(body).asJsonObject

                nextCursor = if (jsonObject.has("next") && !jsonObject.get("next").isJsonNull) {
                    jsonObject.get("next").asString
                } else {
                    null
                }

                if (jsonObject.has("orders")) {
                    val ordersArray = jsonObject.getAsJsonArray("orders")
                    val type = object : TypeToken<List<WBOrder>>() {}.type
                    val orders: List<WBOrder> = gson.fromJson(ordersArray, type)

                    val filtered = orders.filter { it.id in orderIdSet }
                    matchedOrders.addAll(filtered)
                }

            } catch (e: IOException) {
                Log.e(TAG, "❌ Ошибка: ${e.message}", e)
                return@withContext null
            }

        } while (matchedOrders.size < orderIdSet.size && !nextCursor.isNullOrEmpty() && nextCursor != "0")

        return@withContext matchedOrders
    }

    /**
     * Запрос стикеров (QR-кодов) для списка заказов в поставке
     */
    suspend fun getStickersForOrders(supplyId: String): List<StickerForOrder> = withContext(Dispatchers.IO) {
        val orderIds = getOrderIdsList(supplyId) ?: return@withContext emptyList()
        if (orderIds.isEmpty()) return@withContext emptyList()

        val token = prefs.getWbApiToken()
        if (token.isBlank()) {
            Log.e(TAG, "❌ WB API токен не настроен!")
            return@withContext emptyList()
        }

        val type = prefs.getTypeFileQRCodes()
        val url = prefs.getWbStickersUrl().toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("type", type)
            ?.addQueryParameter("width", "40")
            ?.addQueryParameter("height", "30")
            ?.build() ?: return@withContext emptyList()

        val jsonBody = gson.toJson(mapOf("orders" to orderIds))
        val body = jsonBody.toRequestBody(mediaType)

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()

        try {
            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.e(TAG, "❌ Ошибка получения стикеров от WB. Код: ${response.code}")
                return@withContext emptyList()
            }

            val bodyString = response.body?.string() ?: return@withContext emptyList()
            val jsonObject = JsonParser.parseString(bodyString).asJsonObject
            if (!jsonObject.has("stickers")) return@withContext emptyList()

            val stickersArray = jsonObject.getAsJsonArray("stickers")
            val result = mutableListOf<StickerForOrder>()

            for (element in stickersArray) {
                val stickerObj = element.asJsonObject
                val orderId = stickerObj.get("orderId").asLong
                val partA = if (stickerObj.has("partA")) stickerObj.get("partA").asString else ""
                val partB = if (stickerObj.has("partB")) stickerObj.get("partB").asString else ""
                val barcode = if (stickerObj.has("barcode")) stickerObj.get("barcode").asString else ""
                val fileBase64 = if (stickerObj.has("file")) stickerObj.get("file").asString else barcode

                if (fileBase64.isNotEmpty()) {
                    val fileBytes = try {
                        Base64.decode(fileBase64, Base64.DEFAULT)
                    } catch (e: Exception) {
                        null
                    }

                    if (fileBytes != null) {
                        val file = File(context.cacheDir, "sticker_${orderId}.$type")
                        FileOutputStream(file).use { fos -> fos.write(fileBytes) }

                        result.add(
                            StickerForOrder(
                                orderId = orderId,
                                partA = partA,
                                partB = partB,
                                barcode = barcode,
                                file = file
                            )
                        )
                    }
                }
            }

            Log.i(TAG, "✅ Успешно получено ${result.size} стикеров для заказов поставки $supplyId")
            return@withContext result

        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка при получении стикеров: ${e.message}", e)
            return@withContext emptyList()
        }
    }

    /**
     * Запрос QR-кодов грузомест (коробок) поставки от WB API
     */
    data class QrResult(val files: List<File>, val errorMessage: String?)
    data class DeliveryResult(
        val success: Boolean,
        val errorMessage: String?,
        val userMessage: String? = null,
        val journalNotice: UserJournalMessage? = null
    )

    private fun parseWbError(responseBody: String, responseCode: Int): String {
        val body = responseBody.trim()
        if (body.isNotEmpty()) {
            val parsed = runCatching { JsonParser.parseString(body) }.getOrNull()
            if (parsed?.isJsonObject == true) {
                val json = parsed.asJsonObject
                for (field in listOf("message", "errorText", "detail", "error", "title")) {
                    val value = json.get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    val message = value?.asString?.trim()
                    if (!message.isNullOrEmpty()) return message
                }
            } else if (parsed == null && !body.startsWith("<") && !body.startsWith("{") && !body.startsWith("[")) {
                return body.take(200)
            } else if (parsed?.isJsonPrimitive == true && parsed.asJsonPrimitive.isString) {
                val message = parsed.asString.trim()
                if (message.isNotEmpty()) return message
            }
        }

        return when (responseCode) {
            400, 422 -> "Wildberries отклонил данные. Проверьте параметры поставки."
            401 -> "Проверьте токен Wildberries в настройках."
            402 -> "Wildberries требует оплату. Проверьте уведомления в кабинете."
            403 -> "Проверьте права токена Wildberries."
            404 -> "Wildberries не нашёл поставку или запрошенные данные."
            409 -> "Wildberries отклонил операцию. Проверьте статус поставки и число грузомест."
            429 -> "Слишком много запросов. Повторите чуть позже."
            in 500..599 -> "Wildberries временно недоступен. Повторите позже."
            else -> "Не удалось выполнить операцию в Wildberries. Проверьте поставку и повторите."
        }
    }

    /**
     * Запрос QR-кодов грузомест (коробок) поставки от WB API с детализацией ошибки
     */
    suspend fun getQRCodesSuppliesWithDetails(supplyId: String): QrResult = withContext(Dispatchers.IO) {
        val token = prefs.getWbApiToken()
        if (token.isBlank()) {
            return@withContext QrResult(emptyList(), "WB API токен не настроен")
        }

        val trbxIds = getTrbxIdsForSupply(supplyId)
        if (trbxIds.isNullOrEmpty()) {
            return@withContext QrResult(emptyList(), "У поставки $supplyId нет зарегистрированных грузомест. Сначала сформируйте поставку и укажите количество коробок.")
        }

        val type = prefs.getTypeFileQRCodes().lowercase()
        if (type !in setOf("svg", "zplv", "zplh", "png")) {
            return@withContext QrResult(emptyList(), "Неподдерживаемый формат QR-стикера: $type")
        }
        val rawUrl = prefs.getWBQRCodeSuppliesUrl().replace("{supplyId}", supplyId).replace("%s", supplyId)
        val url = rawUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("type", type)
            ?.build() ?: return@withContext QrResult(emptyList(), "Неверный URL генерации QR-кодов")

        val jsonBody = gson.toJson(mapOf("trbxIds" to trbxIds))
        val body = jsonBody.toRequestBody(mediaType)

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()

        return@withContext try {
            val response = client.newCall(request).execute()
            val bodyString = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                val jsonObject = JsonParser.parseString(bodyString).asJsonObject
                if (!jsonObject.has("stickers")) {
                    return@withContext QrResult(emptyList(), "Wildberries не вернул QR-стикеры коробок.")
                }
                val stickersArray = jsonObject.getAsJsonArray("stickers")
                val resultFiles = mutableListOf<File>()

                for ((index, element) in stickersArray.withIndex()) {
                    val stickerObj = element.asJsonObject
                    val fileContent = stickerObj.get("file")
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        .orEmpty()
                    if (fileContent.isNotEmpty()) {
                        try {
                            val fileBytes = if (type == "png") {
                                Base64.decode(fileContent, Base64.DEFAULT)
                            } else {
                                fileContent.toByteArray(Charsets.UTF_8)
                            }
                            val barcode = stickerObj.get("barcode")
                                ?.takeUnless { it.isJsonNull }
                                ?.asString
                                .orEmpty()
                            val safeId = barcode.replace(Regex("[^A-Za-z0-9_-]"), "_")
                                .take(80).ifBlank { "${supplyId}_$index" }
                            val tempFile = File(context.cacheDir, "qrcode_trbx_${safeId}.$type")
                            FileOutputStream(tempFile).use { fos -> fos.write(fileBytes) }
                            resultFiles.add(tempFile)
                        } catch (e: Exception) {
                            Log.e(TAG, "❌ Ошибка сохранения QR-стикера №${index + 1}", e)
                        }
                    }
                }
                if (resultFiles.isEmpty()) {
                    QrResult(emptyList(), "WB API вернул пустой список файлов стикеров для грузомест")
                } else {
                    QrResult(resultFiles, null)
                }
            } else {
                val err = parseWbError(bodyString, response.code)
                QrResult(emptyList(), err)
            }
        } catch (e: Exception) {
            QrResult(emptyList(), e.message ?: "Сетевая ошибка при запросе QR-кодов")
        }
    }

    /**
     * Вспомогательный метод для получения ID грузомест поставки
     */
    suspend fun getTrbxIdsForSupply(supplyId: String): List<String>? = withContext(Dispatchers.IO) {
        val token = prefs.getWbApiToken()
        val url = prefs.getWBListBoxIDsUrl().replace("{supplyId}", supplyId).replace("%s", supplyId)

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        try {
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val bodyString = response.body?.string() ?: return@withContext null
                val jsonObject = JsonParser.parseString(bodyString).asJsonObject
                // GET /trbx возвращает {"trbxes":[{"id":"WB-MP-..."}]} или {"trbxs":[{"id":"WB-TRBX-..."}]}.
                val trbxArray = jsonObject.getAsJsonArray("trbxes")
                    ?: jsonObject.getAsJsonArray("trbxs")
                    ?: run {
                        Log.e(TAG, "❌ В ответе GET /trbx отсутствует поле trbxes/trbxs")
                        return@withContext null
                    }
                trbxArray.mapNotNull { element ->
                    element.takeIf { it.isJsonObject }
                        ?.asJsonObject
                        ?.get("id")
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                }
            } else {
                val errorBody = response.body?.string().orEmpty()
                Log.e(TAG, "❌ Ошибка получения списка грузомест. Код: ${response.code}, ответ: $errorBody")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка: ${e.message}", e)
            null
        }
    }

    /**
     * Добавить количество грузомест в поставку с детализацией ошибки
     */
    suspend fun addCargoLocations(supplyId: String, cargoCount: Int? = null): DeliveryResult = withContext(Dispatchers.IO) {
        val numberCargoSpaces = cargoCount ?: prefs.getNumberCargoSpaces()
        if (numberCargoSpaces < 1) return@withContext DeliveryResult(false, "Количество грузомест меньше 1")
        val token = prefs.getWbApiToken()
        if (token.isBlank()) return@withContext DeliveryResult(false, "WB API токен не настроен")

        val jsonBody = gson.toJson(mapOf("amount" to numberCargoSpaces))
        val body = jsonBody.toRequestBody(mediaType)
        val url = prefs.getWbAddNumberCargoSpacesUrl().replace("{supplyId}", supplyId).replace("%s", supplyId)

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()

        return@withContext try {
            val response = client.newCall(request).execute()
            val bodyString = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                DeliveryResult(true, null)
            } else {
                val err = parseWbError(bodyString, response.code)
                DeliveryResult(false, err)
            }
        } catch (e: Exception) {
            DeliveryResult(false, e.message ?: "Сетевая ошибка при добавлении грузомест")
        }
    }

    /**
     * Генерация CSV-файла (Лист подбора) для печати/склада
     */
    suspend fun generateSelectionSheet(supplyId: String, stickers: List<StickerForOrder>): File? = withContext(Dispatchers.IO) {
        val orderIds = getOrderIdsList(supplyId) ?: return@withContext null
        if (orderIds.isEmpty()) return@withContext null

        val orders = getOrdersDetailsBySupply(orderIds) ?: return@withContext null
        if (orders.map { it.id }.toSet() != orderIds.toSet()) return@withContext null
        val tempFile = File(context.cacheDir, "selection_sheet_${supplyId}.csv")

        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        FileOutputStream(tempFile).use { fos ->
            fos.write(bom)
            val writer = fos.bufferedWriter(Charsets.UTF_8)
            writer.write("№ задания;Артикул продавца;Дата создания;Стикер")
            writer.newLine()

            orders.forEach { order ->
                val row = listOf(
                    order.id.toString(),
                    order.article,
                    order.createdAt,
                    stickers.find { it.orderId == order.id }
                        ?.let { "${it.partA} ${it.partB}" }
                        ?: ""
                )
                writer.write(row.joinToString(";") { escapeCsv(it) })
                writer.newLine()
            }
            writer.flush()
        }
        return@withContext tempFile
    }

    internal data class SupplyContents(val orders: Set<Long>, val boxes: Set<String>) {
        fun fingerprint(): String = orders.sorted().joinToString(",") + "|" + boxes.sorted().joinToString(",")
    }

    internal suspend fun getSupplyContents(supplyId: String): SupplyContents? {
        val orders = getOrderIdsList(supplyId) ?: return null
        val boxes = getTrbxIdsForSupply(supplyId) ?: return null
        return SupplyContents(orders.toSet(), boxes.toSet())
    }

    private fun escapeCsv(value: String): String {
        val needQuotes = value.contains(';') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needQuotes) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
    }

    /**
     * Получить количество реально зарегистрированных грузомест (trbx) на сервере WB
     */
    suspend fun getTrbxCountForSupply(supplyId: String): Int = withContext(Dispatchers.IO) {
        val trbxIds = getTrbxIdsForSupply(supplyId)
        trbxIds?.size ?: 0
    }

    /**
     * Передать поставку в доставку с детализацией ошибки от WB API
     */
    suspend fun sendToDeliveryWithDetails(supplyId: String): DeliveryResult = withContext(Dispatchers.IO) {
        val routingGeneration = prefs.getWbRoutingGeneration()
        val boxIds = getTrbxIdsForSupply(supplyId)
        val blockedMessage = when {
            boxIds == null -> "Не удалось проверить грузоместа в Wildberries. Передача в доставку отменена."
            boxIds.isEmpty() -> "У поставки нет зарегистрированных коробок. Сначала сформируйте поставку и укажите количество коробок."
            else -> null
        }
        if (blockedMessage != null) {
            Log.w(TAG, "Поставка $supplyId. $blockedMessage")
            val notice = if (boxIds == null) UserJournalMessage.BOX_CHECK_FAILED
                else UserJournalMessage.BOXES_NOT_REGISTERED
            return@withContext DeliveryResult(false, blockedMessage, blockedMessage, notice)
        }
        val orders = getOrderIdsList(supplyId)?.toSet()
        val boxes = checkNotNull(boxIds).toSet()
        val prepared = prefs.getPreparedSupply(supplyId)
        if (orders.isNullOrEmpty() || prepared != SupplyContents(orders, boxes).fingerprint()) {
            val message = "Сначала сформируйте поставку заново. Нужны QR-коды всех коробок, стикеры всех заказов и лист подбора."
            return@withContext DeliveryResult(false, message, message, UserJournalMessage.SUPPLY_DOCUMENTS_REQUIRED)
        }
        val actualTrbxCount = boxes.size
        val token = prefs.getWbApiToken()
        if (token.isBlank()) return@withContext DeliveryResult(false, "WB API токен не настроен")

        if (routingGeneration != prefs.getWbRoutingGeneration()) {
            return@withContext DeliveryResult(false, "Кабинет Wildberries изменился. Передача отменена.")
        }
        val url = "${prefs.getWbSuppliesUrl()}/$supplyId/deliver"
        val jsonBody = gson.toJson(mapOf("cargoSpacesCount" to actualTrbxCount))
        val body = jsonBody.toRequestBody(mediaType)

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .patch(body)
            .build()

        return@withContext try {
            val response = client.newCall(request).execute()
            val bodyString = response.body?.string().orEmpty()
            Log.i(TAG, "📦 Ответ WB на deliver [supplyId=$supplyId, cargoSpacesCount=$actualTrbxCount]: код=${response.code}")
            if (response.isSuccessful && (response.code == 200 || response.code == 204)) {
                prefs.setPreparedSupply(supplyId, null)
                DeliveryResult(true, null)
            } else {
                val err = parseWbError(bodyString, response.code)
                DeliveryResult(false, err)
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка передачи в доставку: ${e.message}", e)
            DeliveryResult(false, e.message ?: "Сетевая ошибка при передаче в доставку")
        }
    }

//    suspend fun sendToDelivery(supplyId: String, cargoSpacesCount: Int = prefs.getNumberCargoSpaces()): Boolean {
//        return sendToDeliveryWithDetails(supplyId).success
//    }

    /**
     * Объединяет все отдельные файлы стикеров в один единый многостраничный PDF-файл
     */
    fun createMergedStickersPdf(stickers: List<StickerForOrder>, supplyId: String): File? {
        val validStickers = stickers.filter { it.file.exists() }
        if (validStickers.isEmpty()) return null

        val outputFile = File(context.cacheDir, "all_stickers_${supplyId}.pdf")
        val pdfDocument = android.graphics.pdf.PdfDocument()

        return try {
            var pageIndex = 1
            for (sticker in validStickers) {
                val bitmap = android.graphics.BitmapFactory.decodeFile(sticker.file.absolutePath) ?: continue

                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, pageIndex).create()
                val page = pdfDocument.startPage(pageInfo)

                page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                pdfDocument.finishPage(page)

                bitmap.recycle()
                pageIndex++
            }

            if (pageIndex - 1 != stickers.size) return null

            FileOutputStream(outputFile).use { fos ->
                pdfDocument.writeTo(fos)
            }
            Log.i(TAG, "✅ Создан объединённый PDF-файл со стикерами: ${outputFile.absolutePath}")
            outputFile
        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка объединения стикеров в PDF: ${e.message}", e)
            null
        } finally {
            try {
                pdfDocument.close()
            } catch (_: Exception) {}
        }
    }

    /**
     * Объединяет QR-стикеры коробок (грузомест) поставки в PDF-файл (для конкретной коробки или для всех)
     */
    fun createMergedQrCodesPdf(qrFiles: List<File>, supplyId: String, boxIndex: Int? = null): File? {
        val validFiles = if (boxIndex != null && boxIndex > 0 && boxIndex <= qrFiles.size) {
            listOf(qrFiles[boxIndex - 1]).filter { it.exists() }
        } else {
            qrFiles.filter { it.exists() }
        }
        if (validFiles.isEmpty()) return null

        val fileName = if (boxIndex != null) "qr_code_${supplyId}_box_${boxIndex}.pdf" else "qr_codes_${supplyId}.pdf"
        val outputFile = File(context.cacheDir, fileName)
        val pdfDocument = android.graphics.pdf.PdfDocument()

        return try {
            var pageIndex = 1
            for (file in validFiles) {
                val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: continue

                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, pageIndex).create()
                val page = pdfDocument.startPage(pageInfo)

                page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                pdfDocument.finishPage(page)

                bitmap.recycle()
                pageIndex++
            }

            if (pageIndex - 1 != validFiles.size) return null

            FileOutputStream(outputFile).use { fos ->
                pdfDocument.writeTo(fos)
            }
            Log.i(TAG, "✅ Создан PDF-файл с QR-кодом коробки: ${outputFile.absolutePath}")
            outputFile
        } catch (e: Exception) {
            Log.e(TAG, "❌ Ошибка объединения QR-кодов в PDF: ${e.message}", e)
            null
        } finally {
            try {
                pdfDocument.close()
            } catch (_: Exception) {}
        }
    }
}