plugins {
    java
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Runs inside the target application JVM; Java 8 applications are supported too.
    options.release = 8
    options.compilerArgs.add("-Xlint:-options")
}

tasks.jar {
    archiveFileName = "staticvalues-agent.jar"
    manifest {
        attributes(
            "Premain-Class" to "com.optona.staticvalues.agent.Launcher",
            "Agent-Class" to "com.optona.staticvalues.agent.Launcher",
        )
    }
}
