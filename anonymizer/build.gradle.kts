plugins {
    application
    `java-library`
}

dependencies {
    // api: strategies in other repos compile against Jackson transitively
    api(libs.jacksonDatabind)

    testImplementation(platform(libs.junitBom))
    testImplementation(libs.junitJupiter)
}

tasks.test {
    useJUnitPlatform()
}

application {
    mainClass.set("toolsroot.anonymizer.Main")
}

tasks.run.configure {
    workingDir = rootProject.projectDir
}

tasks.jar {
    // distinct base name so an "anonymizer" jar from another repo fits into the same distribution lib/ dir
    archiveBaseName.set("anonymizer-core")
    manifest {
        attributes["Main-Class"] = "toolsroot.anonymizer.Main"
    }
}
