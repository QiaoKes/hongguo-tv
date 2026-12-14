package rocks.aston.hongguotv.core.data.catalog

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.RadarRankKind
import rocks.aston.hongguotv.core.network.HongguoApi

class RadarCacheTest {
    @Test fun oldRfc3339CacheRemainsVisibleOfflineWithStaleFlags()=runBlocking {
        val dir=Files.createTempDirectory("hongguo-radar-test").toFile()
        try {
            val file=dir.resolve("radar-cache.json")
            val bucket=catalogJson.parseToJsonElement("""{"rank_date":"2026-12-06","items":[{"id":"1","rank":1,"title":"甲"}]}""")
            val cache=buildJsonObject {
                put("ranks",buildJsonObject { RadarRankKind.entries.forEach { put(it.name.lowercase(),bucket) } })
                put("ranks_fetched_at","2023-11-14T22:13:20Z")
                put("growth",catalogJson.parseToJsonElement("""{"date":"2026-12-06","items":[{"id":"2","title":"乙","type":"real","d_hot":5}]}"""))
                put("growth_fetched_at","2023-11-14T22:13:20Z")
            }
            file.writeText(cache.toString())
            val repository=RadarRepository(HongguoApi(),file,clock={1700000120000},bases=emptyList())
            val cached=repository.cached()
            val result=repository.snapshot()
            assertEquals(result, cached)
            assertEquals(4,result.ranks.size);assertEquals("2",result.growth!!.items.single().seriesId)
            assertTrue(result.ranksStale);assertTrue(result.growthStale);assertEquals(1700000000000L,result.ranksFetchedAtMs)
        } finally { dir.deleteRecursively() }
    }
}
