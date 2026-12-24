plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cerniera.dorso"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cerniera.dorso"
        minSdk = 31
        targetSdk = 36
        // Each GitHub build gets a higher number so it installs as an update; Play releases can override explicitly
        versionCode = (System.getenv("DORSO_VERSION_CODE") ?: System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = System.getenv("DORSO_VERSION_NAME") ?: ("1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0"))
    }

    buildFeatures {
        buildConfig = true
    }

    // Debug builds on CI keep the local update key when present; Play Store release builds use a
    // dedicated upload keystore supplied exclusively via CI secrets (never committed to Git).
    val signingPassword = System.getenv("CERNIERA_SIGNING_PASSWORD")
    val debugKeyFile = rootProject.file("signing/dorso-2026.p12")
    val playStoreFile = System.getenv("PLAY_UPLOAD_STORE_FILE")?.takeIf { it.isNotBlank() }?.let { file(it) }
    val playStorePassword = System.getenv("PLAY_UPLOAD_STORE_PASSWORD")
    val playKeyAlias = System.getenv("PLAY_UPLOAD_KEY_ALIAS")
    val playKeyPassword = System.getenv("PLAY_UPLOAD_KEY_PASSWORD")

    signingConfigs {
        if (!signingPassword.isNullOrBlank() && debugKeyFile.exists()) getByName("debug") {
            storeFile = debugKeyFile
            storeType = "pkcs12"
            storePassword = signingPassword
            keyAlias = "dorso"
            keyPassword = signingPassword
        }
        create("release") {
            if (playStoreFile != null && playStoreFile.exists() &&
                !playStorePassword.isNullOrBlank() && !playKeyAlias.isNullOrBlank() && !playKeyPassword.isNullOrBlank()
            ) {
                storeFile = playStoreFile
                storeType = if (playStoreFile.extension.equals("p12", true)) "pkcs12" else "jks"
                storePassword = playStorePassword
                keyAlias = playKeyAlias
                keyPassword = playKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val rel = signingConfigs.getByName("release")
            if (rel.storeFile != null) {
                signingConfig = rel
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation(project(":kit"))
    // Where the crease is: Jetpack WindowManager's FoldingFeature
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.window:window-java:1.3.0")
    implementation("androidx.core:core:1.13.1")
    // The clean text of a page: a Kotlin port of Mozilla's Readability, on jsoup
    implementation("net.dankito.readability4j:readability4j:1.0.8")
    implementation("org.jsoup:jsoup:1.18.3")
}

// Pagination's tests run on the JVM: gradle :app:testDebugUnitTest
dependencies {
    testImplementation("junit:junit:4.13.2")
}
