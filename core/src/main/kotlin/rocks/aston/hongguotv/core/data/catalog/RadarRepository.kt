package rocks.aston.hongguotv.core.data.catalog

import java.io.File
import java.time.LocalDate
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi

private val radarImage = Regex("""property="og:image"\s+content="https://[\w.-]+\.(?:fqnovelpic|byteimg)\.com/novel-pic/([\w-]+)~""")

internal fun radarThumbnail(html: String, id: String): String? {
    if (!html.contains("""property="og:url" content="https://hongguoduanju.com/detail?series_id=$id""" + '"')) return null
    val image = radarImage.find(html)?.groupValues?.get(1) ?: return null
    return "https://p3-novel.byteimg.com/novel-pic/$image~tplv-shrink:120:0.image"
}

/** Independent sources retain their last validated values when one refresh fails. */
class RadarRepository(
    private val api:HongguoApi,
    private val cacheFile:File?=null,
    private val clock:()->Long=System::currentTimeMillis,
    private val bases:List<String> = listOf("https://ghfast.top/https://raw.githubusercontent.com/2252399314-cyber/hongguo-radar/main/data/derived","https://raw.githubusercontent.com/2252399314-cyber/hongguo-radar/main/data/derived"),
) {
    private val mutex=Mutex()
    private var loaded=false
    private var ranks:Map<RadarRankKind,RadarRankBucket> = emptyMap()
    private var growth:RadarGrowth?=null
    private var ranksAt:Long?=null
    private var growthAt:Long?=null
    private var ranksJson:JsonObject?=null
    private var growthJson:JsonObject?=null
    suspend fun cached(): RadarSnapshot? = withContext(Dispatchers.IO) {
        mutex.withLock {
            load()
            if (ranks.isEmpty() && growth == null) return@withLock null
            val now = clock()
            RadarSnapshot(ranks, growth, ranksAt?.let { now - it >= 60_000 } ?: true,
                growthAt?.let { now - it >= 60_000 } ?: true, ranksAt, growthAt)
        }
    }

    suspend fun snapshot(forceRefresh:Boolean=false):RadarSnapshot = withContext(Dispatchers.IO) {
        refresh(forceRefresh)
    }

    private suspend fun refresh(forceRefresh:Boolean):RadarSnapshot=mutex.withLock {
        load()
        val now=clock()
        if(!forceRefresh&&ranksAt!=null&&growthAt!=null&&now-ranksAt!!<60000&&now-growthAt!!<60000) return@withLock RadarSnapshot(ranks,growth,false,false,ranksAt,growthAt)
        val result=coroutineScope {
            val r=async { fetch("ranks_latest",::parseRadarRanks) };val g=async { fetch("growth_latest",::parseRadarGrowth) }
            r.await() to g.await()
        }
        result.first?.let { (raw,value)->ranksJson=raw;ranks=value;ranksAt=now }
        result.second?.let { (raw,value)->growthJson=raw;growth=value;growthAt=now }
        if(ranks.isEmpty()&&growth==null) throw AppException(AppFailure(FailureKind.NETWORK,"榜单雷达暂时无法获取，请稍后重试",retryable=true))
        if(result.first!=null||result.second!=null) save()
        RadarSnapshot(ranks,growth,result.first==null,result.second==null,ranksAt,growthAt)
    }
    private suspend fun <T> fetch(name:String,parse:(JsonObject)->T):Pair<JsonObject,T>? {
        for(base in bases) try { val json=api.publicJson("${base.trimEnd('/')}/$name.json");return json to parse(json) }
        catch(e:CancellationException) { throw e } catch(_:Exception) { }
        return null
    }
    private fun load() {
        if(loaded) return;loaded=true
        val file=cacheFile?:return
        runCatching {
            val raw=catalogJson.parseToJsonElement(file.readText()).obj()
            (raw["ranks"] as? JsonObject)?.let { runCatching { ranks=parseRadarRanks(it);ranksJson=it;ranksAt=raw.l("ranks_fetched_at_ms")?:runCatching { Instant.parse(raw.s("ranks_fetched_at")).toEpochMilli() }.getOrNull() } }
            (raw["growth"] as? JsonObject)?.let { runCatching { growth=parseRadarGrowth(it);growthJson=it;growthAt=raw.l("growth_fetched_at_ms")?:runCatching { Instant.parse(raw.s("growth_fetched_at")).toEpochMilli() }.getOrNull() } }
        }
    }
    private fun save() {
        val file=cacheFile?:return
        runCatching {
            file.parentFile?.mkdirs();val temp=File(file.parentFile,".${file.name}.tmp")
            val raw=buildJsonObject { ranksJson?.let { put("ranks",it) };growthJson?.let { put("growth",it) };ranksAt?.let { put("ranks_fetched_at_ms",it) };growthAt?.let { put("growth_fetched_at_ms",it) } }
            temp.outputStream().use { stream->stream.write(raw.toString().toByteArray());stream.flush();if(stream is java.io.FileOutputStream) stream.fd.sync() }
            if(!temp.renameTo(file)) temp.delete()
        }
    }
}
private fun validDate(value:String):Boolean=runCatching { LocalDate.parse(value) }.isSuccess
internal fun parseRadarRanks(raw:JsonObject):Map<RadarRankKind,RadarRankBucket> = RadarRankKind.entries.associateWith { kind->
    val bucket=raw.o(kind.name.lowercase());val date=bucket.s("rank_date");if(!validDate(date)) invalid("榜单日期无效")
    val items=bucket.a("items").mapNotNull { element->val row=element.obj();val id=row.s("id");val title=row.s("title").trim();if(!id.id()||title.isEmpty()) null else RadarRankItem(id,row.i("rank"),title,strings(row["status_tags"]).take(8),row.l("delta")?.toInt(),row.s("badge").ifEmpty { null },row.i("streak").takeIf { it>0 },row.i("best_rank").takeIf { it>0 }) }.distinctBy(RadarRankItem::seriesId).mapIndexed { index,item->if(item.rank<=0) item.copy(rank=index+1) else item }
    if(items.isEmpty()) invalid("榜单数据不完整")
    RadarRankBucket(date,bucket.s("prev_rank_date").ifEmpty { null },items)
}
internal fun parseRadarGrowth(raw:JsonObject):RadarGrowth {
    val date=raw.s("date");if(!validDate(date)) invalid("飙升榜日期无效")
    val items=raw.a("items").mapNotNull { element->val row=element.obj();val id=row.s("id");val title=row.s("title").trim();val kind=when(row.s("type")) { "real"->ContentKind.REAL;"ai"->ContentKind.AI;"comic"->ContentKind.COMIC;"unknown"->ContentKind.UNKNOWN;else->return@mapNotNull null }
        if(!id.id()||title.isEmpty()) null else RadarGrowthItem(id,title,kind,row.l("hot")?:0,row.l("fav")?:0,row.l("like")?:0,row.l("d_hot")?:0,row.l("d_fav")?:0,row.l("d_like")?:0,row.s("r_hot").toDoubleOrNull()?:0.0,row.i("gap"),strings(row["tags"]).take(8),row.s("score").toDoubleOrNull(),row.l("d7_hot"),row.l("d7_fav"))
    }.distinctBy(RadarGrowthItem::seriesId).sortedByDescending(RadarGrowthItem::deltaHeat)
    if(items.isEmpty()) invalid("飙升榜没有可用剧集")
    return RadarGrowth(date,raw.s("prev_date").ifEmpty { null },raw.i("gap"),items)
}
