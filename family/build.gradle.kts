plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.darkv.fedorafamily"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.darkv.fedorafamily"
        minSdk = 26
        targetSdk = 36
        versionCode = 60
        versionName = "0.28.0"
    }

    // One code base, two apps: Family Parents for both parents (whoever starts the family is its admin) and Family Kids.
    // Family Parents keeps the id of the old Family Admin app, so the admin's phone updates in place.
    flavorDimensions += "role"
    productFlavors {
        create("parents") { dimension = "role"; applicationIdSuffix = ".admin" }
        create("kids") { dimension = "role"; applicationIdSuffix = ".kids" }
    }

    sourceSets {
        getByName("parents").kotlin.srcDirs("src/manager/java", "src/hub/java")
    }

    // Where the hubs in Family Parents look for new releases on GitHub. A build that gets its updates from a home hub
    // that carries the apps sets familyReleasesApi to nothing, and then the apps never reach GitHub.
    val releasesApi = providers.gradleProperty("familyReleasesApi")
        .orElse("https://api.github.com/repos/Fedora-Man/fedora-family/releases/latest").get()
    defaultConfig.buildConfigField("String", "RELEASES_API", "\"$releasesApi\"")

    // A build of someone else's own (familyBuild = 1, 2, …) comes after the release it is built on and before the next:
    // 0.28.0 becomes 0.28.0.1, with a version code that stays above every release's.
    providers.gradleProperty("familyBuild").orNull?.toIntOrNull()?.let { n ->
        defaultConfig.versionCode = defaultConfig.versionCode!! * 100 + n
        defaultConfig.versionName = defaultConfig.versionName + ".$n"
    }

    // Release builds are signed with the key in SIGNING_KEYSTORE when it is set (SIGNING_PASSWORD, SIGNING_KEY_ALIAS),
    // otherwise with the debug key.
    val keystore = providers.environmentVariable("SIGNING_KEYSTORE").orNull?.takeIf { file(it).exists() }
    if (keystore != null) signingConfigs.create("release") {
        storeFile = file(keystore)
        storePassword = providers.environmentVariable("SIGNING_PASSWORD").get()
        keyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").orElse("fedora-family").get()
        keyPassword = storePassword
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Sideloaded personal build, signed with the debug key like Fedora TV, unless a key is given (see above).
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}

// APKs come out as FedoraFamily-<version>-<role>-release.apk
base {
    archivesName = "FedoraFamily-${android.defaultConfig.versionName}"
}
