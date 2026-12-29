plugins {
    application
}

dependencies {
    implementation(libs.jacksonDatabind)
}

application {
    mainClass.set("toolsroot.mcpcli.Main")
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = "toolsroot.mcpcli.Main"
    }
}

