plugins { id("com.android.application") }
// The part for a Wear OS watch. It has the same package name and signature as the phone app, because
// the link between phone and watch only joins two apps that match in both.
android {
    namespace = "dev.voltlog.s25.watch"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.voltlog.s25"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
dependencies { implementation("com.google.android.gms:play-services-wearable:20.0.1") }
