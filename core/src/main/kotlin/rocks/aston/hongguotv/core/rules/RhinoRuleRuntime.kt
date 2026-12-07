// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.mozilla.javascript.*
import org.mozilla.javascript.Function
import org.mozilla.javascript.typedarrays.NativeUint8Array
import rocks.aston.hongguotv.core.network.NetworkCrypto
import java.net.URI
import kotlin.coroutines.coroutineContext

/** Only byte primitives cross this boundary. No Java wrappers, shell globals or native signer. */
internal class RhinoRuleRuntime private constructor(
    private val bufferSource: String,
    private val transport: RuleHttpTransport,
    private val operationTimeoutMs: Long,
) : RuleRuntime {
    private val gate = Mutex()
    private var closed = false
    private var deadlineNanos = Long.MAX_VALUE
    private var job: Job? = null
    private var requests = 0
    private var validation = true
    private var attemptedValidationHttp = false
    private var hostViolation = false
    private lateinit var scope: Scriptable
    private lateinit var api: Scriptable
    private lateinit var invoke: Function

    private class Terminated : Error()
    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().also {
            it.languageVersion = Context.VERSION_ECMASCRIPT
            it.setInterpretedMode(true)
            it.maximumInterpreterStackDepth = 256
            it.instructionObserverThreshold = 1000
            it.setClassShutter { false }
        }
        override fun observeInstructionCount(context: Context, instructionCount: Int) { checkActive() }
    }

    private fun checkActive() {
        if (job?.isActive == false || System.nanoTime() > deadlineNanos) throw Terminated()
    }

    private suspend fun <T> run(timeoutMs: Long = operationTimeoutMs, block: (Context) -> T): T = withContext(Dispatchers.IO) {
        gate.withLock {
            check(!closed) { "resolver_closed" }
            coroutineContext.ensureActive()
            job = coroutineContext[Job]
            deadlineNanos = System.nanoTime() + timeoutMs * 1_000_000
            requests = 0; hostViolation = false
            try {
                factory.call { context ->
                    val result = block(context)
                    checkActive()
                    if (hostViolation) throw RuleFault(RuleFaultKind.ABI, "RESOLVER_HOST_REJECTED")
                    result
                }
            } catch (_: Terminated) {
                coroutineContext.ensureActive()
                throw RuleFault(RuleFaultKind.UPSTREAM, "UPSTREAM_TIMEOUT")
            } catch (e: CancellationException) { throw e }
            catch (e: RuleFault) { throw e }
            catch (_: Exception) { throw RuleFault(RuleFaultKind.EXECUTION, "RESOLVER_SCRIPT_FAILED") }
            finally { job = null; deadlineNanos = Long.MAX_VALUE }
        }
    }

    private suspend fun initialize(script: ByteArray, version: String, vectors: ByteArray) {
        require(script.isNotEmpty() && script.size <= RuleLimits.SCRIPT)
        require(script.toString(Charsets.UTF_8).toByteArray().contentEquals(script))
        run(INITIALIZATION_TIMEOUT_MS) { c ->
            scope = c.initSafeStandardObjects()
            c.evaluateString(scope, bufferSource, "buffer.js", 1, null)
            c.evaluateString(scope, "var Buffer=buffer.Buffer;delete buffer;", "buffer-bootstrap", 1, null)
            val host = c.newObject(scope)
            listOf("hash", "cipher", "random", "gzip", "gunzip", "http").forEach { name ->
                val fn = object : BaseFunction(scope, ScriptableObject.getFunctionPrototype(scope)) {
                    override fun call(context: Context, scope: Scriptable, thisObj: Scriptable, args: Array<out Any>): Any = primitive(context, name, args)
                }
                ScriptableObject.defineProperty(host, name, fn, ScriptableObject.READONLY or ScriptableObject.PERMANENT)
            }
            ScriptableObject.defineProperty(scope, "__resolverHost", host, ScriptableObject.READONLY or ScriptableObject.PERMANENT)
            api = c.evaluateString(scope, script.toString(Charsets.UTF_8), "resolver.js", 1, null) as? Scriptable ?: throw RuleFault(RuleFaultKind.ABI, "RESOLVER_API_MISSING")
            require(ScriptableObject.getProperty(api, "resolve") is Function)
            invoke = c.evaluateString(scope, "(function(api,name,args){var b={done:false};var v=api[name].apply(api,args);if(v&&typeof v.then==='function'){v.then(function(x){b.done=true;b.value=x;},function(){b.done=true;b.failed=true;});}else{b.done=true;b.value=v;}return b;})", "invoke", 1, null) as Function
            val metadata = call(c, "metadata", emptyArray()) as? Scriptable ?: error("metadata_required")
            require(Context.toString(ScriptableObject.getProperty(metadata, "name")) == "hongguo-playback-resolver")
            require(Context.toString(ScriptableObject.getProperty(metadata, "version")) == version)
            require(Context.toNumber(ScriptableObject.getProperty(metadata, "protocol")) == 1.0)
            require(Context.toBoolean(ScriptableObject.getProperty(metadata, "native_sm3")))
            val count = Context.toNumber(call(c, "selfTest", arrayOf(vectors.toString(Charsets.UTF_8))))
            require(count == 4.0 && !attemptedValidationHttp) { "resolver_selftest_failed" }
            validation = false
        }
    }

    private fun call(c: Context, name: String, args: Array<Any>): Any? {
        val box = invoke.call(c, scope, scope, arrayOf(api, name, c.newArray(scope, args))) as Scriptable
        c.processMicrotasks(); checkActive()
        require(ScriptableObject.getProperty(box, "done") == true && ScriptableObject.getProperty(box, "failed") != true) { "unfinished_resolver_job" }
        return ScriptableObject.getProperty(box, "value")
    }

    override suspend fun resolve(request: RuleRequest): List<RuleOption> {
        val input = request.json()
        return run { c ->
            val result = call(c, "resolve", arrayOf(input))
            require(result is CharSequence) { "resolver_result_type" }
            decodeRuleOptions(result.toString())
        }
    }

    /** Same sandbox route as production; used only by byte/JSON/watchdog regression tests. */
    internal suspend fun evaluateForTest(source: String, timeoutMs: Long = 1000): String = run(timeoutMs) { c ->
        ScriptableObject.putProperty(scope, "__testAPI", api)
        Context.toString(c.evaluateString(scope, source, "regression-test", 1, null))
    }

    private fun primitive(c: Context, name: String, args: Array<out Any>): Any {
        checkActive()
        try {
            return when (name) {
                "hash" -> {
                    val algorithm = Context.toString(args[0]); require(algorithm in setOf("sm3", "md5", "sha256", "sha512"))
                    buffer(c, NetworkCrypto.hash(algorithm, bytes(args[1])))
                }
                "cipher" -> {
                    val algorithm = Context.toString(args[0]); require(algorithm in setOf("aes-128-ctr", "aes-128-cbc"))
                    buffer(c, NetworkCrypto.cipher(algorithm, bytes(args[1]), bytes(args[2]), bytes(args[3]), Context.toBoolean(args[4]), algorithm != "aes-128-ctr" && Context.toBoolean(args[5])))
                }
                "random" -> buffer(c, NetworkCrypto.random(integer(args[0], 0, 4096)))
                "gzip" -> buffer(c, NetworkCrypto.gzip(bytes(args[0]), if (args.size > 1) integer(args[1], -2, 9) else -1))
                "gunzip" -> buffer(c, NetworkCrypto.gunzip(bytes(args[0]), RuleLimits.HTTP_BODY))
                "http" -> http(c, args)
                else -> error("primitive_rejected")
            }
        } catch (e: Terminated) { throw e }
        catch (e: CancellationException) { throw Terminated() }
        catch (e: RuleFault) {
            if (e.kind in setOf(RuleFaultKind.ABI, RuleFaultKind.VALIDATION)) hostViolation = true
            val error = c.newObject(scope, "Error", arrayOf(e.code))
            ScriptableObject.putProperty(error, "code", e.code); ScriptableObject.putProperty(error, "stage", e.stage)
            throw JavaScriptException(error, "host", 1)
        } catch (_: Exception) {
            hostViolation = true
            throw Context.reportRuntimeError("resolver_host_rejected")
        }
    }

    private fun integer(value: Any, min: Int, max: Int): Int { val n = Context.toNumber(value); require(n.isFinite() && n % 1.0 == 0.0 && n >= min && n <= max); return n.toInt() }
    private fun bytes(value: Any): ByteArray {
        val array = value as? NativeUint8Array ?: error("buffer_required")
        require(array.byteLength <= RuleLimits.HTTP_BODY)
        return array.buffer.buffer.copyOfRange(array.byteOffset, array.byteOffset + array.byteLength)
    }
    private fun buffer(c: Context, bytes: ByteArray): Any {
        require(bytes.size <= RuleLimits.HTTP_BODY)
        val array = c.newObject(scope, "Uint8Array", arrayOf(bytes.size)) as NativeUint8Array
        bytes.copyInto(array.buffer.buffer)
        val constructor = ScriptableObject.getProperty(scope, "Buffer") as Scriptable
        return (ScriptableObject.getProperty(constructor, "from") as Function).call(c, scope, constructor, arrayOf(array.buffer, 0, bytes.size))
    }

    private fun http(c: Context, args: Array<out Any>): Any {
        if (validation) { attemptedValidationHttp = true; throw RuleFault(RuleFaultKind.VALIDATION, "VALIDATION_HTTP_DISABLED") }
        require(++requests <= RuleLimits.HTTP_REQUESTS)
        val method = Context.toString(args[0]); val url = Context.toString(args[1])
        require(method in setOf("GET", "POST") && validRuleHttpUrl(url))
        val objectHeaders = args[2] as? Scriptable ?: error("headers_required")
        require(objectHeaders.ids.size <= 32)
        val headers = linkedMapOf<String, String>()
        objectHeaders.ids.forEach { id ->
            val name = id.toString(); val value = Context.toString(ScriptableObject.getProperty(objectHeaders, name))
            require(name.isNotEmpty() && name.none { it == '\r' || it == '\n' } && value.toByteArray().size <= 4096 && value.none { it == '\r' || it == '\n' })
            require(name.lowercase() !in setOf("authorization", "set-cookie"))
            if (name.equals("cookie", true)) {
                require(URI(url).path.endsWith("/v1/"))
                value.split(';').forEach { cookie -> val parts = cookie.trim().split('=', limit = 2); require(parts.size == 2 && parts[0] in ruleCookieNames && parts[1].toByteArray().size <= 1024) }
            }
            headers[name] = value
        }
        val body = bytes(args[3]); require(body.size <= RuleLimits.REQUEST)
        val requested = if (args.size > 4 && args[4] !== Undefined.instance) integer(args[4], 1, 8000).toLong() else 8000L
        val remaining = ((deadlineNanos - System.nanoTime()) / 1_000_000).coerceAtLeast(1)
        val currentJob = job
        val response = try { transport.execute(RuleHttpRequest(method, url, headers, body, minOf(requested, remaining)) { currentJob?.isActive == false || System.nanoTime() > deadlineNanos }) }
        catch (e: CancellationException) { throw e }
        catch (e: RuleFault) { throw e }
        catch (_: java.net.SocketTimeoutException) { throw RuleFault(RuleFaultKind.UPSTREAM, "UPSTREAM_TIMEOUT", "http") }
        catch (_: javax.net.ssl.SSLException) { throw RuleFault(RuleFaultKind.UPSTREAM, "UPSTREAM_TLS", "http") }
        catch (_: Exception) { throw RuleFault(RuleFaultKind.UPSTREAM, "UPSTREAM_NETWORK", "http") }
        checkActive(); require(response.body.size <= RuleLimits.HTTP_BODY)
        return c.newObject(scope).also { result ->
            ScriptableObject.putProperty(result, "status", response.status)
            ScriptableObject.putProperty(result, "body", buffer(c, response.body))
            ScriptableObject.putProperty(result, "retry_after", response.retryAfter)
            ScriptableObject.putProperty(result, "location", response.location.takeIf { it.toByteArray().size <= 8192 }.orEmpty())
            val cookies = c.newObject(scope)
            response.cookies.filter { it.key in ruleCookieNames && it.value.toByteArray().size <= 1024 }.forEach { (key, value) -> ScriptableObject.putProperty(cookies, key, value) }
            ScriptableObject.putProperty(result, "cookies", cookies)
        }
    }

    override fun close() { closed = true }

    companion object {
        const val INITIALIZATION_TIMEOUT_MS = 15_000L

        suspend fun create(bufferSource: ByteArray, script: ByteArray, version: String, vectors: ByteArray, transport: RuleHttpTransport, operationTimeoutMs: Long = 30_000): RhinoRuleRuntime {
            val runtime = RhinoRuleRuntime(bufferSource.toString(Charsets.UTF_8), transport, operationTimeoutMs)
            try { runtime.initialize(script, version, vectors); return runtime } catch (e: Throwable) { runtime.close(); throw e }
        }
    }
}
