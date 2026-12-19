package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import rocks.aston.hongguotv.core.network.NetworkCrypto
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.data.catalog.preloadBody

class ProviderModelTest {
    // Providers cross real IO dispatchers; their timeout clocks must share real time.
    @Test fun `encrypted URL Go vector does not replace CENC content encryption`() {
        val vector=RuleJson.parse(javaClass.getResourceAsStream("/provider/playback-url-vector.json")!!.readBytes(),8192).jsonObject
        fun value(key:String)=vector.getValue(key).jsonPrimitive.content
        val model=buildJsonObject { put("key_seed",value("seed"));put("video_list",buildJsonArray { add(buildJsonObject { put("codec_type","h265");put("main_url",value("encoded"));put("vheight",1080) }) }) }
        val options=modelOptions(model);assertEquals(1,options.size);assertEquals(value("plain"),options.single().url);assertTrue(options.single().key.isEmpty())
        val row=model["video_list"]!!.jsonArray.single().jsonObject
        assertTrue(modelOptions(JsonObject(model+("video_list" to JsonArray(listOf(JsonObject(row+("encrypt" to JsonPrimitive(true)))))))).isEmpty())
    }

    @Test fun `one row keeps ordered distinct backup urls codec and key`() {
        val key="00112233445566778899aabbccddeeff"
        val model=buildJsonObject {
            put("video_duration",60)
            put("video_list",buildJsonArray {
                add(buildJsonObject { put("codec_type","bytevc2");put("main_url","https://media.example.test/broken.mp4");put("vheight",1080) })
                add(buildJsonObject { put("codec_type","bytevc1");put("main_url","https://media.example.test/main?a=%2f");put("backup_url","https://media.example.test/one");put("backup_url_1","https://media.example.test/one");put("backup_url_list",buildJsonArray { add("https://media.example.test/two");add("https://media.example.test/three") });put("spade_a",spade(key));put("vwidth",1920);put("vheight",1080);put("quality_desc","720p") })
            })
        }
        val option=modelOptions(model).single();assertEquals("bytevc1",option.codec);assertEquals("720P",option.quality);assertEquals(1920,option.width)
        assertEquals(listOf("https://media.example.test/one","https://media.example.test/two"),option.backupUrls)
        assertEquals("https://media.example.test/main?a=%2f",option.url);assertArrayEquals(NetworkCrypto.hex(key),option.key)
    }

    @Test fun `content key marker tags and structure reject invalid data`() {
        val key="00112233445566778899aabbccddeeff"
        assertArrayEquals(NetworkCrypto.hex(key),decodeProviderContentKey(spade(key)))
        for(value in listOf("not base64", "A".repeat(1025),spade(key,"app_v2"),spade(key,"web_v2"))) {
            try { decodeProviderContentKey(value);fail("invalid key accepted") }catch(_:IllegalArgumentException) { }
        }
    }

    @Test fun `codec fallback replaces only codec fields and preserves signed query bytes`() {
        val raw="https://api.fqnovel.com/model?Sig=a%2fb&dup=1&codec%5Ftype=2&dup=2&force_codec=bytevc2&empty="
        assertEquals("https://api.fqnovel.com/model?Sig=a%2fb&dup=1&dup=2&empty=&codec_type=0&force_codec=h264",fallbackCodecUrl(raw,"codec_type=0&force_codec=h264"))
    }

    @Test fun `directory request keeps passport headers and signs the exact plain body`() = runBlocking {
        val requests = mutableListOf<RuleHttpRequest>()
        val transport = RuleHttpTransport { request ->
            requests += request
            RuleHttpResponse(200, """{"code":"0","data":{}}""".toByteArray())
        }
        val body = preloadBody("1").toString().toByteArray()
        NativePlaybackProviders(transport, now = { 1_700_000_000_000L }).use { providers ->
            providers.mobileDirectory(preloadBody("1"))
        }
        val request = requests.single()
        val uri = URI(request.url)
        assertEquals("POST", request.method)
        assertEquals("/novel/player/multi_video_detail/preload/v1", uri.path)
        assertArrayEquals(body, request.body)
        assertEquals("application/json; charset=utf-8", request.headers["Content-Type"])
        assertEquals("application/json", request.headers["Accept"])
        assertEquals("6031190", request.headers["Passport-Sdk-Version"])
        assertEquals("8662", request.headers["X-SS-DP"])
        assertEquals("2", request.headers["Sdk-Version"])
        assertEquals("0", request.headers["X-XS-From-Web"])
        assertEquals("cn", request.headers["X-Tt-Store-Region"])
        assertEquals("did", request.headers["X-Tt-Store-Region-Src"])
        assertEquals(
            NetworkCrypto.hex(NetworkCrypto.hash("md5", body)).uppercase(java.util.Locale.ROOT),
            request.headers["X-SS-STUB"],
        )
        val query = URLDecoder.decode(uri.rawQuery, "UTF-8")
        assertTrue("query=$query", query.contains("_rticket="))
    }

