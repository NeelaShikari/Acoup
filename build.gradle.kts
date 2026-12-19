plugins {
    id("com.android.application") version "8.8.2"
    id("org.jetbrains.kotlin.android") version "2.1.20"
}

android {
    namespace = "app.acoup"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.acoup"
        minSdk = 29
        targetSdk = 35
        versionCode = 6
        versionName = "0.6"
    }
    sourceSets["main"].apply {
        manifest.srcFile("AndroidManifest.xml")
        java.setSrcDirs(listOf("src"))
        res.setSrcDirs(listOf("res"))
    }
}





