import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val sqliteVersion = "3.55.0.0"
val androidNatives: Configuration by configurations.creating { isTransitive = false }
val jniDir = layout.buildDirectory.dir("generated/sqliteJni")

// The sqlite-jdbc Android libraries ship inside a jar; unpack them into ABI folders.
val unpackSqlite by tasks.registering(Sync::class) {
    val abis = mapOf("aarch64" to "arm64-v8a", "arm" to "armeabi-v7a", "x86_64" to "x86_64", "x86" to "x86")
    from({ zipTree(androidNatives.singleFile) }) {
        include("org/sqlite/native/Linux-Android/**/*.so")
        eachFile {
            val abi = abis.getValue(relativePath.segments[relativePath.segments.size - 2])
            relativePath = RelativePath(true, abi, name)
        }
        includeEmptyDirs = false
    }
    into(jniDir)
}

android {
    namespace = "com.sqltip.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.sqltip.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 9
        versionName = "1.4.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Signing is opt-in: SQLTIP_KEYSTORE_PROPERTIES names a properties file kept outside the repository.
    val signing = System.getenv("SQLTIP_KEYSTORE_PROPERTIES")?.takeIf { it.isNotBlank() }?.let { path ->
        val file = File(path)
        val props = Properties().apply { file.inputStream().use { load(it) } }
        fun value(key: String) = requireNotNull(props.getProperty(key)) { "$key is missing from the keystore properties file" }
        signingConfigs.create("release") {
            storeFile = file.absoluteFile.parentFile.resolve(value("storeFile"))
            storePassword = value("storePassword")
            keyAlias = value("keyAlias")
            keyPassword = value("keyPassword")
        }
    }
    // Firebase client values live in firebase.properties, which is not committed. Placeholders let tests and emulator builds run without it.
    val firebaseFile = rootProject.file("firebase.properties")
    val firebase = Properties().apply { if (firebaseFile.exists()) firebaseFile.inputStream().use { load(it) } }
    fun firebaseValue(key: String, placeholder: String) = firebase.getProperty(key)?.takeIf { it.isNotBlank() } ?: placeholder
    defaultConfig {
        buildConfigField("String", "FIREBASE_API_KEY", "\"${firebaseValue("apiKey", "not-configured")}\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${firebaseValue("appId", "1:1:android:1")}\"")
        // Optional: "Continue with Google" is shown only when this is set.
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${firebaseValue("googleWebClientId", "")}\"")
    }
    buildTypes {
        debug {
            // Debug and test installs live beside the released app and never touch its data.
            applicationIdSuffix = ".debug"
            val emulator = providers.gradleProperty("sqltip.emulator").orNull == "true"
            buildConfigField("String", "EMULATOR_HOST", if (emulator) "\"10.0.2.2\"" else "\"\"")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signing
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
    // Test data for graders; the app never reads it.
    androidResources { ignoreAssetsPattern = "answer-cases.json:grading-cases.json:progress-cases.json" }
    sourceSets["main"].assets.srcDir(rootProject.file("content"))
    sourceSets["main"].jniLibs.srcDir(jniDir)
    packaging { resources.excludes += "org/sqlite/native/**" }
    testOptions.unitTests.all {
        it.maxHeapSize = "640m"
        it.maxParallelForks = 2
        it.systemProperty("content.dir", rootProject.file("content").absolutePath)
        it.inputs.dir(rootProject.file("content"))
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

tasks.named("preBuild") { dependsOn(unpackSqlite) }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("com.google.firebase:firebase-bom:34.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("org.xerial:sqlite-jdbc:$sqliteVersion:without-natives")
    androidNatives("org.xerial:sqlite-jdbc:$sqliteVersion:natives-android")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteVersion:natives-linux")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteVersion:natives-mac")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteVersion:natives-windows")

    androidTestImplementation(bom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// A release without the Firebase values would install but never sign anyone in.
val firebaseConfigured = rootProject.file("firebase.properties").let { f ->
    f.exists() && Properties().apply { f.inputStream().use { load(it) } }.let { p -> listOf("apiKey", "appId").all { !p.getProperty(it).isNullOrBlank() } }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    val configured = firebaseConfigured
    doFirst { check(configured) { "Copy firebase.properties.example to firebase.properties and fill it in." } }
}
