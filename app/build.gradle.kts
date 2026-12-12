import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val releaseSigningVariables = listOf("ANDROID_KEYSTORE_FILE", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD")
val releaseSigningReady = releaseSigningVariables.all { !System.getenv(it).isNullOrBlank() }
val requestedSourceRevision = providers.environmentVariable("SOURCE_REVISION").orNull?.trim()
val gitCheckout = rootProject.file(".git").exists()
val archiveRevisionFile = rootProject.file("COMMIT.txt")
val archivedSourceRevision = if (!gitCheckout && archiveRevisionFile.isFile) archiveRevisionFile.readText().trim() else null
val sourceRevision = if (gitCheckout) {
    providers.exec { workingDir(rootProject.projectDir); commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText.get().trim()
} else {
    requestedSourceRevision ?: archivedSourceRevision
        ?: throw GradleException("Source archive requires COMMIT.txt or SOURCE_REVISION")
}
if (!sourceRevision.matches(Regex("[0-9a-f]{40}")) ||
    requestedSourceRevision != null && requestedSourceRevision != sourceRevision ||
    archivedSourceRevision != null && archivedSourceRevision != sourceRevision) {
    throw GradleException("Source revision must be a complete Git revision matching this checkout or archive")
}

android {
    namespace = "rocks.aston.hongguotv"
    compileSdk = 36
    defaultConfig {
        applicationId = "rocks.aston.hongguotv.mpv"
        minSdk = 34
        targetSdk = 35
        versionCode = 186
        versionName = "0.2.236"
        buildConfigField("String", "SOURCE_REVISION", "\"$sourceRevision\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    signingConfigs {
        create("release") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            if (releaseSigningReady) {
                storeFile = file(System.getenv("ANDROID_KEYSTORE_FILE"))
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-native-dev"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    sourceSets.getByName("main").jniLibs.srcDir(rootProject.file("native/mpv/staged/jniLibs"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

gradle.taskGraph.whenReady {
    if (allTasks.any { it.name.startsWith("validateSigning") && it.name.endsWith("Release") } && !releaseSigningReady) {
        throw GradleException("Release signing requires the existing four Android signing variables")
    }
}

val mpvNotices = layout.projectDirectory.file("src/main/assets/licenses/mpv-notices.txt")
tasks.named("preBuild") {
    doLast {
        check(mpvNotices.asFile.length() > 0) {
            "Missing MPV notices. Run python3 scripts/package_mpv_sources.py --out /tmp/hongguo-mpv-sources.zip"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":feature"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.core)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.tv.material)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
