import java.util.Properties

plugins { id("com.android.application") }

val assinatura = Properties().apply {
    rootProject.file("assinatura.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "br.ajudafamilia.painel"
    compileSdk = 37
    defaultConfig {
        applicationId = "br.ajudafamilia.painel"
        if (providers.gradleProperty("teste").isPresent) applicationIdSuffix = ".teste"
        minSdk = 24
        targetSdk = 36
        versionCode = 11
        versionName = "1.$versionCode"
        resValue("bool", "protegido", (!providers.gradleProperty("fotos").isPresent).toString())
    }
    buildFeatures { resValues = true }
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
    packaging { resources.excludes += setOf("org/bouncycastle/**", "META-INF/versions/**") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":comum"))
    implementation("org.bouncycastle:bcprov-jdk18on:1.82")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
