import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":backoffice-core"))
    implementation(project(":backoffice-ui"))

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
    implementation(libs.slf4j.nop)
}

compose.desktop {
    application {
        mainClass = "org.edranor.omnix.backoffice.MainKt"

        buildTypes.release.proguard {
            configurationFiles.from(project.file("proguard-rules.pro"))
        }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Omnix BackOffice"
            packageVersion = providers.gradleProperty("app.version").get().substringBefore("-")
            description = "Commercial Operations, Fulfillment, Accounting & Storefront CMS Desk for the Omnix Ecosystem"
            copyright = "© 2026 Robert Scott. Licensed under GPL-3.0-or-later."
            vendor = "Edranor"

            modules(
                "java.sql",
                "java.naming",
                "java.management",
                "java.instrument",
                "java.logging",
                "java.desktop",
                "java.prefs",
                "jdk.crypto.ec",
                "jdk.crypto.cryptoki",
                "jdk.unsupported",
                "jdk.zipfs",
            )

            linux {
                packageName = "omnix-backoffice"
                menuGroup = "Office"
                appCategory = "Office"
                shortcut = true
                iconFile.set(project.file("src/main/resources/icons/omnix-backoffice.png"))
            }

            macOS {
                bundleID = "org.edranor.omnix.backoffice"
                dockName = "Omnix BackOffice"
                appCategory = "public.app-category.business"
                iconFile.set(project.file("src/main/resources/icons/omnix-backoffice.icns"))
            }

            windows {
                menuGroup = "Omnix"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f4b2c9e-5d1a-4e7b-9c3f-6a2e1d8b4f09"
                iconFile.set(project.file("src/main/resources/icons/omnix-backoffice.ico"))
            }
        }
    }
}