plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "dev.voltlog.s25"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.voltlog.s25"
        minSdk = 34
        targetSdk = 37
        versionCode = 29
        versionName = "1.16.0"
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    // The language can be changed inside the app, so a store bundle must carry all of them.
    bundle { language { enableSplit = false } }
    buildFeatures {
        compose = true
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro")
        }
    }
    packaging {
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1")
    }
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // The link to a watch. Used only when Voltrise is installed on it as well.
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    // Google's library brings a very old one, which does not fit the permission questions of this app.
    constraints { implementation("androidx.fragment:fragment:1.8.5") }
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
}

// Host-side tests only. Robolectric 4.17 uses the JDK 21 file descriptor bridge on API 36+.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    maxHeapSize = "1200m"
    val javaBase = listOf("java.lang","java.util","java.io","java.net","java.security","java.text","jdk.internal.access")
    jvmArgs(javaBase.map { "--add-opens=java.base/$it=ALL-UNNAMED" })
    jvmArgs("--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
        "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED")
}
