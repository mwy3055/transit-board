import com.android.build.api.dsl.AndroidSourceSet
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.util.PatternFilterable
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The Android plugin exposes its Java and Kotlin source filters through PatternFilterable.
fun AndroidSourceSet.excludeKotlinFiles(vararg names: String) {
    val patterns = names.map { "**/$it.kt" }
    (java as PatternFilterable).exclude(patterns)
    (kotlin as PatternFilterable).exclude(patterns)
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hsk.updater)
}

android {
    namespace = "com.hsk.transitboard"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hsk.transitboard"
        minSdk = 23
        targetSdk = 37
        versionCode = 5
        versionName = "1.0.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        create("groupsPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = providers.gradleProperty("groupsPreviewApplicationIdSuffix").orElse(".groupspreview").get()
            matchingFallbacks += listOf("debug")
        }
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".refreshpreview"
            matchingFallbacks += listOf("debug")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("src/trafficIntegration/AndroidManifest.xml")
            java.directories.add("src/trafficIntegration/java")
            kotlin.directories.add("src/trafficIntegration/java")

            // Older revisions are kept beside the sources used by the traffic tab.
            excludeKotlinFiles(
                "MainActivity",
                "ItsEventRequestPolicy", "ItsEventRequestPolicyV2",
                "JourneyRevisionStore",
                "LiveJourneyCatalogue", "LiveJourneyCatalogueV2", "LiveJourneyCatalogueV3",
                "LiveTrafficFeeds", "LiveTrafficFeedsV2", "LiveTrafficFeedsV3", "LiveTrafficFeedsV4",
                "LiveTrafficFeedsV5", "LiveTrafficFeedsV6",
                "SeoulRailNotices", "SeoulRailNoticesV2",
                "TrafficAssessment",
                "TrafficImpactReplayActivity", "TrafficImpactReplayActivityV3",
                "TrafficIntegratedMainActivity",
                "TrafficJourney", "TrafficJourneyV2", "TrafficJourneyV3",
                "TrafficTabContent", "TrafficTabContentV2", "TrafficTabContentV3", "TrafficTabContentV4",
                "TrafficTabContentV5", "TrafficTabContentV6", "TrafficTabContentV7", "TrafficTabContentV8",
                "TrafficTabContentV9", "TrafficTabContentV10", "TrafficTabContentV11", "TrafficTabContentV12",
                "TrafficTabContentV13", "TrafficTabContentV14",
                "TrafficTabCoordinator",
                "TrafficTransport", "TrafficTransportV2", "TrafficTransportV3",
            )
        }
        getByName("test") {
            excludeKotlinFiles("LiveTrafficSourcesTest", "SeoulRailNoticesTest", "TrafficSourceRegressionTest")
        }
        getByName("androidTest") {
            assets.directories.add("$projectDir/schemas")
            excludeKotlinFiles("TrafficAndroidPublicReadTest", "TrafficAndroidPublicReadTestV2")
        }
    }

    lint.lintConfig = file("traffic-lint-notice-copy.xml")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", layout.buildDirectory.dir("schemas-traffic-integration").get().asFile.absolutePath)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.bundles.compose)
    implementation(libs.bundles.ktor)
    implementation(libs.room.runtime)

    add("groupsPreviewImplementation", libs.androidx.compose.ui.tooling)
    debugImplementation(libs.bundles.compose.debug)
    add("previewImplementation", libs.androidx.compose.ui.tooling)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)

    ksp(libs.room.compiler)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testRuntimeOnly(libs.junit.platform.launcher)
}
