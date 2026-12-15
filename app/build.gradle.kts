plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lxj.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lxj.reader"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE.md",
                "META-INF/ASL2.0",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.6")
    implementation("androidx.datastore:datastore-preferences:1.1.2")

    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Pure open-source offline PDF outline/TOC extraction (rendering uses Android 15 native PdfRenderer)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // Pure native Markdown parsing (no WebView)
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.33.0")

    // Pure open-source Office/WPS/ET parsing (Apache POI 5.x + Aalto StAX)
    implementation("org.apache.poi:poi:5.3.0")
    implementation("org.apache.poi:poi-ooxml:5.3.0") {
        exclude(group = "stax", module = "stax-api")
    }
    implementation("org.apache.poi:poi-scratchpad:5.3.0")
    implementation("javax.xml.stream:stax-api:1.0-2")
    implementation("com.fasterxml:aalto-xml:1.3.3") {
        exclude(group = "stax", module = "stax-api")
        exclude(group = "javax.xml.stream", module = "stax-api")
    }

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("org.json:json:20240303")
}

val verifyPrivacyManifest = tasks.register("verifyPrivacyManifest") {
    group = "verification"
    description = "Verifies merged AndroidManifest.xml has zero forbidden network/storage/tracking permissions and disables cloud backup."
    dependsOn("processDebugMainManifest")
    doLast {
        val mergedRoot = layout.buildDirectory.dir("intermediates/merged_manifests/debug").get().asFile
        val manifestFile = mergedRoot.walkTopDown().firstOrNull { it.name == "AndroidManifest.xml" }
            ?: error("Merged AndroidManifest.xml not found under ${mergedRoot.absolutePath}")
        val xml = manifestFile.readText(Charsets.UTF_8)
        val forbiddenPermissions = listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "com.google.android.gms.permission.AD_ID",
            "android.permission.READ_PHONE_STATE",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION"
        )
        val found = forbiddenPermissions.filter { xml.contains(it) }
        if (found.isNotEmpty()) {
            error("PRIVACY GATE FAILED: Forbidden permissions found in merged AndroidManifest.xml: $found")
        }
        if (!xml.contains("""android:allowBackup="false"""")) {
            error("PRIVACY GATE FAILED: android:allowBackup=\"false\" is missing from merged AndroidManifest.xml")
        }
        logger.lifecycle("PRIVACY GATE PASSED: Zero forbidden permissions & allowBackup=false verified in ${manifestFile.absolutePath}")
    }
}

tasks.named("check").configure {
    dependsOn(verifyPrivacyManifest)
}

afterEvaluate {
    tasks.findByName("assembleDebug")?.finalizedBy(verifyPrivacyManifest)
}
