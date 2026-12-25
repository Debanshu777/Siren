import com.vanniktech.maven.publish.JavaLibrary

plugins {
    `java-library`
    id("com.vanniktech.maven.publish")
    signing
}

group = "io.github.debanshu777"
version = providers.gradleProperty("sirenRuntimeVersion").get()
description = "Siren JVM inference runtime for Linux, macOS and Windows on x64 and arm64"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

val prepareRuntime = rootProject.tasks.named<PrepareJvmRuntime>("prepareJvmRuntime")
// Use output directories directly. Putting binaries into the source resource tree
// would also put all six native runtimes into the published sources archive.
sourceSets.main {
    output.dir(prepareRuntime.flatMap { it.embeddedClassesDirectory })
    output.dir(prepareRuntime.flatMap { it.resourcesDirectory })
}

mavenPublishing {
    configure(JavaLibrary())
    publishToMavenCentral()
    signAllPublications()
    coordinates(group.toString(), project.name, version.toString())
}

// This module repackages upstream binaries and defines no public Java API.
tasks.named<Jar>("sourcesJar") {
    from("build.gradle.kts")
    from(rootProject.file("buildSrc/src/main/kotlin/PrepareJvmRuntime.kt"))
}
tasks.named<org.gradle.jvm.tasks.Jar>("emptyJavadocJar") { from("src/javadoc") }

apply(from = rootProject.file("gradle/sdk-publishing.gradle.kts"))
