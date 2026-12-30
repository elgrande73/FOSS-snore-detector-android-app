import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.util.Properties

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")

if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
}

android {
  namespace = "com.aistudio.snoredetector.afkwd"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.aistudio.snoredetector.afkwd"
    minSdk = 24
    targetSdk = 35
    versionCode = 4
    versionName = "2.0.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  
  dependenciesInfo {
        includeInApk = false
        includeInBundle = false
  }
  
  signingConfigs {
    if (keystorePropertiesFile.exists()) {
        create("release") {
            storeFile = file(keystoreProperties["storeFile"] as String)
            storePassword = keystoreProperties["storePassword"] as String
            keyAlias = keystoreProperties["keyAlias"] as String
            keyPassword = keystoreProperties["keyPassword"] as String
        }
    }
  }


  buildTypes {
    release {
        if (keystorePropertiesFile.exists()) {
            signingConfig = signingConfigs.getByName("release")
        }

        isCrunchPngs = false
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(
            getDefaultProguardFile("proguard-android-optimize.txt"),
            "proguard-rules.pro"
        )
    }

    debug {
    }

    // For trying a version before its release: built like the release, but installed next to it.
    // Signed with the debug key of the computer that builds it.
    create("beta") {
        initWith(getByName("release"))
        applicationIdSuffix = ".beta"
        versionNameSuffix = "-beta30"
        signingConfig = signingConfigs.getByName("debug")
        matchingFallbacks += "release"
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  
  kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }
  packaging {
    jniLibs {
        // Compressed, because most people never use the network
        useLegacyPackaging = true
        // Nearly every phone has an ARM processor. The app works on the others too, but only with the rules of Classic.
        // The property is for the emulator
        if (!project.hasProperty("allProcessors")) excludes += listOf("lib/x86/libtensorflowlite_jni.so", "lib/x86_64/libtensorflowlite_jni.so")
    }
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        // Hundreds of tests share one process, many of them with whole screens. Gradle would give it 512 MB
        it.maxHeapSize = "2g"
        it.testLogging.exceptionFormat = TestExceptionFormat.FULL
      }
    }
  }

  // Lets people choose the app's language in Android's settings, from the ones in res/values-xx
  androidResources { generateLocaleConfig = true }

  // A new English text is no reason to fail a build. Until it is translated, it appears in English
  lint { informational += "MissingTranslation" }
}

// F-Droid only publishes a build that is the same as ours. The list of code that Android prepares in advance is not always:
// R8 sometimes leaves out an entry, whatever computer it runs on. Without the list, Android learns it by itself.
// See "baseline.prof not deterministic" on https://f-droid.org/docs/Reproducible_Builds/
tasks.configureEach { if ("ArtProfile" in name) enabled = false }

// Export Room schemas so every database version is reviewable and migrations can be tested.
// Commit the generated JSON files under app/schemas/.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // Runs the neural network. Free software (Apache 2.0), and it needs no Google services
  implementation(libs.litert)

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)

  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)

  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)

  ksp(libs.androidx.room.compiler)
}

