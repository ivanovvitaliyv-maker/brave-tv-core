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
        // This module lives at repo/torrent-engine/torrent-engine, so two parent levels
        // reach the repository root. Compile only the production backend's real dependencies.
        srcDir("../../android/java/org/chromium/chrome/browser/tv/torrent")
        srcDir("../../android/java/org/chromium/chrome/browser/tv")
        include("JlibtorrentTorrentEngine.java")
        include("ProtonVpnAppIntegration.java")
        include("TvTorrentStreamSource.java")
        include("TvStreamServer.java")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    api("com.frostwire:jlibtorrent-android:2.1.3.5@aar")
}
