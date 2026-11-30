import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Gasoek One is an OFL font. Fetch the exact upstream blob at build time, not
// at app runtime. Gradle reuses the generated resource on subsequent builds.
abstract class PrepareGasoekFont : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val url = "https://raw.githubusercontent.com/JAMO-TYPEFACE/Gasoek/f6b875c95ad933c5f937c2494ae2337f5aef2694/Fonts/ttf/GasoekOne-Regular.ttf"
        val expectedSize = 1061372
        val expectedGitBlob = "115f65e6e05995f4ed51e77fa9e22aa7f528be14"
        val connection = URI.create(url).toURL().openConnection().apply {
            connectTimeout = 30000
            readTimeout = 30000
        }
        val bytes = connection.getInputStream().use { it.readNBytes(expectedSize + 1) }
        check(bytes.size == expectedSize) { "Gasoek font size does not match pinned source" }
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
        val actual = digest.digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        check(actual == expectedGitBlob) { "Gasoek font does not match pinned Git blob" }
        val target = outputDirectory.file("font/gasoek_one.ttf").get().asFile
        target.parentFile.mkdirs()
        target.writeBytes(bytes)
    }
}

val prepareGasoekFont = tasks.register<PrepareGasoekFont>("prepareGasoekFont") {
    outputDirectory.set(layout.buildDirectory.dir("generated/gasoek/res"))
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(prepareGasoekFont, PrepareGasoekFont::outputDirectory)
    }
}

// Both distribution channels enable FCM when a real Firebase config is supplied.
val pushConfigured = file("google-services.json").isFile
val pushDiagnostic = providers.environmentVariable("LOCKET_FCM_DIAGNOSTIC").orNull == "true"
if (pushConfigured) apply(plugin = "com.google.gms.google-services")

android {
    sourceSets.named("main") {
        kotlin.directories += if (pushConfigured) "src/pushDev/kotlin" else "src/pushDisabled/kotlin"
    }
    namespace = "com.locket.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.locket.app"
        manifestPlaceholders["locketFcmEnabled"] = pushConfigured.toString()
        buildConfigField("boolean", "FCM_DIAGNOSTIC", pushDiagnostic.toString())
        minSdk = 26
        targetSdk = 34
        val buildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        versionCode = buildNumber
        val suffix = if (providers.environmentVariable("LOCKET_CHANNEL").orNull == "release") "R" else "dev"
        versionName = "1.0.$buildNumber$suffix"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += setOf("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt")
        }
    }
}

dependencies {
    // Keep the legacy registration-token API for compatibility with the observed callable.
    if (pushConfigured) {
        implementation("com.google.firebase:firebase-messaging:25.0.2")
        // FCM transitively resolves a legacy Fragment; Activity Result lint requires >= 1.3.
        implementation("androidx.fragment:fragment:1.8.9")
    }
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")

    implementation("androidx.compose.foundation:foundation")

    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.animation:animation")
    implementation("dev.shayxo.liquidglass:liquidglass:1.0.0")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.emoji2:emoji2-emojipicker:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // CameraX
    val cameraxVersion = "1.6.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("androidx.camera:camera-video:$cameraxVersion")
    implementation("androidx.camera:camera-extensions:$cameraxVersion")
    // CameraX exposes ListenableFuture in its public APIs. Provide the actual
    // class on both compile and runtime classpaths (not the empty conflict marker).
    implementation("com.google.guava:guava:33.8.0-android")

    // Coil for Compose image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Network & JSON
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.tukaani:xz:1.10")
    implementation("com.google.code.gson:gson:2.15.0")
    // Authenticated Firestore Listen (existing REST session; no second sign-in).
    implementation("com.google.api.grpc:grpc-google-cloud-firestore-v1:3.44.0")
    implementation("io.grpc:grpc-okhttp:1.81.0")
    val media3Version = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("androidx.media3:media3-datasource:$media3Version")
    implementation("androidx.media3:media3-database:$media3Version")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    // QR that cho link moi (ZXing core — chi core, khong them lib thua)
    implementation("com.google.zxing:core:3.5.4")

    // Secure Storage
    implementation("androidx.security:security-crypto:1.1.0")

    // Room: cache that (SQLite) cho moments/ban be/tro chuyen,
    // thay SharedPreferences JSON lam nguon hien thi chinh
    val roomVersion = "2.8.5"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    providers.environmentVariable("LOCKET_BENCHMARK_LIBRARY").orNull?.let {
        systemProperty("java.library.path", it)
    }
}
