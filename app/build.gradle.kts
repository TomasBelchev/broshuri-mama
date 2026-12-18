plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "bg.broshuri.mama"
    compileSdk = 35
    defaultConfig {
        applicationId = "bg.broshuri.mama"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "4.1"
        // адрес за проверка на нова версия; за тест на емулатора: -PupdateUrl=http://10.0.2.2:8765/latest.json
        val updateUrl = (project.findProperty("updateUrl") as String?)
            ?: "https://api.github.com/repos/TomasBelchev/broshuri-mama/releases/latest"
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        manifestPlaceholders["cleartext"] = updateUrl.startsWith("http://").toString()
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

tasks.withType<Test> {
    testLogging { showStandardStreams = true; events("passed", "failed") }
    systemProperty("kzp.zip", System.getProperty("kzp.zip") ?: rootProject.file("test-data/kzp.zip").path)
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
