plugins {
    id("com.android.library")
}

android {
    sourceSets.getByName("main").java.setSrcDirs(listOf("../../android/java/org/chromium/chrome/browser/tv"))
    sourceSets.getByName("main").java.include("TvMagnetUri.java", "torrent/TorrentStreamEngine.java")
    namespace = "org.chromium.chrome.browser.tv.torrent"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // One AAR supplies the Java wrappers, Android JNI libraries and keep rules.
    api("com.frostwire:jlibtorrent-android:2.1.3.5@aar")
}
