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
        versionCode = 21
        versionName = "0.12.0"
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
                "META-INF/NOTICE.txt"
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
}

val bundledExtension = layout.projectDirectory.dir(
    "src/main/assets/extensions/md-clip"
)

tasks.named("preBuild") {
    doFirst {
        require(bundledExtension.file("manifest.json").asFile.exists()) {
            "Bundled WebExtension is missing. Run ./scripts/prepare-extension.sh first."
        }
    }
}
