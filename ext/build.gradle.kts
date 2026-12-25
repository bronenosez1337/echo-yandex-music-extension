plugins {
    id("java-library")
    id("maven-publish")
    alias(libs.plugins.gradle.shadow)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinx.serialization)
}

dependencies {
    compileOnly(libs.echo.common)
    compileOnly(libs.kotlin.stdlib)
    testImplementation(libs.junit)
    testImplementation(libs.echo.common)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

// Published extensions are built with assembleDebug too; diagnostics are opt-in.
val extensionDiagnostics = providers.gradleProperty("extensionDiagnostics").map { it == "true" }.orElse(false)
val clipDiagnostics = providers.gradleProperty("clipDiagnostics").map { it == "true" }.orElse(false)
val clipDiagnosticsSources = layout.buildDirectory.dir("generated/sources/clipDiagnostics/kotlin")
val generateClipDiagnostics = tasks.register("generateClipDiagnostics") {
    inputs.property("clipEnabled", clipDiagnostics)
    inputs.property("extensionEnabled", extensionDiagnostics)
    outputs.dir(clipDiagnosticsSources)
    doLast {
        val file = clipDiagnosticsSources.get().file("ClipDiagnosticsConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package dev.brahmkshatriya.echo.extension.api\n\n" +
                "internal const val CLIP_DIAGNOSTICS_ENABLED = ${clipDiagnostics.get()}\n" +
                "internal const val EXTENSION_DIAGNOSTICS_ENABLED = ${extensionDiagnostics.get()}\n"
        )
    }
}
kotlin.sourceSets.named("main") {
    kotlin.srcDir(files(clipDiagnosticsSources).builtBy(generateClipDiagnostics))
}

// Extension properties goto `gradle.properties` to set values

val extType: String by project
val extId: String by project
val extClass: String by project

val extIconUrl: String? by project
val extName: String by project
val extDescription: String? by project

val extAuthor: String by project
val extAuthorUrl: String? by project

val extRepoUrl: String? by project
val extUpdateUrl: String? by project

val gitHash = execute("git", "rev-parse", "HEAD").take(7)
val gitCount = execute("git", "rev-list", "--count", "HEAD").toInt()
val verCode = gitCount
val verName = "v$gitHash"

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            groupId = "dev.brahmkshatriya.echo.extension"
            artifactId = extId
            version = verName

            from(components["java"])
        }
    }
}

tasks {
    shadowJar {
        archiveBaseName.set(extId)
        archiveVersion.set(verName)
        manifest {
            attributes(
                mapOf(
                    "Extension-Id" to extId,
                    "Extension-Type" to extType,
                    "Extension-Class" to extClass,

                    "Extension-Version-Code" to verCode,
                    "Extension-Version-Name" to verName,

                    "Extension-Icon-Url" to extIconUrl,
                    "Extension-Name" to extName,
                    "Extension-Description" to extDescription,

                    "Extension-Author" to extAuthor,
                    "Extension-Author-Url" to extAuthorUrl,

                    "Extension-Repo-Url" to extRepoUrl,
                    "Extension-Update-Url" to extUpdateUrl
                )
            )
        }
    }
}

fun execute(vararg command: String): String = providers.exec {
    commandLine(*command)
}.standardOutput.asText.get().trim()