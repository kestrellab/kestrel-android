import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// The signing key is never in the repository: CI writes it from its secrets (docs/PLAN.md).
val signingKey: String? = System.getenv("KESTREL_SIGNING_KEY")

android {
    namespace = "com.samgoldsteinm.kestrellab"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.samgoldsteinm.kestrellab"
        minSdk = 29
        targetSdk = 36
        versionCode = (System.getenv("KESTREL_BUILD") ?: "1").toInt()
        versionName = "0.1.0"
        // The CI run's number, which is also the release tag's ("v0.1.0-build114"): the update check compares it. Empty in a build made anywhere else.
        buildConfigField("String", "BUILD_NUMBER", "\"${System.getenv("KESTREL_BUILD").orEmpty().filter { it.isDigit() }}\"")
        // SteamGridDB's login for wide art, from CI's secrets. Without it covers are enlarged instead.
        buildConfigField("String", "STEAMGRIDDB_KEY", "\"${System.getenv("STEAMGRIDDB_KEY").orEmpty().filter { it.isLetterOrDigit() }}\"")
        // Dropbox's app key for Cloud Sync, from CI's DROPBOX_APP_KEY secret: public by design for a sign-in with PKCE, and the
        // iPhone's, so both reach the same app folder. Without it Dropbox says it isn't set up. Its sign-in comes back to
        // db-<key>://2/token, as on the iPhone.
        val dropbox = System.getenv("DROPBOX_APP_KEY").orEmpty().filter { it.isLetterOrDigit() }
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropbox\"")
        manifestPlaceholders["dropboxScheme"] = "db-" + dropbox.ifEmpty { "unset" }
        // ScreenScraper's login for this program, for finding manuals. In base64, because a password may hold any sign.
        for ((field, secret) in listOf("SCREENSCRAPER_ID" to "SCREENSCRAPER_DEV_ID", "SCREENSCRAPER_PASSWORD" to "SCREENSCRAPER_DEV_PASSWORD"))
            buildConfigField("String", field, "\"${Base64.getEncoder().encodeToString(System.getenv(secret).orEmpty().toByteArray())}\"")
        // Every core's pinned revision, for online play's build names (docs/online-cores.md, section 1).
        val revisions = rootDir.resolve("cores").listFiles { file -> file.name.endsWith(".sh") }.orEmpty().sortedBy { it.name }
            .flatMap { it.readLines() }.mapNotNull { Regex("""^\s*([a-z0-9_]+)\)\s.*rev=([0-9a-f]{8})""").find(it)?.destructured?.let { (core, rev) -> "$core=$rev" } }
        buildConfigField("String", "CORE_REVISIONS", "\"${revisions.joinToString(",")}\"")
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    signingConfigs {
        if (signingKey != null) create("release") {
            storeFile = file(signingKey)
            storeType = "PKCS12"
            storePassword = System.getenv("KESTREL_SIGNING_PASSWORD")
            keyAlias = "kestrel"
            keyPassword = System.getenv("KESTREL_SIGNING_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // The self-test build: installs beside the real app and adds the test hooks in src/debug.
        // It is shrunk and optimised as the release is, so that what is tested is what people install.
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

// docs/whats-new.md, which is also each release's notes, goes into the app as assets/whats-new.md for the What's New page.
abstract class WhatsNewAsset : DefaultTask() {
    @get:InputFile abstract val notes: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty
    @TaskAction fun copy() {
        val folder = output.get().asFile.apply { mkdirs() }
        notes.get().asFile.copyTo(File(folder, "whats-new.md"), overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<WhatsNewAsset>("whatsNewAsset" + variant.name.replaceFirstChar { it.uppercase() }) {
            notes.set(rootProject.layout.projectDirectory.file("docs/whats-new.md"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, WhatsNewAsset::output)
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.zxing:core:3.5.3")
    // 7z, tar, gzip, bzip2 and xz archives (library/Archives.kt): pure Java, Apache-2.0; XZ for Java is 0BSD.
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.10")
    testImplementation("junit:junit:4.13.2")
}
