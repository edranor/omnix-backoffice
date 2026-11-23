plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

dependencies {
    implementation(project(":backoffice-core"))
    implementation(libs.slf4j.nop)
    testImplementation(libs.kotlin.testJunit)
}

application {
    mainClass.set("org.edranor.omnix.backoffice.daemon.HeadlessMainKt")
}
