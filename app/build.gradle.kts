plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "dev.huju.mdclip"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.huju.mdclip"
        minSdk = 26
        targetSdk = 36
        versionCode = 22
        versionName = "0.13.0"
    }

    signingConfigs {
        // Release signing comes from the environment (CI secrets or a local
        // shell). Without it the release APK is built unsigned.
        val storeFile = System.getenv("MDCLIP_KEYSTORE_FILE")
        if (!storeFile.isNullOrBlank()) {
            create("release") {
                this.storeFile = file(storeFile)
                storePassword = System.getenv("MDCLIP_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MDCLIP_KEY_ALIAS")
                keyPassword = System.getenv("MDCLIP_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
            )
        }
    }

    androidResources {
        // AGP's default "<dir>_*" rule drops WebExtension locale directories.
        ignoreAssetsPattern =
            "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
}

base {
    // APKs come out as md-clip-<version>-<abi>-<buildType>.apk.
    archivesName = "md-clip-${android.defaultConfig.versionName}"
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.geckoview)
    testImplementation(libs.junit)
    // Android's org.json is a stub in local unit tests; use the real one.
    testImplementation(libs.json)
}

val bundledExtension = layout.projectDirectory.dir(
    "src/main/assets/extensions/md-clip",
)

tasks.named("preBuild") {
    doFirst {
        require(bundledExtension.file("manifest.json").asFile.exists()) {
            "Bundled WebExtension is missing. Run ./scripts/prepare-extension.sh first."
        }
    }
}
