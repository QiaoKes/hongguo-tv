package rocks.aston.hongguotv.core.data.account

import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.network.*

/** Requests terminate at a local fixture server; these tests never send real SMS. */
class AccountProtocolWireTest {
    @Test fun smsAndUpSmsKeepExactPassportFieldsAndXorGrouping() = runBlocking {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setBody("""{"message":"success","data":{}}""")) }
            val client = SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'), clock = { 1_800_000_000_000 })
            val protocol = HongguoAccountProtocol(HongguoApi(client))
            val session = PassportSession("7000000000000000001", "7000000000000000002", registered = true)
            protocol.sendCode(session, "+85251234567")
            val sent = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("/passport/mobile/send_code/v1/", sent.requestUrl!!.encodedPath)
            val fields = form(sent.body.readUtf8())
            assertEquals(setOf("mobile", "account_sdk_source", "passport_support_flow", "mix_mode", "auto_read", "unbind_exist", "type"), fields.keys)
            assertEquals(xor("+852512 3456 7"), fields["mobile"])
            assertEquals(xor("24"), fields["type"])
            assertEquals("captcha,verify", fields["passport_support_flow"])
            protocol.smsLogin(session, "+8613800000000", "001234", "fixture-ticket")
            val login = form(server.takeRequest(3, TimeUnit.SECONDS)!!.body.readUtf8())
            assertEquals(xor("001234"), login["code"])
            assertEquals("1", login["passport_mfa_retry_tag"])
            assertEquals(xor("fixture-ticket"), login["sms_code_key"])
            protocol.verifyMfa(session, "+8613800000000", MfaSecret("fixture-encrypted", "fixture-key", "fixture-log", "10690000", "fixture"))
            val verified = server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("/passport/upsms/verify/", verified.requestUrl!!.encodedPath)
            val mfa = form(verified.body.readUtf8())
            assertEquals(13, mfa.size)
            assertEquals("", mfa["verify_ticket"])
            assertEquals("ato", mfa["verify_reason"])
            assertEquals("sms_login", mfa["verify_scene"])
            assertEquals("1.1.31", mfa["new_authn_sdk_version"])
            val biz = Json.parseToJsonElement(mfa["biz_params"]!!).jsonObject
            assertEquals(setOf("passport_mfa_retry_tag", "sms_code_key"), biz.keys)
            assertEquals("fixture-key", biz["sms_code_key"]!!.jsonPrimitive.content)
        }
    }

    private fun form(body: String) = body.split('&').associate { item ->
        val pair = item.split('=', limit = 2)
        URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair[1], "UTF-8")
    }
    private fun xor(value: String) = value.toByteArray().joinToString("") { "%02x".format((it.toInt() xor 5) and 255) }
}
