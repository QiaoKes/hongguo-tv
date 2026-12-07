package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class ProviderSequenceTest {
    private val request=ResolveRequest(RequestContext("",1),"123",seriesId="999")
    private fun option(name:String)=listOf(RuleOption("https://media.example.test/$name.mp4",emptyList(),byteArrayOf(),"h264",1280,720,"720P",60))
    private fun noModel():Nothing=throw providerFailure("VIDEO_MODEL_MISSING","multi_video_model")
    private fun mediaFailure()=AppFailure(FailureKind.DECRYPTION,"MEDIA_DECRYPT_FAILED",code="MEDIA_DECRYPT_FAILED",stage="media_decrypt")

    @Test fun `media failure visits each variant once in retained order`()=runTest {
        val calls=mutableListOf<String>()
        fun source(name:String):suspend(RuleRequest)->List<RuleOption> = { calls+=name;option(name) }
        val sources=ProviderSources(source("repair"),source("profile"),source("tab"),source("v5"),source("legacy"),source("registered"),source("single"))
        val sequence=NativePlaybackResolver(sources).openSequence(request)
        repeat(7) { index->val found=sequence.next(if(index==0)null else mediaFailure());assertTrue(found.single().mainUrl.contains(calls.last())) }
        assertEquals(listOf("repair","profile","tab","v5","legacy","registered","single"),calls)
        assertFailure { sequence.next(mediaFailure()) }
        assertEquals(7,calls.size)
    }

    @Test fun `optional runtime error and quality mismatch retain native chain`()=runTest {
        val calls=mutableListOf<String>()
        val sources=ProviderSources(repair={throw IllegalStateException("sensitive runtime content")},profile={calls+="profile";option("profile")},tab={calls+="tab";option("tab")},mobile={noModel()},legacy={noModel()},registeredSingle={noModel()},legacySingle={noModel()})
        val sequence=NativePlaybackResolver(sources).openSequence(request)
        assertTrue(sequence.next().single().mainUrl.contains("profile"))
        val quality=AppFailure(FailureKind.INVALID_DATA,"unavailable",code="VIDEO_MODEL_NO_QUALITY",stage="source_select")
        assertTrue(sequence.next(quality).single().mainUrl.contains("tab"))
        assertFailure { sequence.next(quality) }
        assertEquals(listOf("profile","tab"),calls)
    }

    @Test fun `business cache TLS and canceled work never advance provider`()=runTest {
        for(failure in listOf(AppFailure(FailureKind.CACHE,"storage",code="MEDIA_DOWNLOAD_FAILED"),AppFailure(FailureKind.TLS,"tls",code="MEDIA_DOWNLOAD_FAILED"),AppFailure(FailureKind.BUSINESS,"denied",code="MEDIA_DOWNLOAD_HTTP"))) {
            var later=0
            val resolver=NativePlaybackResolver(ProviderSources(tab={option("tab")},mobile={later++;option("mobile")},legacy={noModel()},registeredSingle={noModel()},legacySingle={noModel()}))
            val sequence=resolver.openSequence(request);sequence.next();assertFailure { sequence.next(failure) };assertEquals(0,later)
        }
        val calls=mutableListOf<String>()
        val resolver=NativePlaybackResolver(ProviderSources(tab={calls+="tab";throw CancellationException("canceled")},mobile={calls+="mobile";option("mobile")},legacy={noModel()},registeredSingle={noModel()},legacySingle={noModel()}))
        try { resolver.openSequence(request).next();fail() }catch(_:CancellationException) { }
        assertEquals(listOf("tab"),calls)
    }

    @Test fun `models do not train memory before bytes are prepared`()=runTest {
        val memory=ProviderSourceMemory();var mode=0;val calls=mutableListOf<String>()
        val sources=ProviderSources(tab={calls+="tab";if(mode==0)noModel() else option("tab")},mobile={noModel()},legacy={noModel()},registeredSingle={calls+="single";option("single")},legacySingle={noModel()})
        val resolver=NativePlaybackResolver(sources,memory)
        resolver.openSequence(request).use { it.next() }
        mode=1;calls.clear();resolver.openSequence(request).use { it.next() };assertEquals(listOf("tab"),calls)
        mode=0;resolver.openSequence(request).use { it.next();it.markPrepared() }
        mode=1;calls.clear();resolver.openSequence(request).use { it.next() };assertEquals(listOf("single"),calls)
    }

    @Test fun `only resolving time consumes cumulative budget`()=runTest {
        var now=0L;var calls=0
        val sources=ProviderSources(repair={now+=8_000_000_000;emptyList()},profile={now+=3_000_000_000;emptyList()},tab={calls++;now+=8_000_000_000;option("tab")},mobile={calls++;now+=8_000_000_000;option("mobile")},legacy={calls++;now+=3_000_000_000;noModel()},registeredSingle={calls++;option("single")},legacySingle={noModel()})
        val sequence=NativePlaybackResolver(sources,nanoTime={now}).openSequence(request)
        sequence.next();now+=99_000_000_000 // bytes download time is outside a resolver call
        sequence.next(mediaFailure());assertFailure { sequence.next(mediaFailure()) }
        assertEquals(3,calls)
    }

    @Test fun `source memory ignores older jobs expires and bounds entries`() {
        var now=0L;val memory=ProviderSourceMemory{now}
        val old=memory.plan("series");val newer=memory.plan("series")
        newer.observe(SourceProvider.SINGLE,true);old.observe(SourceProvider.MULTI,true);old.observe(SourceProvider.SINGLE,false)
        assertEquals(SourceProvider.SINGLE,memory.plan("series").order[0])
        val newest=memory.plan("series");newest.observe(SourceProvider.SINGLE,false);newer.observe(SourceProvider.SINGLE,true)
        assertEquals(SourceProvider.TAB,memory.plan("series").order[0])
        memory.plan("series").observe(SourceProvider.MULTI,true);now=1_800_000
        assertEquals(SourceProvider.TAB,memory.plan("series").order[0])
        repeat(140){memory.plan("key$it").observe(SourceProvider.SINGLE,true)}
        assertEquals(SourceProvider.TAB,memory.plan("key0").order[0]);assertEquals(SourceProvider.SINGLE,memory.plan("key139").order[0])
    }

    private suspend fun assertFailure(block:suspend()->Unit) { try { block();fail("expected typed failure") }catch(_:AppException) { } }
}
