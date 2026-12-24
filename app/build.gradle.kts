import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.ksp)
}

// Release signing is opt-in. GitHub Actions injects these values from repository
// secrets; local/debug builds stay unsigned and no key material is stored in Git.
val releaseKeystorePath = System.getenv("AISTEE_KEYSTORE")?.takeIf { it.isNotBlank() }
val releaseStorePassword = System.getenv("AISTEE_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = System.getenv("AISTEE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = System.getenv("AISTEE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseSigningValues = listOf(releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val releaseVersionCode = System.getenv("AISTEE_VERSION_CODE")?.let { raw ->
    if (raw.isBlank()) {
        error("AISTEE_VERSION_CODE must not be blank")
    }
    val parsed = raw.toLongOrNull()
        ?: error("AISTEE_VERSION_CODE must be an integer between 1 and 2100000000")
    if (parsed !in 1..2_100_000_000L) {
        error("AISTEE_VERSION_CODE must be an integer between 1 and 2100000000")
    }
    parsed.toInt()
}
if (releaseKeystorePath != null && releaseSigningValues.any { it == null }) {
    error("AISTEE_KEYSTORE requires non-blank signing password and alias environment variables")
}

android {
    namespace = "ais.tee"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "ais.tee"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersionCode ?: 1
        versionName = "1.0"

        testInstrumentationRunner = "ais.tee.AisteeTestRunner"
    }

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseKeystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
    }
    // Robolectric (JVM screenshots) needs merged resources on the unit-test classpath.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Bound JVM execution; detailed failures for CI diagnostics.
            all { test ->
                test.timeout.set(Duration.ofMinutes(10))
                test.testLogging {
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    events("started", "failed", "skipped")
                }
            }
        }
    }
}

baselineProfile {
    saveInSrc = true
    // Drops non-startup library rules (AndroidX/Compose ship their own). The plugin never filters startup rules.
    filter {
        include("ais.tee.**")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":benchmark"))
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material3.adaptive)
    implementation(libs.androidx.material3.adaptive.layout)
    implementation(libs.androidx.material3.adaptive.navigation)
    implementation(libs.androidx.material3.adaptive.navigation.suite)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.browser)
    implementation(libs.mlkit.genai.prompt)

    testImplementation(libs.junit)
    testImplementation(libs.rhino)
    // JVM screenshots (Roborazzi on Robolectric): `./gradlew :app:recordRoborazziDebug`
    // writes PNGs to app/build/outputs/roborazzi without an emulator.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.work.testing)

    debugImplementation(libs.androidx.ui.tooling)
    // Debug-only platform prototype; release has no AppFunctions service or dependency.
    debugImplementation(libs.androidx.appfunctions)
    add("kspDebug", libs.androidx.appfunctions.compiler)
    debugImplementation(libs.androidx.ui.test.manifest)
}
