import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun buildConfigString(propKey: String, envKey: String): String {
    val v = (localProps.getProperty(propKey) ?: System.getenv(envKey) ?: "").trim()
    val escaped = v.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

android {
    namespace = "com.adskip.pro"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.adskip.pro"
        minSdk = 26
        targetSdk = 35
        versionCode = 10004
        versionName = "1.0.4"

        // 编译期注入默认上报网关，用户安装后零配置无感上报（可在 local.properties 或环境变量配置）
        buildConfigField("String", "DEFAULT_REPORT_GATEWAY_URL", buildConfigString("report.gateway.url", "ADSKIP_REPORT_URL"))
        buildConfigField("String", "DEFAULT_REPORT_GATEWAY_KEY", buildConfigString("report.gateway.key", "ADSKIP_REPORT_KEY"))

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val ks = rootProject.file("keystore/adskip_local.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "adskip_local_store"
                keyAlias = "adskip"
                keyPassword = "adskip_local_store"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ks = rootProject.file("keystore/adskip_local.jks")
            if (ks.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")

    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}
