package rocks.aston.hongguotv.core.data.account

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.AppException

class AccountPhonesTest {
    @Test fun supportedCountriesAndWireGroupingRetainLegacyPolicy() {
        assertEquals(14, AccountPhones.countries.size)
        assertEquals("+8613800000000", AccountPhones.normalize("86", "13800000000"))
        assertEquals("+85251234567", AccountPhones.canonical("+85251234567"))
        assertEquals("+852512 3456 7", AccountPhones.wire("+85251234567"))
        assertEquals("+81901 2345 6789", AccountPhones.wire("+8190123456789"))
        assertEquals("138****0000", AccountPhones.mask("13800000000"))
        assertEquals("+85251****67", AccountPhones.mask("+85251234567"))
    }

    @Test fun unsupportedAndMalformedPhonesFailWithoutChangingIdentity() {
        listOf("+11234567890", "+8612800000000", "+86138000000000", "１３８００００００００", "+8525123 4567").forEach { value ->
            try { AccountPhones.canonical(value); fail("accepted invalid phone") } catch (_: AppException) { }
        }
        AccountPhones.countries.forEach { country ->
            val local = if (country.code == "+86") "13800000000" else "5".repeat(country.min)
            assertEquals(country.code + local, AccountPhones.normalize(country.code, local))
        }
    }
}