    @Test fun `tab reuses only its anonymous identity and allowlisted registration cookies`()=runBlocking {
        val requests=mutableListOf<RuleHttpRequest>()
        val transport=RuleHttpTransport { request->
            synchronized(requests){requests+=request}
            if(request.url.contains("device_register")) RuleHttpResponse(200,"""{"device_id_str":"1234567890123456789","install_id_str":"9876543210123456789"}""".toByteArray(),mapOf("ttreq" to "anonymous","sessionid" to "private","odin_tt" to "private"))
            else RuleHttpResponse(200,"""{"data":{"video_model_data":{"123":{"video_model":{"video_list":[{"codec_type":"h264","main_url":"https://media.example.test/a","vheight":720}]}}}}}""".toByteArray())
        }
        NativePlaybackProviders(transport).use { providers->
            providers.tab(RuleRequest("123","default","1004"));providers.tab(RuleRequest("123","default","1004"))
        }
        assertEquals(3,requests.size);assertFalse(requests.first().headers.containsKey("Cookie"))
        for(request in requests.drop(1)) {
            assertEquals("install_id=9876543210123456789; ttreq=anonymous",request.headers["Cookie"])
            assertTrue(request.url.contains("device_id=1234567890123456789"));assertFalse(request.url.contains("private"));assertFalse(request.headers.keys.any { it.equals("Authorization",true) })
        }
    }

    @Test fun `empty mobile responses stop after bounded routes and reuse the client`() = runBlocking {
        var registrations = 0
        var reads = 0
        val transport = RuleHttpTransport { request ->
            if (request.url.contains("device_register")) {
                registrations++
                RuleHttpResponse(200, """{"device_id_str":"10$registrations","install_id_str":"222"}""".toByteArray())
            } else {
                reads++
                if (request.url.contains("device_id=101")) RuleHttpResponse(200, byteArrayOf())
                else RuleHttpResponse(200, envelope().toByteArray())
            }
        }
        NativePlaybackProviders(transport).use { providers ->
            repeat(2) { try { providers.mobile(RuleRequest("123", "default", "1004")); fail("empty model accepted") } catch (_: AppException) {} }
        }
        assertEquals(1, registrations)
        assertEquals(10, reads)
    }

    @Test fun `mobile recovery respects retry after and does not loop on persistent empties`() = runBlocking {
        for (throttled in listOf(true, false)) {
            var registrations = 0
            var reads = 0
            val transport = RuleHttpTransport { request ->
                if (request.url.contains("device_register")) {
                    registrations++
                    RuleHttpResponse(200, """{"device_id_str":"111","install_id_str":"222"}""".toByteArray())
                } else {
                    reads++
                    RuleHttpResponse(200, byteArrayOf(), retryAfter = throttled)
                }
            }
            NativePlaybackProviders(transport).use { providers ->
                repeat(2) {
                    try {
                        providers.mobile(RuleRequest("123", "default", "1004"))
                        fail("Empty response accepted")
                    } catch (e: rocks.aston.hongguotv.core.model.AppException) {
                        assertEquals(if (throttled) "VIDEO_MODEL_THROTTLED" else "VIDEO_MODEL_EMPTY", e.failure.code)
                    }
                }
            }
            assertEquals(1, registrations)
            assertEquals(if (throttled) 2 else 10, reads)
        }
    }

