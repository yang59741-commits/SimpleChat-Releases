plugins {
    id("com.android.test")
}

android {
    namespace = "com.simplechat.benchmark"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    targetProjectPath = ":app"
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    experimentalProperties["android.experimental.self-instrumenting"] = true
    buildTypes {
        create("benchmark") { signingConfig = signingConfigs.getByName("debug") }
        create("benchmarkProfile") { signingConfig = signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents.beforeVariants {
    it.enable = it.buildType in setOf("benchmark", "benchmarkProfile")
}

dependencies {
    implementation(libs.benchmark.macro)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.test.runner)
    implementation(libs.mockwebserver)
}
