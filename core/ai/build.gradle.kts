plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.pdfmaster.core.ai"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        // Both are memory-mapped at runtime; a compressed asset cannot be.
        noCompress += listOf("tflite", "traineddata", "litertlm")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.annotation)
    implementation(libs.kotlinx.serialization.json)

    // Bundled on-device models. "bundled" matters: the unbundled Play Services
    // variants fetch their models at runtime, which this app cannot and must
    // not do.
    implementation(libs.tesseract4android)
    implementation(libs.tflite)

    // On-device generation. Brings its own tokenizer and decode loop.
    implementation(libs.mediapipe.genai)


    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // LlmBench only: comparing candidate models needs a real device and real
    // weights, so it cannot be a JVM test.
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)

    // LiteRT-LM, the runtime that succeeds MediaPipe's LlmInference. Present so
    // Qwen3 can be benched at all — its .litertlm weights carry a BPE tokenizer
    // that LlmInference rejects. androidTest only; nothing ships against it.
    androidTestImplementation(libs.litertlm)
}
