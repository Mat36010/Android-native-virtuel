plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vibe.container"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vibe.container"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "1.1.11"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

val cargoNdkBuild = tasks.register<Exec>("buildRustCore") {
    group = "build"
    description = "Compile le moteur Rust (core_rust) pour arm64-v8a via cargo-ndk."
    workingDir = file("../core-rust")
    environment("RUSTFLAGS" to "-C link-arg=-landroid -C link-arg=-llog")
    commandLine(
        "cargo",
        "ndk",
        "-t",
        "arm64-v8a",
        "-o",
        file("src/main/jniLibs").absolutePath,
        "build",
        "--release",
    )
    outputs.dir(file("src/main/jniLibs"))
}

tasks.named("preBuild") {
    dependsOn(cargoNdkBuild)
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2024.02.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
