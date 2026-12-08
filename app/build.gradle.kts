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

    buildTypes {
        release {
            isMinifyEnabled = false
            // Assinado com a chave de debug para instalar direto no próprio celular.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
