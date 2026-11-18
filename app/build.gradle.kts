plugins {
    id("com.android.application")
}

android {
    namespace = "dev.huju.geckoclipper"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.huju.geckoclipper"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "0.5.0"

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

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
    implementation("org.mozilla.geckoview:geckoview:153.0.20260715202819")
    testImplementation("junit:junit:4.13.2")
}

val bundledExtension = layout.projectDirectory.dir(
    "src/main/assets/extensions/gecko-clipper"
)

tasks.named("preBuild") {
    doFirst {
        require(bundledExtension.file("manifest.json").asFile.exists()) {
            "Bundled WebExtension is missing. Run ./scripts/prepare-extension.sh first."
        }
    }
}
