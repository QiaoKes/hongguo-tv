package rocks.aston.hongguotv.core.data.migration

import android.content.Context
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.data.library.LibraryCodec
import rocks.aston.hongguotv.core.model.*

/** Existing files stay at their original paths; the marker records validation, never a reset. */
class LegacyDataMigration(
    private val context: Context,
    private val disk: AtomicJsonStore,
    private val validateRules: suspend () -> Set<String>,
    private val chromium: ChromiumPreferenceImporter = ChromiumPreferenceImporter(context),
) {
    suspend fun run(): MigrationReport {
        val marker = disk.read("native-migration.json") { buildJsonObject { put("version", 1); put("complete", false) } }
        if(marker.flag("complete")) return MigrationReport(true, marker.array("stores").mapNotNull { (it as? JsonPrimitive)?.content }.toSet())
        val imported = linkedSetOf<String>(); val warnings = mutableListOf<AppFailure>()
        val paths = withContext(Dispatchers.IO) { inventory(disk.directory) }
        paths.forEach { path ->
            try {
                val value = disk.read(path)
                validate(path, value)
                imported.add(path)
            } catch(error: AppException) { warnings.add(AppFailure(FailureKind.MIGRATION, "已有本地数据需要检查，原文件已保留", code = "LEGACY_STORE_INVALID", stage = kind(path))) }
        }
        imported.add("shared_prefs/playback.xml")
        try { imported.addAll(validateRules()) } catch(error: AppException) { warnings.add(error.failure.copy(kind = FailureKind.MIGRATION)) }
        val exported = chromium.export()
        if(!exported.complete) warnings.add(AppFailure(FailureKind.MIGRATION, "浏览器中的旧偏好尚未全部读取，请保留应用数据", code = "WEB_STORAGE_PENDING"))
        withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val countryKey = "hongguo.account.phoneCountryCode"; val recommendationKey = "hongguo.lastAutoRecommendationSeries"
            exported.values[countryKey]?.takeIf { Regex("\\+[0-9]{1,4}").matches(it) && countryKey !in exported.conflicts && !prefs.contains("phoneCountryCode") }?.let { editor.putString("phoneCountryCode", it) }
            exported.values[recommendationKey]?.takeIf { validId(it) && recommendationKey !in exported.conflicts && !prefs.contains("lastAutoRecommendationSeries") }?.let { editor.putString("lastAutoRecommendationSeries", it) }
            if((countryKey in exported.conflicts && !prefs.contains("phoneCountryCode")) || (recommendationKey in exported.conflicts && !prefs.contains("lastAutoRecommendationSeries"))) warnings.add(AppFailure(FailureKind.MIGRATION, "多个旧浏览器来源保存了不同偏好，原值已保留，等待确认当前偏好", code = "WEB_STORAGE_CONFLICT"))
            if(!editor.commit()) storageFailure("升级偏好未保存")
        }
        // Retain the exact allowlisted exported values for notification owner namespaces.
        // They are consumed as popup-seen flags, independently of persisted inbox read flags.
        disk.update("web-preferences.json") { previous -> previous.fields(*exported.values.filterKeys { it !in exported.conflicts }.map { (key, value) ->
            val merged = if(key.startsWith("hongguo-notification-seen:")) runCatching {
                val a = Json.parseToJsonElement(previous.text(key, "[]")) as JsonArray
                val b = Json.parseToJsonElement(value) as JsonArray
                JsonArray((a + b).distinct().takeLast(220)).toString()
            }.getOrDefault(value) else value
            key to JsonPrimitive(merged)
        }.toTypedArray()).fields("imported_origins" to JsonObject(previous.obj("imported_origins") + exported.byOrigin.mapValues { (_, values) -> JsonObject(values.mapValues { JsonPrimitive(it.value) }) })) }
        if(exported.originsRead > 0) imported.add("chromium/allowlisted-preferences")
        val complete = warnings.isEmpty()
        disk.write("native-migration.json", buildJsonObject {
            put("version", 1); put("complete", complete); put("stores", JsonArray(imported.map(::JsonPrimitive)))
            put("pending", JsonArray(warnings.map { JsonPrimitive(it.code ?: "MIGRATION_PENDING") }))
        })
        return MigrationReport(complete, imported, warnings)
    }

    private fun inventory(root: File): List<String> {
        val result = mutableListOf<String>()
        listOf("account.json", "library.json", "search-history.json", "phone-search.json").filterTo(result) { File(root, it).isFile }
        File(root, "accounts").listFiles()?.filter { it.isDirectory && validId(it.name) && it.name != "0" }?.forEach { account ->
            listOf("library.json", "notifications.json").forEach { name -> if(File(account, name).isFile) result.add("accounts/${account.name}/$name") }
        }
        File(root, "watch-statistics").listFiles()?.filter { it.isFile && Regex("[0-9a-f]{32}\\.json").matches(it.name) }?.forEach { result.add("watch-statistics/${it.name}") }
        return result.sorted()
    }
    private fun validate(path: String, value: JsonObject) {
        when(kind(path)) {
            "library" -> LibraryCodec.validate(value, if(path.startsWith("accounts/")) path.split('/')[1] else "")
            "statistics" -> {
                if(value.number("version") != 1L || value["days"] !is JsonObject || (value["revision"] != null && value["revision"] !is JsonPrimitive)) storageFailure()
                value.obj("days").forEach { (date, raw) ->
                    val day = raw as? JsonObject ?: storageFailure()
                    if(runCatching { LocalDate.parse(date).toString() == date }.getOrDefault(false).not() || day.number("ms") !in 0..86_400_000L) storageFailure()
                    listOf("types", "genres").forEach { key ->
                        if(day[key] != null && day[key] != JsonNull && day[key] !is JsonObject) storageFailure()
                        day.obj(key).values.forEach { if((it as? JsonPrimitive)?.longOrNull?.let { n -> n in 0..86_400_000L } != true) storageFailure() }
                    }
                }
            }
            "notifications" -> if(value.number("version") !in 0..1 || (value["items"] != null && value["items"] != JsonNull && value["items"] !is JsonArray)) storageFailure()
            "account" -> if(value.number("version") != 1L) storageFailure()
            "search" -> if(value["items"] !is JsonArray && value["items"] != JsonNull) storageFailure()
            "phone" -> if(!Regex("[0-9a-fA-F]{64}").matches(value.text("token")) || value.number("port") !in 1024..65535) storageFailure()
        }
    }
    private fun kind(path: String): String = when { path.endsWith("library.json") -> "library"; path.startsWith("watch-statistics/") -> "statistics"; path.endsWith("notifications.json") -> "notifications"; path == "account.json" -> "account"; path == "search-history.json" -> "search"; path == "phone-search.json" -> "phone"; else -> "unknown" }
}
