package rocks.aston.hongguotv.feature.account

import org.junit.Assert.*
import org.junit.Test

class PhoneCountryTest {
    @Test fun mainlandPrefixAndInternationalLimitsMatchCurrentTvPolicy() {
        val mainland = phoneCountries.first()
        assertTrue(validAccountPhone("13800138000", mainland))
        assertFalse(validAccountPhone("12800138000", mainland))
        assertFalse(validAccountPhone("1380013800", mainland))
        assertFalse(validAccountPhone("1380013800a", mainland))
        val indonesia = phoneCountries.single { it.code == "+62" }
        assertTrue(validAccountPhone("8123456789012", indonesia))
        assertFalse(validAccountPhone("81234567890123", indonesia))
        assertEquals(14, phoneCountries.size)
        assertEquals(phoneCountries.size, phoneCountries.distinctBy { it.code }.size)
    }
}
