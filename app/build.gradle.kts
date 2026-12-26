plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Assinatura de release: lida de variáveis de ambiente (GitHub Actions secrets)
// ou de propriedades locais. Nunca versionada no repositório.
val releaseStoreFile: String? = System.getenv("BOOK_KEYSTORE_FILE") ?: (findProperty("BOOK_KEYSTORE_FILE") as String?)
val releaseStorePassword: String? = System.getenv("BOOK_KEYSTORE_PASSWORD") ?: (findProperty("BOOK_KEYSTORE_PASSWORD") as String?)
val releaseKeyAlias: String? = System.getenv("BOOK_KEY_ALIAS") ?: (findProperty("BOOK_KEY_ALIAS") as String?)
val releaseKeyPassword: String? = System.getenv("BOOK_KEY_PASSWORD") ?: (findProperty("BOOK_KEY_PASSWORD") as String?)
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() && file(releaseStoreFile!!).exists()

android {
    namespace = "com.pereiranord.book"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.pereiranord.book"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.7.0"

        buildConfigField("String", "UPDATE_REPO", "\"pereiranord/Book\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            // A versão publicada SEMPRE bloqueia print e gravação de tela.
            buildConfigField("boolean", "SCREENSHOTS_FOR_TESTS", "false")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Só para o teste de fumaça (gradle -Pbook.testScreenshots=true): permite tirar prints da
            // versão de teste. Desligado por padrão, e nunca existe na versão publicada.
            buildConfigField("boolean", "SCREENSHOTS_FOR_TESTS", (findProperty("book.testScreenshots") == "true").toString())
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Criptografia
    implementation("com.google.crypto.tink:tink-android:1.15.0")
    implementation("com.lambdapioneer.argon2kt:argon2kt:1.6.0")

    // ZIP (inclusive com senha AES/ZipCrypto), lido em fluxo
    implementation("net.lingala.zip4j:zip4j:2.11.5")

    // Mídia
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("me.saket.telephoto:zoomable-image-coil:0.14.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    // Câmera interna
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
