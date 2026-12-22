import java.util.Properties

plugins { id("com.android.application") }

val assinatura = Properties().apply {
    rootProject.file("assinatura.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "br.ajudafamilia"
    compileSdk = 37
    defaultConfig {
        applicationId = "br.ajudafamilia"
        minSdk = 24
        targetSdk = 36
        versionCode = 10
        versionName = "1.$versionCode"
    }
    signingConfigs {
        create("familia") {
            storeFile = rootProject.file(assinatura.getProperty("arquivo", "assinatura.jks"))
            storePassword = assinatura.getProperty("senha")
            keyAlias = "ajuda"
            keyPassword = assinatura.getProperty("senha")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("familia")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":comum"))
}
