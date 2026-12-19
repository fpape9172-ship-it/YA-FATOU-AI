import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.yafatouai.x9k4mv"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    val rawPaymentBackendUrl = System.getenv("PAYMENT_BACKEND_URL")?.trim()
      ?: rootProject.file(".env").takeIf { it.exists() }?.readLines()
        ?.firstOrNull { it.trimStart().startsWith("PAYMENT_BACKEND_URL=") }
        ?.substringAfter("=")?.trim()?.trim('"')
      ?: ""
    val escapedPaymentBackendUrl = rawPaymentBackendUrl.replace("\\", "\\\\").replace("\"", "\\\"")
    buildConfigField("String", "PAYMENT_BACKEND_URL", "\"$escapedPaymentBackendUrl\"")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

abstract class VerifyOfficialDebugKeystoreTask : DefaultTask() {
  @get:Internal
  abstract val keystoreFile: RegularFileProperty

  @get:Internal
  abstract val backupBase64File: RegularFileProperty

  @TaskAction
  fun verify() {
    val expectedSha1 = "89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A"
    val expectedSha256 = "7C:BC:E1:6F:1E:9F:C7:1C:0B:14:A5:87:0D:22:A5:E1:40:0F:02:E1:E1:DE:28:3F:1A:1C:39:CB:5D:B2:84:42"
    val ksFile: File = keystoreFile.get().asFile
    val b64File: File = backupBase64File.get().asFile

    if (!ksFile.exists() || ksFile.length() == 0L) {
      throw GradleException(
        "Le fichier officiel debug.keystore est absent ou vide (${ksFile.absolutePath}). " +
          "Restaurez-le depuis debug.keystore.base64 sans générer de nouvelle clé."
      )
    }

    val ksBytes = ksFile.readBytes()
    if (b64File.exists() && b64File.length() > 0L) {
      val cleanedB64 = b64File.readText(Charsets.UTF_8).replace(Regex("\\s+"), "")
      val decodedBytes = try {
        Base64.getDecoder().decode(cleanedB64)
      } catch (e: IllegalArgumentException) {
        throw GradleException(
          "debug.keystore.base64 est invalide (échec du décodage Base64) : ${e.message}",
          e
        )
      }
      if (!ksBytes.contentEquals(decodedBytes)) {
        throw GradleException(
          "debug.keystore et debug.keystore.base64 ne correspondent PAS octet par octet. Build arrêté."
        )
      }
    }

    val store = try {
      KeyStore.getInstance(ksFile, "android".toCharArray())
    } catch (e: Exception) {
      throw GradleException(
        "debug.keystore est invalide ou illisible avec le mot de passe officiel : ${e.message}",
        e
      )
    }

    val cert = store.getCertificate("androiddebugkey")
      ?: throw GradleException(
        "debug.keystore ne contient pas l'alias officiel 'androiddebugkey'. Build arrêté."
      )

    fun digestHex(algorithm: String): String =
      MessageDigest.getInstance(algorithm)
        .digest(cert.encoded)
        .joinToString(":") { "%02X".format(it) }

    val actualSha1 = digestHex("SHA-1")
    val actualSha256 = digestHex("SHA-256")
    if (actualSha1 != expectedSha1) {
      throw GradleException(
        "Empreinte SHA-1 de debug.keystore invalide ($actualSha1). Attendue : $expectedSha1."
      )
    }
    if (actualSha256 != expectedSha256) {
      throw GradleException(
        "Empreinte SHA-256 de debug.keystore invalide ($actualSha256). Attendue : $expectedSha256."
      )
    }
    logger.lifecycle("Verified official debug.keystore (SHA-1=$actualSha1, SHA-256=$actualSha256).")
  }
}

val verifyOfficialDebugKeystore = tasks.register<VerifyOfficialDebugKeystoreTask>("verifyOfficialDebugKeystore") {
  group = "verification"
  description = "Verifies official debug.keystore parity with debug.keystore.base64 and SHA-1/SHA-256 fingerprints."
  keystoreFile.set(rootProject.layout.projectDirectory.file("debug.keystore"))
  backupBase64File.set(rootProject.layout.projectDirectory.file("debug.keystore.base64"))
  outputs.upToDateWhen { false }
}

tasks.matching { it.name == "preDebugBuild" }.configureEach {
  dependsOn(verifyOfficialDebugKeystore)
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  implementation(libs.firebase.firestore)

  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.firebase.appcheck.playintegrity)
  // implementation(libs.firebase.appcheck.recaptcha) // Unused: Release uses Play Integrity exclusively.
  debugImplementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
