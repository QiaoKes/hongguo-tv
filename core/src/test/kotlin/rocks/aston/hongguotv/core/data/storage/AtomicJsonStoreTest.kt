package rocks.aston.hongguotv.core.data.storage

import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.AppException

class AtomicJsonStoreTest {
    @Test fun independentlyConstructedWritersSerializeAndDiskFailureKeepsPriorValue() = runTest {
        val root = Files.createTempDirectory("atomic-json-test").toFile()
        try {
            val a = AtomicJsonStore(root); val b = AtomicJsonStore(root)
            (1..40).map { n -> async { (if(n % 2 == 0) a else b).update("count.json") { it.fields("count" to JsonPrimitive(it.number("count") + 1)) } } }.awaitAll()
            assertEquals(40L, a.read("count.json").number("count"))
            val broken = AtomicJsonStore(root, beforeReplace = { throw IOException("injected disk failure") })
            try { broken.write("count.json", buildJsonObject { put("count", 99) }); fail("must reject failed commit") } catch (_: AppException) { }
            assertEquals(40L, a.read("count.json").number("count"))
            assertTrue(root.listFiles()!!.none { it.name.endsWith(".tmp") })
        } finally { root.deleteRecursively() }
    }
    @Test fun malformedAndEscapingPathsNeverOverwriteOriginalData() = runTest {
        val root = Files.createTempDirectory("atomic-json-corrupt").toFile()
        try {
            val store = AtomicJsonStore(root); val file = root.resolve("library.json"); file.writeText("{broken")
            try { store.update("library.json") { JsonObject(emptyMap()) }; fail("corruption must surface") } catch (_: AppException) { }
            assertEquals("{broken", file.readText())
            for(path in listOf("../escaped.json", "/tmp/escape.json", "a/../escape.json", "a\\b.json")) {
                try { store.write(path, JsonObject(emptyMap())); fail("must confine $path") } catch (_: AppException) { }
            }
        } finally { root.deleteRecursively() }
    }
}
