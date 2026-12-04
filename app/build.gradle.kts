import java.io.File
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
}

// The official release is built with private files kept in a "Signing Key" folder NEXT TO
// the project folder, so they can never be uploaded with the source by accident. Without
// them the app still builds: signed with Android's debug key, as a separate app called
// "Aether Forge (custom)", with the extras in src/custom/java switched off.
val privateDir = rootProject.file("../Signing Key")
fun loadProps(name: String): Properties? {
    val file = File(privateDir, name)
    if (!file.isFile) return null
    return Properties().also { props -> FileInputStream(file).use { props.load(it) } }
}
val signingProps = loadProps("aetherforge-release.properties")
val privateSource = File(privateDir, "official-src")
val privateValues = loadProps("aetherforge-addresses.properties") ?: Properties()
// Official only with both the signing key and the private source.
val official = signingProps != null && privateSource.isDirectory
if (!official) logger.warn("Building Aether Forge (custom): debug key, GitHub updates only.")
fun quoted(key: String): String =
    "\"" + privateValues.getProperty(key, "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.aetherforge.app"
    compileSdk = 36

    buildFeatures { buildConfig = true }

    signingConfigs {
        if (official) create("aetherforge") {
            val signingProps = signingProps!!
            storeFile = File(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }
    val signing = if (official) signingConfigs.getByName("aetherforge") else signingConfigs.getByName("debug")
    // A custom build is a separate app ("Aether Forge (custom)"), so the official app can be
    // installed next to it when it updates.
    sourceSets.getByName("main").java.srcDir(if (official) privateSource else file("src/custom/java"))
    buildTypes {
        getByName("debug") {
            signingConfig = signing
            if (!official) applicationIdSuffix = ".custom"
        }
        getByName("release") {
            signingConfig = signing
            if (!official) applicationIdSuffix = ".custom"
            // R8: shrink and rename the code (obfuscation) and drop unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // The release build runs a "lint vital" check that needs to download a tool;
    // this machine builds offline, so turn it off. R8 shrinking still runs.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    defaultConfig {
        applicationId = "com.aetherforge.app"
        minSdk = 34
        targetSdk = 34
        buildConfigField("boolean", "OFFICIAL", official.toString())
        resValue("string", "app_name", if (official) "Aether Forge" else "Aether Forge (custom)")
        if (official) for (key in privateValues.stringPropertyNames().sorted())
            buildConfigField("String", "AF_$key", quoted(key))
        // Raise BOTH for every release: versionCode by one, versionName to match the
        // version written on the update pages (version=1.2 -> versionName "1.2").
        versionCode = 7
        versionName = "1.3.3"
    }
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.10")
}
