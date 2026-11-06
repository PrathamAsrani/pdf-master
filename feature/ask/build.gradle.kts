import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The Sarvam key comes from local.properties (untracked) or the environment,
// never from source. Absent, the screen says so instead of failing a request.
val sarvamKey: String = run {
    val file = rootProject.file("local.properties")
    val props = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }
    props.getProperty("sarvam.apiKey") ?: System.getenv("SARVAM_API_KEY") ?: ""
}

android {
    namespace = "app.pdfmaster.feature.ask"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "SARVAM_API_KEY", "\"$sarvamKey\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:design"))
    implementation(project(":core:data"))
    implementation(project(":core:pdf"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
