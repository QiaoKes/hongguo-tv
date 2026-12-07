package rocks.aston.hongguotv.core.data.library

import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*

class LibraryStoreTest {
    private val drama = Drama("7351234567890123456", "原有短剧", intro = "保留信息", episodeCount = 100)
    @Test fun legacySecondsDoNotLoseOneMillisecondThroughBinaryFloatingPoint() {
        val entry = LibraryCodec.entry(Json.parseToJsonElement("""{"drama":{"series_id":"7351234567890123456","title":"原有短剧"},"position":1.001,"duration":60.001}""").jsonObject)
        assertEquals(1001L, entry.positionMs); assertEquals(60001L, entry.durationMs)
    }
    @Test fun legacyCloudDurationsAboveOneDayLoadWithoutRewriting() = runTest {
        val root = Files.createTempDirectory("library-legacy-duration").toFile()
        try {
            val context = RequestContext("7123456789012345678", 1)
            val source = """{
                "version":1,"owner_id":"7123456789012345678","unknown_root":{"retained":true},
                "entries":[
                    {"drama":{"series_id":"7351234567890123456","title":"原有短剧"},"position":1.001,"duration":155277.551,"unknown_entry":"retained"},
                    {"drama":{"series_id":"7351234567890123457","title":"另一部短剧"},"position":2.002,"duration":247284.526}
                ],
                "cloud":{"sequence":1,"unknown_cloud":true,"pending":[
                    {"sequence":"1","kind":"progress","series_id":"7351234567890123457","entry":{"drama":{"series_id":"7351234567890123457","title":"另一部短剧"},"position":2.002,"duration":247284.526,"unknown_pending":"retained"}}
                ]}
            }""".trimIndent().toByteArray()
            val file = root.resolve(libraryPath(context.ownerId)).also { it.parentFile.mkdirs(); it.writeBytes(source) }
            val store = LibraryStore(AtomicJsonStore(root), { context })

            store.prepareOwner(context.ownerId)
            val entries = store.entries(context)
            assertEquals(listOf(155277551L, 247284526L), entries.map { it.durationMs })
            assertEquals(listOf(1001L, 2002L), entries.map { it.positionMs })
            val pending = store.read(context).obj("cloud").array("pending").single().jsonObject.obj("entry")
            assertEquals(247284526L, LibraryCodec.entry(pending).durationMs)
            assertArrayEquals(source, file.readBytes())
        } finally { root.deleteRecursively() }
    }
    @Test fun offlineProgressFavoriteAndOutboxSurviveRestartWithoutTruncation() = runTest {
        val root = Files.createTempDirectory("library-store").toFile()
        try {
            val context = RequestContext("7123456789012345678", 1); val disk = AtomicJsonStore(root); val store = LibraryStore(disk, { context }, { 2000 })
            store.saveProgress(context, PlaybackProgress(drama, 5, "7351234567890123457", 12345, 65432, false, 1000))
            store.favorite(context, drama, true)
            store.saveProgress(context, PlaybackProgress(drama, 5, "7351234567890123457", 23456, 65432, false, 1500))
            val reopened = LibraryStore(AtomicJsonStore(root), { context })
            val entry = reopened.entries(context).single()
            assertEquals(23456L, entry.positionMs); assertEquals(65432L, entry.durationMs); assertEquals(2000L, entry.favoriteAtMs)
            val saved = disk.read(libraryPath(context.ownerId)); assertEquals(23.456, saved.array("entries").first().jsonObject.decimal("position"), 0.00000001)
            assertEquals(2, saved.obj("cloud").array("pending").size)
            assertEquals("3", saved.obj("cloud").text("sequence"))
        } finally { root.deleteRecursively() }
    }
    @Test fun ownerSwitchRejectsCommitAndGuestImportKeepsTimestampAndMemberships() = runTest {
        val root = Files.createTempDirectory("library-owner").toFile()
        try {
            var context = RequestContext("", 0); val disk = AtomicJsonStore(root); val store = LibraryStore(disk, { context }, { 9000 })
            store.saveProgress(context, PlaybackProgress(drama, 3, "7351234567890123457", 10001, 60000, false, 1234))
            store.favorite(context, drama, true)
            context = RequestContext("7123456789012345678", 1)
            store.favorite(context, drama, true)
            assertEquals(1, store.guestHistoryAvailability(context).available)
            assertEquals(1, store.importGuestHistory(context).imported)
            val value = store.entries(context).single(); assertEquals(1234L, value.lastPlayedAtMs); assertEquals(9000L, value.favoriteAtMs)
            assertEquals(0, store.guestHistoryAvailability(context).available)
            assertEquals(1234L, LibraryCodec.entries(disk.read("library.json")).single().lastPlayedAtMs)
            val stale = context; context = RequestContext("", 2)
            try { store.favorite(stale, drama, false); fail("stale owner must not commit") } catch(error: AppException) { assertEquals(FailureKind.SESSION_CHANGED, error.failure.kind) }
            assertEquals(9000L, LibraryCodec.entries(disk.read(libraryPath(stale.ownerId))).single().favoriteAtMs)
        } finally { root.deleteRecursively() }
    }
    @Test fun newerRemoteProgressDropsOnlyStaleProgressAndLikesStaySeparate() = runTest {
        val root = Files.createTempDirectory("library-merge").toFile()
        try {
            val context = RequestContext("7123456789012345678", 1); val disk = AtomicJsonStore(root); val store = LibraryStore(disk, { context }, { 2000 })
            store.saveProgress(context, PlaybackProgress(drama, 2, "7351234567890123457", 1000, 60000, false, 1000)); store.favorite(context, drama, true)
            store.confirmedLike(context, drama, "7351234567890123457", 2, true)
            store.mergeCloud(context, listOf(LibraryEntry(drama, 3, "7351234567890123458", 2000, 70000, lastPlayedAtMs = 3000)))
            val entry = store.entries(context).single(); assertEquals(3, entry.episode); assertEquals(2000L, entry.favoriteAtMs); assertEquals(1, entry.likedVideos.size)
            assertEquals(listOf("favorite"), disk.read(libraryPath(context.ownerId)).obj("cloud").array("pending").map { it.jsonObject.text("kind") })
            store.remove(context, LibraryKind.HISTORY, setOf(drama.seriesId))
            store.mergeCloud(context, listOf(LibraryEntry(drama, 4, "7351234567890123459", lastPlayedAtMs = 4000)))
            assertEquals(0L, store.entries(context).single().lastPlayedAtMs)
        } finally { root.deleteRecursively() }
    }

