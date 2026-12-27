plugins {
    // AGP 9 has Kotlin built in; the Compose compiler plugin must match its Kotlin version.
    id("com.android.application") version "9.5.2" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
