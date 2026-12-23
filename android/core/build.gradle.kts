plugins { id("org.jetbrains.kotlin.jvm"); id("org.jetbrains.kotlin.plugin.serialization") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test-junit"))
}
tasks.test { systemProperty("vectors", rootDir.resolve("../shared/vectors").absolutePath); inputs.dir("../../shared/vectors") }
// Syncs a small in-memory device with a real one: used to check Kotlin against the C# implementation.
tasks.register<JavaExec>("syncPeer") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("net.homenet.core.SyncPeerKt")
}
