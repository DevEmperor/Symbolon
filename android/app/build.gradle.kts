import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Phone app and PC program share one version: the VERSION file in the project folder.
// versionCode = MAJOR*10000 + MINOR*100 + PATCH. An older one, to try an update: -Psymbolon.version=0.1.0
val appVersionName = providers.gradleProperty("symbolon.version").getOrElse(rootProject.file("../VERSION").readText().trim())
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

        // where new versions are looked for. -Psymbolon.releases=http://10.0.2.2:8000 tries it with other ones
        val releases = providers.gradleProperty("symbolon.releases").getOrElse("https://github.com/DevEmperor/Symbolon/releases")
        buildConfigField("String", "RELEASES", "\"$releases\"")
        manifestPlaceholders["cleartext"] = releases.startsWith("http:")
    }

    androidResources {
        localeFilters += listOf("en")
    }

    // The library for the way over the internet, which "far/build.sh app" builds. Without it, the app hides everything about it.
    sourceSets["main"].jniLibs.directories += rootProject.file("../far/target/${providers.gradleProperty("symbolon.far").getOrElse("android")}").path
    // smaller to download, and Android unpacks it
    packaging.jniLibs.useLegacyPackaging = true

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
        aidl = true
    }
}

// The app shows what has changed in each version, from the same file as the PC program.
abstract class TakeChangelog : DefaultTask() {
    @get:InputFile
    abstract val changelog: RegularFileProperty

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    @TaskAction
    fun take() = changelog.get().asFile.copyTo(folder.file("CHANGELOG.md").get().asFile, overwrite = true).let { }
}

androidComponents.onVariants { variant ->
    val task = tasks.register<TakeChangelog>("take${variant.name.replaceFirstChar(Char::uppercase)}Changelog") { changelog = rootProject.file("../CHANGELOG.md") }
    variant.sources.assets?.addGeneratedSourceDirectory(task, TakeChangelog::folder)
}

// Signs the news of a release with the key that signs the app: -Psymbolon.news=FILE writes FILE.signed. See tools/release.py.
tasks.register("signNews") {
    val news = providers.gradleProperty("symbolon.news")
    val key = keystoreProperties
    val store = key?.let { keystoreFile!!.resolveSibling(it.getProperty("storeFile")) }
    doLast {
        checkNotNull(key) { "There is no release key: symbolon.keystore is missing in local.properties" }
        val text = File(news.get()).readText()
        val signature = Signature.getInstance("SHA256withRSA").run {
            val keys = KeyStore.getInstance(store!!, key.getProperty("storePassword").toCharArray())
            initSign(keys.getKey(key.getProperty("keyAlias"), key.getProperty("keyPassword").toCharArray()) as PrivateKey)
            // the first line keeps the signature from being used for anything else
            update("Symbolon release\n$text".toByteArray())
            sign()
        }
        File(news.get() + ".signed").writeText(Base64.getEncoder().encodeToString(signature))
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}
