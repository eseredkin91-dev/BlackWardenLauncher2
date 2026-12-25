import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

repositories {
    mavenCentral()
    google()
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}

compose.desktop {
    application {
        mainClass = "ru.blackwarden.launcher.MainKt"

        nativeDistributions {
            targetFormats(
                TargetFormat.Msi,
                TargetFormat.Exe,
                TargetFormat.Dmg,
                TargetFormat.Deb,
                TargetFormat.Rpm
            )

            packageName = "BlackWardenLauncher"
            // только цифры и точки, без букв и дефисов (требование jpackage)
            packageVersion = "1.0.1"
            vendor = "BlackWarden"
            description = "BlackWarden Launcher"

            // включаем все модули JDK — без сюрпризов «class not found» у игроков
            includeAllModules = true

            windows {
                iconFile.set(project.file("src/main/resources/icon.ico"))
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
            }
            macOS {
                iconFile.set(project.file("src/main/resources/icon.icns"))
                bundleID = "ru.blackwarden.launcher"
            }
            linux {
                iconFile.set(project.file("src/main/resources/icon.png"))
                debMaintainer = "admin@blackwarden.ru"
            }
        }
    }
}
