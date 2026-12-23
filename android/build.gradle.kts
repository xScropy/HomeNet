plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.20" apply false
}

// Some Android tools on Windows fail on paths over 260 characters. "buildRoot" moves the output somewhere short.
val buildRoot = providers.gradleProperty("buildRoot").orNull
if (buildRoot != null) allprojects { layout.buildDirectory.set(file("$buildRoot/${if (this == rootProject) "root" else name}")) }
