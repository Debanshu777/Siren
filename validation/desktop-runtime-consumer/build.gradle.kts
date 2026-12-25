plugins {
    kotlin("jvm") version "2.4.21"
    application
}
val runtimeVersion = providers.gradleProperty("runtimeVersion").get()
require(runtimeVersion.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+")))
dependencies { implementation("io.github.debanshu777:siren-runtime-desktop:$runtimeVersion") }
application { mainClass.set("consumer.RuntimeCheckKt") }
