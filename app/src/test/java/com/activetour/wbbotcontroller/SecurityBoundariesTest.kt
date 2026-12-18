package com.activetour.wbbotcontroller

import com.activetour.wbbotcontroller.service.WbHttp
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.wbSellerId
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class SecurityBoundariesTest {
    @Test
    fun rejectsNonOfficialEndpoints() {
        assertTrue(WbHttp.isAllowed(PreferencesManager.wbNewOrdersUrl))
        assertEquals("/api/v3/orders/new", PreferencesManager.wbNewOrdersUrl.encodedPath)
        assertEquals("/api/marketplace/v3/supplies/WB-GI-123/orders", PreferencesManager.wbSupplyOrdersUrl("WB-GI-123").encodedPath)
        assertEquals("/api/marketplace/v3/supplies/WB-GI-123/order-ids", PreferencesManager.wbSupplyOrderIdsUrl("WB-GI-123").encodedPath)
        assertEquals("/api/v3/supplies/WB-GI-123/trbx", PreferencesManager.wbSupplyBoxesUrl("WB-GI-123").encodedPath)
        assertEquals("/api/v3/supplies/WB-GI-123/trbx/stickers", PreferencesManager.wbSupplyBoxStickersUrl("WB-GI-123").encodedPath)
        assertEquals("/api/v3/supplies/WB-GI-123/deliver", PreferencesManager.wbDeliverSupplyUrl("WB-GI-123").encodedPath)
        listOf(
            "http://marketplace-api.wildberries.ru",
            "https://marketplace-api.wildberries.ru:8443",
            "https://marketplace-api.wildberries.ru.example.com",
            "https://marketplace-api.wildberries.ru@example.com"
        ).forEach { assertFalse(WbHttp.isAllowed(it.toHttpUrl())) }
        assertFalse(WbHttp.client.followRedirects)
        assertFalse(WbHttp.client.followSslRedirects)
    }

    @Test
    fun identifiesSellerAcrossTokenRotation() {
        val first = "323e4567-e89b-42d3-a456-426614174000"
        val other = "323e4567-e89b-42d3-a456-426614174001"
        val original = wbSellerId(token(first, 1))
        assertNotNull(original)
        assertEquals(original, wbSellerId(token(first, 2)))
        assertFalse(original == wbSellerId(token(other, 2)))
        assertNull(wbSellerId("invalid"))
    }

    private fun token(sid: String, expiresAt: Int): String {
        val payload = """{"sid":"$sid","exp":$expiresAt}"""
        return "header.${Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())}.signature"
    }
}
