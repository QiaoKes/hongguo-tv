package rocks.aston.hongguotv.core.data.account

import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.FailureKind

/** Same supported regions and wire grouping as the existing TV Passport client. */
object AccountPhones {
    data class Country(val code: String, val name: String, val min: Int, val max: Int)
    val countries = listOf(
        Country("+86", "中国大陆", 11, 11), Country("+852", "中国香港", 8, 8),
        Country("+853", "中国澳门", 8, 8), Country("+886", "中国台湾", 9, 10),
        Country("+60", "马来西亚", 9, 10), Country("+65", "新加坡", 8, 8),
        Country("+62", "印度尼西亚", 10, 13), Country("+95", "缅甸", 9, 10),
        Country("+63", "菲律宾", 7, 10), Country("+84", "越南", 9, 10),
        Country("+855", "柬埔寨", 8, 9), Country("+81", "日本", 9, 11),
        Country("+82", "韩国", 8, 11), Country("+971", "阿拉伯联合酋长国", 9, 9),
    )

    fun country(code: String): Country = countries.firstOrNull { it.code == code.trim() }
        ?: invalid("暂不支持该国家或地区的手机号")

    fun normalize(countryCode: String, localNumber: String): String {
        val code = countryCode.trim().ifEmpty { "+86" }.let { if (it.startsWith('+')) it else "+$it" }
        val region = country(code)
        val local = localNumber.trim()
        if (local.length !in region.min..region.max || !local.all { it in '0'..'9' } ||
            local.length + code.length - 1 > 15 || code == "+86" && !local.matches(Regex("1[3-9][0-9]{9}"))) {
            invalid(if (code == "+86") "请输入正确的11位中国大陆手机号" else "请输入正确的${region.name}手机号")
        }
        return code + local
    }

    fun canonical(phone: String): String {
        val value = phone.trim()
        if (!value.startsWith('+')) return normalize("+86", value)
        val region = countries.sortedByDescending { it.code.length }.firstOrNull { value.startsWith(it.code) }
            ?: invalid("暂不支持该国家或地区的手机号")
        return normalize(region.code, value.removePrefix(region.code))
    }

    fun countryCode(phone: String): String {
        val value = canonical(phone)
        return countries.sortedByDescending { it.code.length }.first { value.startsWith(it.code) }.code
    }

    fun wire(phone: String): String {
        val value = canonical(phone)
        val code = countryCode(value)
        if (code == "+86") return value
        val local = value.removePrefix(code)
        val max = country(code).max
        val widths = when {
            max <= 10 -> listOf(3, 4, 3)
            max == 11 -> listOf(3, 4, 4)
            else -> List((max + (if (max % 4 == 0) 3 else 2)) / (if (max % 4 == 0) 4 else 3)) { if (max % 4 == 0) 4 else 3 }
        }
        var offset = 0
        val parts = widths.mapNotNull { width ->
            if (offset >= local.length) null else local.substring(offset, minOf(offset + width, local.length)).also { offset += it.length }
        }
        return code + parts.joinToString(" ")
    }

    fun mask(phone: String): String {
        val value = runCatching { canonical(phone) }.getOrNull() ?: return ""
        val code = countryCode(value)
        val local = value.removePrefix(code)
        if (code == "+86") return local.take(3) + "****" + local.takeLast(4)
        val keep = if (local.length > 8) 3 else 2
        return code + local.take(keep) + "****" + local.takeLast(2)
    }

    private fun invalid(message: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, message, code = "PHONE_INPUT"))
}
