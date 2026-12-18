package com.activetour.wbbotcontroller

import com.activetour.wbbotcontroller.service.WBDeliveryAndQRCodes.SupplyContents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SupplyContentsTest {
    @Test
    fun readinessTracksActualOrdersAndBoxes() {
        val prepared = SupplyContents(setOf(101L, 102L), setOf("box-1", "box-2"))
        val reordered = SupplyContents(setOf(102L, 101L), setOf("box-2", "box-1"))

        assertEquals(prepared.fingerprint(), reordered.fingerprint())
        assertNotEquals(prepared.fingerprint(), prepared.copy(orders = setOf(101L, 103L)).fingerprint())
        assertNotEquals(prepared.fingerprint(), prepared.copy(boxes = setOf("box-1", "box-3")).fingerprint())
    }
}