    @Test fun `mobile empty retries ordinary then MyDouyin profile on same identity`()=runBlocking {
        val requests=mutableListOf<RuleHttpRequest>()
        val transport=RuleHttpTransport { request->
            synchronized(requests){requests+=request}
            when {
                request.url.contains("device_register")->RuleHttpResponse(200,"""{"device_id_str":"111","install_id_str":"222"}""".toByteArray())
                request.method=="POST" && URLDecoder.decode(URI(request.url).rawQuery,"UTF-8").contains("channel=vivo_8662_64")->RuleHttpResponse(200,byteArrayOf())
                request.method=="POST" && URLDecoder.decode(URI(request.url).rawQuery,"UTF-8").contains("channel=xiaomi_8662_64")->RuleHttpResponse(200,envelope().toByteArray())
                else->RuleHttpResponse(200,byteArrayOf())
            }
        }
        NativePlaybackProviders(transport).use { assertEquals(1,it.mobile(RuleRequest("123","software","1003")).size) }
        assertEquals(4,requests.size)
        assertEquals(listOf("api5-normal-sinfonlineb.fqnovel.com","api5-normal-sinfonlinea.fqnovel.com","api5-normal-sinfonlineb.fqnovel.com"),requests.drop(1).map { URI(it.url).host })
        assertEquals(listOf("POST","POST","POST"),requests.drop(1).map { it.method })
        assertEquals("xiaomi_8662_64", URI(requests.last().url).rawQuery.substringAfter("channel=").substringBefore('&'))
        assertEquals("player", NetworkCrypto.gunzip(requests.last().body).toString(Charsets.UTF_8).substringAfter("dr_scene\":\"").substringBefore('"'))
        val body=NetworkCrypto.gunzip(requests[1].body).toString(Charsets.UTF_8)
        assertTrue(body.contains("\"1003\":[\"123\"]"))
        assertTrue(requests.drop(1).all { URLDecoder.decode(URI(it.url).rawQuery,"UTF-8").contains("device_id=111") })
    }

    @Test fun `mobile V5 keeps player route and scene`() = runBlocking {
        val requests = mutableListOf<RuleHttpRequest>()
        val transport = RuleHttpTransport { request ->
            requests += request
            if (request.url.contains("device_register")) {
                RuleHttpResponse(200, """{"device_id_str":"111","install_id_str":"222"}""".toByteArray())
            } else RuleHttpResponse(200, envelope().toByteArray())
        }
        NativePlaybackProviders(transport).use { providers ->
            providers.mobile(RuleRequest("123", "default", "1004"))
        }
        val model = requests.single { it.method == "POST" && !it.url.contains("device_register") }
        assertEquals("/novel/player/multi_video_model/player/v1", URI(model.url).path)
        assertEquals("player", NetworkCrypto.gunzip(model.body).toString(Charsets.UTF_8).substringAfter("dr_scene\":\"").substringBefore('"'))
    }

    @Test fun `whitespace HTTP 200 V5 response still reaches alternate host`() = runBlocking {
        val requests = mutableListOf<RuleHttpRequest>()
        val transport = RuleHttpTransport { request ->
            requests += request
            if (request.url.contains("device_register")) {
                RuleHttpResponse(200, """{"device_id_str":"111","install_id_str":"222"}""".toByteArray())
            } else if (URI(request.url).host == "api5-normal-sinfonlineb.fqnovel.com") {
                RuleHttpResponse(200, " \n".toByteArray())
            } else RuleHttpResponse(200, envelope().toByteArray())
        }
        NativePlaybackProviders(transport).use { providers ->
            assertEquals(1, providers.mobile(RuleRequest("123", "default", "1004")).size)
        }
        val model = requests.filter { it.method == "POST" && !it.url.contains("device_register") }
        assertEquals("api5-normal-sinfonlineb.fqnovel.com", URI(model[0].url).host)
        assertEquals("api5-normal-sinfonlinea.fqnovel.com", URI(model[1].url).host)
    }

    @Test fun `tab and V5 profiles register independently`() = runBlocking {
        var registrations = 0
        val transport = RuleHttpTransport { request ->
            if (request.url.contains("device_register")) {
                registrations++
                RuleHttpResponse(200, """{"device_id_str":"${100 + registrations}","install_id_str":"222"}""".toByteArray())
            } else RuleHttpResponse(200, envelope().toByteArray())
        }
        NativePlaybackProviders(transport).use { providers ->
            providers.tab(RuleRequest("123", "default", "1004"))
            providers.mobile(RuleRequest("123", "default", "1004"))
        }
        assertEquals(2, registrations)
    }

