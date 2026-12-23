plugins {
    kotlin("jvm") version "2.0.21"
    application
}

sourceSets {
    main {
        kotlin.srcDirs("src/main/kotlin")
        kotlin.exclude("com/engine/app/MainActivity.kt")
    }
}

dependencies {
    implementation("com.google.android.filament:filament-java:1.53.4")
    implementation("com.badlogicgames.gdx:gdx:1.12.1")
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.12.1")
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:1.12.1:natives-desktop")
}

application {
    mainClass.set("MainKt")
}

kotlin {
    jvmToolchain(17)
}
