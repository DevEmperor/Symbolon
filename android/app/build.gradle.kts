import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Phone app and PC program share one version: the VERSION file in the project folder.
// versionCode = MAJOR*10000 + MINOR*100 + PATCH.
val appVersionName = rootProject.file("../VERSION").readText().trim()
val appVersionCode = appVersionName.split(".").map(String::toInt).let { (major, minor, patch) ->
    major * 10_000 + minor * 100 + patch
}

// The release key: a file with storeFile, storePassword, keyAlias and keyPassword. Its path is the entry
// symbolon.keystore in the untracked local.properties. Without it, release builds are signed with the debug key.
val keystoreFile = Properties().run {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
    getProperty("symbolon.keystore")?.let(rootProject::file)?.takeIf { it.exists() }
}
val keystoreProperties = keystoreFile?.let { file -> Properties().apply { file.inputStream().use(::load) } }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "net.devemperor.symbolon"
    compileSdk = 37

    defaultConfig {
        applicationId = "net.devemperor.symbolon"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    androidResources {
        localeFilters += listOf("en")
    }

    signingConfigs {
        keystoreProperties?.let { props ->
            create("release") {
                storeFile = keystoreFile!!.resolveSibling(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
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
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
