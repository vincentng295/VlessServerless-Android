plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.huskydg.serverless"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.huskydg.serverless"
        minSdk = 26
        targetSdk = 37
        versionCode = 10
        versionName = "v4.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Signing values are exported by build.sh from MV2R_KEYSTORE.env.
    signingConfigs {
        val ksFile = System.getenv("MV_KEYSTORE_FILE")
        if (ksFile != null && file(ksFile).exists()) {
            create("release") {
                storeFile = file(ksFile)
                storePassword = System.getenv("MV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MV_KEY_ALIAS")
                keyPassword = System.getenv("MV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
}

// The Worker is obfuscated and bundled from worker/*.js on every build (never committed; see
// worker/.gitignore and app/src/main/assets/.gitignore), so the source tree is readable but
// nothing anyone can run or deploy from it exists until an actual build or release happens.
val workerDir = rootProject.file("worker")
val workerAsset = file("src/main/assets/worker.js")
val npmExe = if (org.gradle.internal.os.OperatingSystem.current().isWindows) "npm.cmd" else "npm"

val npmInstallWorker = tasks.register<Exec>("npmInstallWorker") {
    inputs.file(workerDir.resolve("package.json"))
    inputs.file(workerDir.resolve("package-lock.json"))
    outputs.dir(workerDir.resolve("node_modules"))
    workingDir = workerDir
    commandLine(npmExe, "ci")
}

val bundleWorkerJs = tasks.register<Exec>("bundleWorkerJs") {
    dependsOn(npmInstallWorker)
    inputs.file(workerDir.resolve("worker.js"))
    inputs.file(workerDir.resolve("encryption.js"))
    inputs.file(workerDir.resolve("xhttp.js"))
    outputs.file(workerAsset)
    workingDir = workerDir
    commandLine(npmExe, "run", "build")
    doFirst { workerAsset.parentFile.mkdirs() }
}

tasks.named("preBuild") { dependsOn(bundleWorkerJs) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Compose BOM
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    // Networking
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")

    // Encrypted local storage (Cloudflare token, UUID)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.crypto.tink:tink-android:1.8.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
