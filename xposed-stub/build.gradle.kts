// compileOnly stubs for the Xposed API. LSPosed supplies the real classes at runtime.
plugins {
    id("java-library")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
