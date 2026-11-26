import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

abstract class GenerateBuildVersionTask : DefaultTask() {
    @get:Input
    abstract val appVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val versionValue = appVersion.get()
        val outFile = outputDir.file("org/edranor/omnix/backoffice/BackofficeBuildVersion.kt").get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            package org.edranor.omnix.backoffice

            internal object BackofficeBuildVersion {
                const val VERSION: String = "$versionValue"
            }
            """.trimIndent() + "\n",
        )
    }
}

val generateBuildVersion = tasks.register<GenerateBuildVersionTask>("generateBuildVersion") {
    appVersion.set(providers.gradleProperty("app.version"))
    outputDir.set(layout.buildDirectory.dir("generated/source/buildVersion/commonMain/kotlin"))
}

kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()
    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateBuildVersion)
            dependencies {
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.zxing.core)
            implementation(libs.zxing.javase)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}