    @Test fun `mobile reuses existing tab identity for official MyDouyin recovery`() = runBlocking {
        val requests = mutableListOf<RuleHttpRequest>()
        var registrations = 0
        val transport = RuleHttpTransport { request ->
            requests += request
            if (request.url.contains("device_register")) {
                registrations++
                RuleHttpResponse(200, """{"device_id_str":"${100 + registrations}","install_id_str":"222"}""".toByteArray())
            } else {
                if (request.method == "GET") return@RuleHttpTransport RuleHttpResponse(200, """{"data":{"video_model_data":{"123":{"video_model":{"video_list":[{"codec_type":"h264","main_url":"https://media.example.test/a","vheight":720}]}}}}}""".toByteArray())
                val query = URLDecoder.decode(URI(request.url).rawQuery.orEmpty(), "UTF-8")
                val device = query.substringAfter("device_id=", "").substringBefore('&')
                val xiaomi = query.contains("channel=xiaomi_8662_64")
                if (device == "101" && xiaomi) RuleHttpResponse(200, envelope().toByteArray())
                else RuleHttpResponse(200, byteArrayOf())
            }
        }
        NativePlaybackProviders(transport).use { providers ->
            providers.tab(RuleRequest("123", "default", "1004"))
            assertEquals(1, registrations)
            assertEquals(1, providers.mobile(RuleRequest("123", "default", "1004")).size)
        }
        assertEquals(2, registrations)
        val modelRequests = requests.filterNot { it.url.contains("device_register") }
        assertEquals(6, modelRequests.size)
        assertTrue(modelRequests.any { val query = URLDecoder.decode(URI(it.url).rawQuery.orEmpty(), "UTF-8"); query.contains("device_id=101") && query.contains("channel=xiaomi_8662_64") })
    }

