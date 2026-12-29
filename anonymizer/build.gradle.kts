plugins {
    application
}

dependencies {
    implementation(libs.jacksonDatabind)

    testImplementation(platform(libs.junitBom))
    testImplementation(libs.junitJupiter)
}

tasks.test {
    useJUnitPlatform()
}

application {
    mainClass.set("com.tsasfalvi.tools.anonymizer.Main")
}

tasks.run.configure {
    workingDir = rootProject.projectDir
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = "com.tsasfalvi.tools.anonymizer.Main"
    }
}
