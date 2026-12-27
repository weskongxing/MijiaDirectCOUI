plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// Explicit Hans beats a secondary English locale on multilingual devices.
abstract class HansResources : DefaultTask() {
    @get:InputFile abstract val strings: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun generate() {
        val target = output.file("values-b+zh+Hans/strings.xml").get().asFile
        target.parentFile.mkdirs()
        strings.get().asFile.copyTo(target, overwrite = true)
    }
}

androidComponents.onVariants { variant ->
    val task = tasks.register<HansResources>("generateHans${variant.name.replaceFirstChar { it.uppercase() }}") {
        strings.set(layout.projectDirectory.file("src/main/res/values/strings.xml"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(task, HansResources::output)
}

android {
    namespace = "com.mijiadirect.coui"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mijiadirect.coui"
        minSdk = 33
        androidResources.localeFilters += listOf("zh", "en", "b+zh+Hans", "b+zh+Hant")
        targetSdk = 37
        versionCode = 201
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Keep the single debug APK for local development.
    splits.abi {
        isEnable = providers.gradleProperty("splitAbi").orNull == "true"
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        isUniversalApk = false
    }

    packaging {
        // Uncompressed DEX can be mapped directly, avoiding a second installed copy.
        dex.useLegacyPackaging = providers.gradleProperty("directDex").orNull != "true"
        resources {
            merges += "META-INF/xposed/*"
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
            )
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)

    implementation(libs.coui.ui)
    implementation(libs.coui.preference)
    implementation(libs.coui.icons)
    implementation(libs.coui.blur)
    implementation(libs.coui.squircle)
    implementation(libs.coui.nav)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.collections.immutable)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.libxposed.api)
}
