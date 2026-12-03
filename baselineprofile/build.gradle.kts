// Makes the app's baseline profile (the code that Android compiles ahead of time, so the app starts and scrolls faster)
// and measures what it gives: start-up time and the TV guide's frames. It runs on a device or an emulator only, see
// .github/workflows/benchmark-spike.yml.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.biskyt.mytvplayer.baselineprofile"
    compileSdk = 36

    defaultConfig {
        // The app's own: the benchmarks also run on Android 7.1 (Fire TV with Fire OS 6), the slowest devices. A profile
        // is made on Android 13 or later, which needs no root.
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // CI has no real TV: the numbers from an emulator are only good for a comparison on the same emulator.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR,LOW-BATTERY"
    }

    targetProjectPath = ":app"
    // The tests run in their own process and drive the app from outside, as a user does.
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

// The emulator that CI starts, not a Gradle managed device.
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.uiautomator)
    implementation(libs.benchmark.macro.junit4)
    // Serves the test playlist and its TV guide from the device itself.
    implementation(libs.okhttp.mockwebserver)
}
