import java.util.concurrent.Callable

// SDK and runtime coordinates use the same license, signing policy and staging repository.
configure<PublishingExtension> {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set(when (project.name) {
                "siren" -> "Siren"
                "siren-core" -> "Siren Core"
                "siren-runtime-desktop" -> "Siren Desktop Runtime"
                "siren-runtime-mobile" -> "Siren Mobile Runtime"
                else -> error("Unknown Siren publication: ${project.name}")
            })
            description.set(project.description)
            url.set("https://github.com/Debanshu777/Siren")
            inceptionYear.set("2026")
            licenses {
                license { name.set("MIT"); url.set("https://opensource.org/license/mit") }
                if (project.name.startsWith("siren-runtime-")) {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0")
                        comments.set("Sherpa and related components. See the embedded third-party notices and source availability information for each bundled component.")
                    }
                }
            }
            developers { developer { id.set("debanshu777"); name.set("Debanshu Datta"); url.set("https://github.com/Debanshu777") } }
            scm {
                url.set("https://github.com/Debanshu777/Siren")
                connection.set("scm:git:https://github.com/Debanshu777/Siren.git")
                developerConnection.set("scm:git:ssh://git@github.com/Debanshu777/Siren.git")
            }
        }
    }
    repositories { maven { name = "staging"; url = uri(rootProject.layout.buildDirectory.dir("staging-repository")) } }
}

// The manual workflow also signs into a local repository before reserving a tag.
// Ordinary local staging remains unsigned. Central always requires signing.
val signedPreflight = providers.gradleProperty("sirenSigningPreflight").map { it.toBooleanStrict() }.orElse(false)
configure<SigningExtension> {
    setRequired(Callable {
        signedPreflight.get() || gradle.taskGraph.allTasks.any { it.name.contains("MavenCentral", ignoreCase = true) }
    })
}

// Guard aggregate and direct Central commands; unsigned local staging remains independent.
tasks.matching { it.name.contains("MavenCentral") }.configureEach {
    dependsOn(rootProject.tasks.named("verifyNativeRedistribution"))
}
