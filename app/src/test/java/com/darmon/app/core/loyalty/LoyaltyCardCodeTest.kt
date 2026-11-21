package com.darmon.app.core.loyalty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class LoyaltyCardCodeTest {
    @Test fun generatedCodesAreRandomOpaqueAndValid() {
        val first = LoyaltyCardCode.create()
        val second = LoyaltyCardCode.create()
        assertTrue(first.matches(Regex("^darmoncust:v1:[0-9a-f]{32}$")))
        assertEquals(first, LoyaltyCardCode.parse(first))
        assertNotEquals(first, second)
    }

    @Test fun rejectsWrongVersionPersonalDataAndUnexpectedText() {
        assertNull(LoyaltyCardCode.parse("darmoncust:v1:паспорт"))
        assertNull(LoyaltyCardCode.parse("darmoncust:v2:00000000000000000000000000000000"))
        assertNull(LoyaltyCardCode.parse("darmoncust:v1:00000000000000000000000000000000 "))
    }

    @Test fun deterministicBytesForFormatTest() {
        val fake = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) { bytes.fill(0xab.toByte()) }
        }
        assertEquals("darmoncust:v1:abababababababababababababababab", LoyaltyCardCode.create(fake))
    }
}