    @Test fun largeLibraryAndUnsignedSequenceKeepAllRowsAndExactPrecision() = runTest {
        val root = Files.createTempDirectory("library-large").toFile()
        try {
            val context = RequestContext("7123456789012345678", 1); val disk = AtomicJsonStore(root)
            val rows = (1..2101).map { index -> LibraryCodec.encode(LibraryEntry(Drama("${7_351_234_567_890_000_000L + index}", "剧集$index"), lastPlayedAtMs = index.toLong())) }
            disk.write(libraryPath(context.ownerId), buildJsonObject { put("version", 1); put("owner_id", context.ownerId); put("entries", JsonArray(rows)); put("cloud", buildJsonObject { put("sequence", JsonPrimitive("18446744073709550000".toBigDecimal())) }) })
            val store = LibraryStore(disk, { context }, { 1000 })
            store.favorite(context, drama, true)
            val reopened = store.entries(context)
            assertEquals(2102, reopened.size)
            assertEquals("18446744073709550001", disk.read(libraryPath(context.ownerId)).obj("cloud").text("sequence"))
        } finally { root.deleteRecursively() }
    }

    @Test fun fullOutboxRejectsWholeMutationWithoutPublishingFavorite() = runTest {
        val root = Files.createTempDirectory("library-full-outbox").toFile()
        try {
            val context = RequestContext("7123456789012345678", 1); val disk = AtomicJsonStore(root)
            val pending = (1..2000).map { index -> buildJsonObject { put("sequence", index); put("kind", "progress"); put("series_id", "${100000 + index}"); put("entry", LibraryCodec.encode(LibraryEntry(Drama("${100000 + index}", "剧集$index")))) } }
            disk.write(libraryPath(context.ownerId), LibraryCodec.empty(context.ownerId).fields("cloud" to buildJsonObject { put("sequence", 2000); put("pending", JsonArray(pending)) }))
            val store = LibraryStore(disk, { context })
            try { store.favorite(context, drama, true); fail("full queue must reject transaction") } catch(error: AppException) { assertEquals(FailureKind.INVALID_INPUT, error.failure.kind) }
            assertTrue(store.entries(context).isEmpty())
            assertEquals("2000", disk.read(libraryPath(context.ownerId)).obj("cloud").text("sequence"))
        } finally { root.deleteRecursively() }
    }
}
