plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.muldon.bloqueiosite"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.muldon.bloqueiosite"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }

    // Chave fixa: assim cada APK novo instala por cima do anterior.
    // (App de uso pessoal; a senha fica no repositório de propósito.)
    signingConfigs {
        create("fixa") {
            storeFile = file("bloqueio.keystore")
            storePassword = "bloqueio123"
            keyAlias = "bloqueio"
            keyPassword = "bloqueio123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fixa")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixa")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
