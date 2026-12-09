import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Live-lookup settings live in the (git-ignored) local.properties, never in Kotlin source.
// Keys: bd.upstream.baseUrl, bd.upstream.signSalt, bd.upstream.aesPassword,
//       bd.upstream.proxies = host:port:user:pass;host:port:user:pass
// Missing keys build fine: live lookup is simply disabled.
val localProps = Properties().apply {
  val file = rootProject.file("local.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}

fun localProp(key: String): String = (localProps.getProperty(key) ?: System.getenv(key.uppercase().replace('.', '_')) ?: "").trim()

fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Release signing never comes from the repo. Order:
//  1. BD_RELEASE_STORE_FILE / _STORE_PASSWORD / _KEY_ALIAS / _KEY_PASSWORD env vars (GitHub Actions secrets)
//  2. ~/.daak-keys/signing.properties on the laptop (created by tools/setup-release-signing.ps1)
// Neither present (e.g. a cloud Claude session) = unsigned release APK.
val signingProps = Properties().apply {
  val file = File(System.getProperty("user.home"), ".daak-keys/signing.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(envKey: String, propKey: String): String? =
  System.getenv(envKey)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile: String? = signingValue("BD_RELEASE_STORE_FILE", "storeFile")

// One version scheme for laptop and CI builds: versionCode = minutes since 2025-01-01 UTC, so a newer
// build always installs over an older one no matter where it was built. CI passes the values explicitly.
val buildTime: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Dhaka"))
val defaultVersionCode: Int =
  Duration.between(Instant.parse("2025-01-01T00:00:00Z"), buildTime.toInstant()).toMinutes().toInt()
val defaultVersionName: String = buildTime.format(DateTimeFormatter.ofPattern("yyyy.MM.dd-HHmm")) + "-local"

android {
  namespace = "com.bdlookup.dialer"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.bdlookup.dialer"
    minSdk = 26
    targetSdk = 36
    versionCode = System.getenv("BD_VERSION_CODE")?.toIntOrNull() ?: defaultVersionCode
    versionName = System.getenv("BD_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: defaultVersionName

    buildConfigField("String", "UPSTREAM_BASE_URL", quoted(localProp("bd.upstream.baseUrl")))
    buildConfigField("String", "UPSTREAM_SIGN_SALT", quoted(localProp("bd.upstream.signSalt")))
    buildConfigField("String", "UPSTREAM_AES_PASSWORD", quoted(localProp("bd.upstream.aesPassword")))
    buildConfigField("String", "UPSTREAM_PROXY_LIST", quoted(localProp("bd.upstream.proxies")))
  }

  signingConfigs {
    if (releaseStoreFile != null) {
      create("release") {
        storeFile = file(releaseStoreFile)
        storePassword = signingValue("BD_RELEASE_STORE_PASSWORD", "storePassword")
        keyAlias = signingValue("BD_RELEASE_KEY_ALIAS", "keyAlias")
        keyPassword = signingValue("BD_RELEASE_KEY_PASSWORD", "keyPassword")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Unsigned unless a signing key is found (see signingValue above).
      if (releaseStoreFile != null) signingConfig = signingConfigs.getByName("release")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      isReturnDefaultValues = true
      // Roborazzi screenshot tests (library only, no Gradle plugin). Goldens live in
      // app/src/test/screenshots. Default = verify against them;
      // `./gradlew testDebugUnitTest -Proborazzi.record=true` re-records after an intended UI change.
      all { test ->
        val record = (project.findProperty("roborazzi.record") as String?) == "true"
        test.systemProperty("roborazzi.test.record", record.toString())
        test.systemProperty("roborazzi.test.verify", (!record).toString())
        test.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        test.inputs.dir("src/test/screenshots").optional()
      }
    }
  }

  lint {
    abortOnError = true
    checkReleaseBuilds = true
    // NewApi must never be suppressed: it is what catches crashes like Call.Details.getState() on API < 31.
    fatal += "NewApi"
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  // Networking & JSON
  implementation(libs.okhttp)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.android)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  // Robolectric: Compose UI tests (SwipeAnswerControl) and SQLite repository tests on the JVM
  testImplementation(libs.robolectric)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(composeBom)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

}
