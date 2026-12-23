plugins {
    kotlin("jvm")
}
dependencies {
    // Filament Java bindings (core) & libGDX core/audio
    implementation("com.google.android.filament:filament-java:1.53.4")
    implementation("com.badlogicgames.gdx:gdx:1.12.1")
}
kotlin {
    jvmToolchain(17)
}
