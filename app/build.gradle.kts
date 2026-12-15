plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ── 定制打包：不想用「春龙开源」这个名字，就传参数重编 ──
//   gradle assembleRelease -PappLabel="我家的门户"
//   gradle assembleRelease -PappLabel="李家门户" -PappId=com.lijia.portal
val appLabel = (project.findProperty("appLabel") as String?)?.trim().orEmpty()
    .ifBlank { "春龙开源" }
val appId = (project.findProperty("appId") as String?)?.trim().orEmpty()
    .ifBlank { "com.chunlong.app" }

android {
    namespace = "com.chunlong.app"
    compileSdk = 34

    defaultConfig {
        applicationId = appId
        minSdk = 24
        targetSdk = 34
        versionCode = 12
        versionName = "1.0.1"
        // 桌面图标下的名字（只有重新打包才能改）；应用内显示的名字在设置里可改
        resValue("string", "app_label", appLabel)
    }

    signingConfigs {
        create("release") {
            val ks = rootProject.file("keystore/chunlong-release.jks")
            val passFile = rootProject.file("keystore/keystore.pass")
            if (ks.exists() && passFile.exists()) {
                storeFile = ks
                storePassword = passFile.readText().trim()
                keyAlias = "chunlong"
                keyPassword = passFile.readText().trim()
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Robolectric 默认想往 ~/.m2 下载 android-all，本机 home 不可写 → 走离线目录
                test.systemProperty("robolectric.offline", "true")
                test.systemProperty("robolectric.dependency.dir", "/tmp/rl-deps")
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
}
