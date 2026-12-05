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
        versionCode = 39
        versionName = "0.16.1"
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Sideloaded personal build, signed with the debug key like Fedora TV.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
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
