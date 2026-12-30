plugins {
    id("com.android.library")
}
android {
    namespace = "org.chromium.chrome.browser.tv.torrent"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
    sourceSets.getByName("main").java.apply {
        // Compile the actual production torrent classes, plus a tiny compile-only contract shim.
        // Paths are relative to this module directory (torrent-engine/torrent-engine).
        setSrcDirs(listOf(
            "../../android/java/org/chromium/chrome/browser/tv/torrent",
            "src/main/java"
        ))
        include("**/*.java")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    api("com.frostwire:jlibtorrent-android:2.1.3.5@aar")
}
