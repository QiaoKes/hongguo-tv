package rocks.aston.hongguotv.feature.settings.platform

import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.AppRelease
import java.net.URI

/** Derived from the existing Android updater; one policy guards manifest, download and installer. */
object NativeUpdatePolicy {
    const val PACKAGE = "rocks.aston.hongguotv.mpv"
    const val REPOSITORY = "aston314/hongguo-tv-releases"
    const val MANIFEST = "https://raw.githubusercontent.com/$REPOSITORY/main/update-mpv.json"
    const val MAX_APK_BYTES = 100L * 1024 * 1024
    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private val proxies = listOf("https://gh-proxy.com/", "https://v4.gh-proxy.org/", "https://gh-proxy.org/", "https://ghfast.top/")
    fun sources(origin: String): List<String> = proxies.map { it + origin } + origin
    fun automaticCheckDue(now: Long, last: Long) = last <= 0 || last > now || now - last >= CHECK_INTERVAL_MS
    fun parse(bytes: ByteArray, installedPackage: String, installedCode: Long, installedName: String, sdk: Int): AppRelease {
        require(bytes.isNotEmpty() && bytes.size <= 65536) { "版本信息大小无效" }
        val json = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        fun string(key: String) = json[key]?.jsonPrimitive?.contentOrNull ?: error("版本信息不完整")
        fun number(key: String) = json[key]?.jsonPrimitive?.longOrNull ?: error("版本信息不完整")
        require(number("schema") == 1L && string("variant") == "mpv" && string("package_name") == PACKAGE && installedPackage == PACKAGE) { "更新包与当前应用版本类型不匹配" }
        val name = string("version_name")
        val code = number("version_code")
        val minSdk = number("min_sdk")
        val size = number("size")
        val sha = string("sha256").lowercase()
        val url = string("download_url")
        require(code >= installedCode && (code != installedCode || name == installedName)) { "更新信息尚未刷新或版本不一致" }
        require(code > 0 && Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][A-Za-z0-9.-]+)?").matches(name) && minSdk in 34L..sdk.toLong() && size in 1..MAX_APK_BYTES && Regex("[a-f0-9]{64}").matches(sha)) { "版本信息不完整或不匹配" }
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com" && uri.rawUserInfo == null && uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null && uri.rawPath == "/$REPOSITORY/releases/download/v$name/hongguo-tv-mpv-$name.apk") { "安装包地址不是红果短剧公开发行文件" }
        val notes = json["release_notes"]?.jsonPrimitive?.contentOrNull.orEmpty()
        require(notes.length <= 16000) { "版本说明过长" }
        val certificate = json["certificate_sha256"]?.jsonPrimitive?.contentOrNull?.lowercase()
        require(certificate == null || Regex("[a-f0-9]{64}").matches(certificate)) { "更新签名信息无效" }
        return AppRelease(name, code, "mpv", url, sha, size, notes, certificate)
    }
    fun matchingArchive(installedPackage: String, installedCode: Long, archivePackage: String, archiveCode: Long, archiveName: String?, expected: AppRelease, installedSigners: Set<String>, archiveSigners: Set<String>): Boolean =
        installedPackage == PACKAGE && archivePackage == installedPackage && archiveCode > installedCode && archiveCode == expected.versionCode && archiveName == expected.versionName && installedSigners.isNotEmpty() && installedSigners == archiveSigners && (expected.certificateSha256 == null || expected.certificateSha256 in archiveSigners)
}