    @Test fun `canceled identity waiter leaves registration available for a second caller`()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);val started=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>();var count=0
        val identity=ProviderIdentity(scope,{count++;started.complete(Unit);proceed.await();ProviderDevice(rocks.aston.hongguotv.core.model.PassportDevice("111","222","c","u","o",0),"")},{0})
        try {
            val first=async { identity.get() };started.await();val second=async { identity.get() };first.cancelAndJoin();proceed.complete(Unit)
            assertEquals("111",second.await().passport.deviceId);assertEquals(1,count)
        }finally { scope.cancel() }
    }

    @Test fun `legacy group has two fresh identities with at most two hosts each`()=runBlocking {
        val requests=mutableListOf<RuleHttpRequest>();var registrations=0;var models=0
        val transport=RuleHttpTransport { request->
            requests+=request
            if(request.url.contains("device_register")) { registrations++;RuleHttpResponse(200,"""{"device_id_str":"${100+registrations}","install_id_str":"${200+registrations}"}""".toByteArray()) }
            else { models++;if(models<4)RuleHttpResponse(200,byteArrayOf()) else RuleHttpResponse(200,envelope().toByteArray()) }
        }
        NativePlaybackProviders(transport).use { assertEquals(1, it.registeredLegacy(RuleRequest("123","default","1004")).size) }
        assertEquals(2,registrations);assertEquals(4,models)
        val modelRequests=requests.filter { !it.url.contains("device_register") }
        assertEquals(listOf("101","101","102","102"),modelRequests.map { URI(it.url).rawQuery.substringAfter("device_id=").substringBefore('&') })
        assertEquals(listOf("api5-normal-sinfonlineb.fqnovel.com","api5-normal-hl.fqnovel.com","api5-normal-sinfonlineb.fqnovel.com","api5-normal-hl.fqnovel.com"),modelRequests.map { URI(it.url).host })
        assertTrue(modelRequests.all { !it.headers.containsKey("Content-Encoding") && !it.headers.containsKey("Cookie") })
        assertEquals(listOf(null,"close",null,"close"),modelRequests.map { it.headers["Connection"] })
    }

    @Test fun `single empty response stops without refreshing identity`()=runBlocking {
        val requests=mutableListOf<RuleHttpRequest>();var registrations=0;var models=0
        val transport=RuleHttpTransport { request->
            synchronized(requests){requests+=request}
            if(request.url.contains("device_register")) { registrations++;RuleHttpResponse(200,"""{"device_id_str":"${100+registrations}","install_id_str":"${200+registrations}"}""".toByteArray()) }
            else { models++;if(models==1)RuleHttpResponse(200,byteArrayOf()) else RuleHttpResponse(200,envelope().toByteArray()) }
        }
        NativePlaybackProviders(transport).use { try { it.registeredSingle(RuleRequest("123","default","1004")); fail("empty model accepted") } catch (_: AppException) {} }
        assertEquals(1,registrations);assertEquals(1,models)
        val registered=requests.filter { it.url.contains("device_register") }
        assertTrue(registered.all { it.url.contains("/service/2/device_register/") && !it.headers.containsKey("Cookie") })
        val modelRequests=requests.filter { !it.url.contains("device_register") }
        assertTrue(modelRequests.all { it.url.contains("/novel/player/video_model/v1/") && it.headers.containsKey("X-Argus") && !it.headers.containsKey("X-Medusa") })
    }

    @Test fun `healthy inline model never fetches fallback and ByteVC2 tries bounded variants`()=runBlocking {
        val urls=mutableListOf<String>()
        val transport=RuleHttpTransport { request->
            urls+=request.url
            val data=when { request.url.endsWith("codec_type=1")->model("h264","different");request.url.endsWith("codec_type=0&force_codec=h264")->model("h264","123");else->model("bytevc2","123") }
            RuleHttpResponse(200,"""{"video_info":{"data":$data}}""".toByteArray())
        }
        NativePlaybackProviders(transport).use { providers->
            val healthy=RuleJson.parse(envelope("h264",true).toByteArray(),4096).jsonObject
            providers.options(healthy,RuleRequest("123","default","1004"),"multi_video_model");assertTrue(urls.isEmpty())
            val broken=RuleJson.parse(envelope("bytevc2",true).toByteArray(),4096).jsonObject
            assertEquals("h264",providers.options(broken,RuleRequest("123","default","1004"),"multi_video_model").single().codec)
        }
        assertEquals(listOf("https://api.fqnovel.com/fallback?sig=a%2fb&dup=1&dup=2","https://api.fqnovel.com/fallback?sig=a%2fb&dup=1&dup=2&codec_type=1","https://api.fqnovel.com/fallback?sig=a%2fb&dup=1&dup=2&codec_type=0&force_codec=h264"),urls)
    }

    @Test fun `fallback redirects cannot send a signed request outside trusted domains`()=runBlocking {
        val urls=mutableListOf<String>()
        val transport=RuleHttpTransport { request->urls+=request.url;RuleHttpResponse(302,byteArrayOf(),location="https://untrusted.example/fallback") }
        NativePlaybackProviders(transport).use { providers->
            val root=buildJsonObject {
                put("data",buildJsonObject {
                    put("123",buildJsonObject {
                        put("video_model",buildJsonObject { put("fallback_api","https://api.fqnovel.com/fallback") })
                    })
                })
            }
            try { providers.options(root,RuleRequest("123","default","1004"),"multi_video_model");fail() }
            catch(error:rocks.aston.hongguotv.core.model.AppException) { assertEquals("FALLBACK_API_URL",error.failure.code) }
        }
        assertEquals(listOf("https://api.fqnovel.com/fallback"),urls)
    }

    private fun model(codec:String,id:String="123",fallback:Boolean=false):String = """{"video_id":"$id","video_duration":60,"video_list":[{"codec_type":"$codec","main_url":"https://media.example.test/a","vheight":720}]${if(fallback) ",\"fallback_api\":\"https://api.fqnovel.com/fallback?sig=a%2fb&dup=1&dup=2\"" else ""}}"""
    private fun envelope(codec:String="h264",fallback:Boolean=false):String="""{"data":{"123":{"video_model":${model(codec,fallback=fallback)}}}}"""

    private fun spade(key:String,tag:String="test"):String {
        val decoded=("0"+key).toByteArray();val raw=ByteArray(decoded.size+tag.length+1);val previous=intArrayOf(250,85)
        for(i in decoded.indices) { val current=((decoded[i].toInt() and 255)+21+Integer.bitCount(i)) xor previous[i%2];raw[i+1]=current.toByte();previous[i%2]=current and 255 }
        raw[0]=((tag.length+48) xor (raw[1].toInt() and 255) xor (raw[2].toInt() and 255)).toByte()
        val seed=raw[raw.size-tag.length-2].toInt() xor raw[raw.size-tag.length-1].toInt()
        tag.toByteArray().forEachIndexed { index,value->raw[raw.size-tag.length+index]=(value.toInt() xor seed).toByte() }
        return Base64.getEncoder().encodeToString(raw)
    }
}
