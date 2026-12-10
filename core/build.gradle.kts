plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.10.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // The Java <-> Python end-to-end test runs when this points at server/voxshift_server.py
    environment("VOXSHIFT_SERVER_PY", System.getenv("VOXSHIFT_SERVER_PY") ?: "")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
