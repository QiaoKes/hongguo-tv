// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RuleSandboxTest {
    private val buffer get() = File("src/main/assets/rules/vendor/buffer.js").readBytes()
    private val wire = """{"options":[{"URL":"https://cdn.example/a","Key":"AQID","Codec":"h264","Quality":"720P"}]}"""
    private fun script(top: String = "", body: String = "return Promise.resolve(${RuleJson.quote(wire)});") = """
        (function(){ $top
          return {metadata:function(){return {name:'hongguo-playback-resolver',version:'test',protocol:1,native_sm3:true};},
            selfTest:function(){return 4;},resolve:function(text){$body}};
        })()
    """.trimIndent().toByteArray()
    private suspend fun engine(script: ByteArray, transport: RuleHttpTransport = RuleHttpTransport { error("network forbidden") }) = RhinoRuleRuntime.create(buffer, script, "test", "[]".toByteArray(), transport)

    @Test fun swallowedValidationHttpStillRejectsCandidate() = runBlocking {
        var attemptedTransport = false
        try {
            engine(script("try{__resolverHost.http('GET','https://api.fqnovel.com/v1/',{},Buffer.alloc(0));}catch(e){}"), RuleHttpTransport { attemptedTransport = true; RuleHttpResponse(200, byteArrayOf()) })
            fail("candidate escaped validation")
        } catch (_: RuleFault) {}
        assertFalse(attemptedTransport)
    }

    @Test fun promiseResultAndOptionalZeroMetadataPreserveWireAbi() = runBlocking {
        val runtime = engine(script())
        try {
            val option = runtime.resolve(RuleRequest("123", "default", "1004")).single()
            assertArrayEquals(byteArrayOf(1,2,3), option.key); assertEquals(0, option.width); assertEquals(0L, option.durationSeconds)
            assertEquals("true", runtime.evaluateForTest("Object.keys(__resolverHost).sort().join(',') === 'cipher,gunzip,gzip,hash,http,random'"))
        } finally { runtime.close() }
    }

    @Test fun swallowedHostViolationAndRequestBudgetCannotProduceSuccess() = runBlocking {
        val oversize = engine(script(body = "try{__resolverHost.random(4097);}catch(e){} return ${RuleJson.quote(wire)};"))
        try { try { oversize.resolve(RuleRequest("123", "default", "1004")); fail("host violation swallowed") } catch (error: RuleFault) { assertEquals(RuleFaultKind.ABI, error.kind) } } finally { oversize.close() }
        var calls = 0
        val budget = engine(script(body = "for(var i=0;i<25;i++){try{__resolverHost.http('GET','https://api.fqnovel.com/v1/',{},Buffer.alloc(0));}catch(e){}} return ${RuleJson.quote(wire)};"), RuleHttpTransport { calls++; RuleHttpResponse(200, byteArrayOf()) })
        try { try { budget.resolve(RuleRequest("123", "default", "1004")); fail("request budget swallowed") } catch (error: RuleFault) { assertEquals(RuleFaultKind.ABI, error.kind) }; assertEquals(24, calls) } finally { budget.close() }
    }

    @Test fun upstreamTimeoutRemainsTypedAndDoesNotBecomeExecutionFault() = runBlocking {
        val body = "try{__resolverHost.http('GET','https://api.fqnovel.com/v1/',{},Buffer.alloc(0));}catch(e){return JSON.stringify({error_code:e.code,error_stage:e.stage});}return ${RuleJson.quote(wire)};"
        val runtime = engine(script(body = body), RuleHttpTransport { throw java.net.SocketTimeoutException() })
        try { try { runtime.resolve(RuleRequest("123", "default", "1004")); fail("upstream failure swallowed") } catch (error: RuleFault) { assertEquals(RuleFaultKind.UPSTREAM, error.kind); assertEquals("UPSTREAM_TIMEOUT", error.code); assertEquals(rocks.aston.hongguotv.core.model.FailureKind.TIMEOUT, error.toAppException().failure.kind) } } finally { runtime.close() }
    }
}
