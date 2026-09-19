plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.pdfmaster.core.data"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:pdf"))
    api(project(":core:office"))
    api(project(":core:billing"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

// Temporary: lets the fidelity probe print the geometry it read.
tasks.withType<Test>().configureEach {
    systemProperty("pdfmaster.debugLines", System.getProperty("pdfmaster.debugLines") ?: "")
}
