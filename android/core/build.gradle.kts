// Module 100 % Kotlin/JVM : protocole, cryptographie, files d'attente, politiques.
// Aucune dépendance Android -> testable sur n'importe quelle JVM (CI, poste de dev).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
    // Écrit les vecteurs de test partagés avec Swift.
    systemProperty("poignet.vectorsOut", rootProject.file("../protocol/test-vectors.json").absolutePath)
}
