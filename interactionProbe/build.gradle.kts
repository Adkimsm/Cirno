import com.android.build.api.dsl.ApplicationExtension

plugins {
    alias(libs.plugins.android.application)
}

configure<ApplicationExtension> {
    namespace = "io.github.adkimsm.cirno.probe"
    compileSdk = 37
    defaultConfig {
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
    flavorDimensions += "role"
    productFlavors {
        create("caller") {
            dimension = "role"
            applicationId = "io.github.adkimsm.cirno.probe.caller"
        }
        create("target") {
            dimension = "role"
            applicationId = "io.github.adkimsm.cirno.probe.target"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }
}
