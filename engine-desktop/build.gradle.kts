plugins {
    kotlin("jvm")
    application
}
dependencies {
    implementation(project(":engine-core"))
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.12.1")
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:1.12.1:natives-desktop")
}
application {
    mainClass.set("MainKt")
}
kotlin {
    jvmToolchain(17)
}
