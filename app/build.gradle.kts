import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.app)
    alias(libs.plugins.compose)
    alias(libs.plugins.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

val appVersion = "0.6.1"
val signatureHash = providers.gradleProperty("msalSignatureHash").get()
val credentialsFile = rootProject.file(providers.gradleProperty("bettercalendarKeystoreProperties")
    .orElse("${System.getProperty("user.home")}/.config/bettercalendarm365/keystore.properties").get())
val credentials = if (credentialsFile.isFile) Properties().apply {
    credentialsFile.inputStream().use { load(it) }
} else null

android {
    namespace = "at.sw.bettercalendarm365"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "at.sw.bettercalendarm365"
        minSdk = 35
        targetSdk = 37
        versionCode = 8
        versionName = appVersion
        manifestPlaceholders["msalPath"] = "/$signatureHash"
        buildConfigField("String", "MSAL_SIGNATURE_HASH", "\"$signatureHash\"")
    }
    credentials?.let { properties ->
        signingConfigs.create("sharedRelease") {
            fun required(key: String) = requireNotNull(properties.getProperty(key)) {
                "Missing signing property $key in $credentialsFile"
            }
            storeFile = credentialsFile.parentFile.resolve(required("storeFile"))
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            keyPassword = required("keyPassword")
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.findByName("sharedRelease") }
        release {
            signingConfig = signingConfigs.findByName("sharedRelease")
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    // MigrationTestHelper reads the exported Room schemas from the (debug) app assets.
    sourceSets.getByName("debug").assets.srcDir(file("schemas"))
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

ksp { arg("room.schemaLocation", file("schemas").absolutePath) }

val requireReleaseKey = tasks.register("requireReleaseKey") {
    val signing = android.signingConfigs.findByName("sharedRelease")
    val storeFile = signing?.storeFile
    val storePassword = signing?.storePassword
    val alias = signing?.keyAlias
    doLast {
        checkNotNull(storeFile) {
            "Debug and release APK signing requires $credentialsFile (override with -PbettercalendarKeystoreProperties=...)."
        }
        val store = KeyStore.getInstance(storeFile, requireNotNull(storePassword).toCharArray())
        val certificate = checkNotNull(store.getCertificate(alias)) { "No certificate found for the configured signing alias." }
        val hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(certificate.encoded))
        check(hash == signatureHash) { "The signing certificate does not match msalSignatureHash. Check the keystore and alias before packaging." }
    }
}
tasks.matching { it.name == "packageDebug" || it.name == "packageRelease" }.configureEach { dependsOn(requireReleaseKey) }

val publishApk = tasks.register<Copy>("copyReleaseApk") {
    dependsOn("packageRelease")
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(rootProject.layout.projectDirectory.dir("release"))
    rename { "BetterCalendar-$appVersion.apk" }
    doLast {
        destinationDir.listFiles { file ->
            file.name.matches(Regex("""BetterCalendar-\d+\.\d+\.\d+\.apk""")) &&
                file.name != "BetterCalendar-$appVersion.apk"
        }?.forEach { check(it.delete()) { "Could not remove older APK ${it.name}" } }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn(publishApk) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.room.asProvider())
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.msal)
    implementation(libs.okhttp)
    implementation(libs.json)
    implementation(libs.coroutines)
    implementation(libs.work)
    implementation(libs.glance)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.work.testing)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.test)
    testImplementation(libs.roborazzi.asProvider())
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.compose.manifest)
}

roborazzi { outputDir.set(file("src/test/screenshots")) }
