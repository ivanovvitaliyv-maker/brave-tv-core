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
        // This module lives at repo/torrent-engine/torrent-engine. Use one common source root
        // so include patterns are anchored to the real package paths and cannot pull in the
        // rest of Brave's TV browser UI (which depends on the full Chromium build graph).
        srcDir("../../android/java")
        include("org/chromium/chrome/browser/tv/torrent/JlibtorrentTorrentEngine.java")
        include("org/chromium/chrome/browser/tv/torrent/ProtonVpnAppIntegration.java")
        include("org/chromium/chrome/browser/tv/torrent/TvTorrentStreamSource.java")
        include("org/chromium/chrome/browser/tv/TvStreamServer.java")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    api("com.frostwire:jlibtorrent-android:2.1.3.5@aar")
}
