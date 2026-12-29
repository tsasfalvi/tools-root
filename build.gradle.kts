plugins {
    java
}

allprojects {
    group = "com.tsasfalvi"
    version = "0.0.1"
}

subprojects {
    apply(plugin = "java")

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    repositories {
        mavenCentral()
    }

    val libs = rootProject.extensions.getByType<VersionCatalogsExtension>().named("libs")

    dependencies {
        add("testImplementation", platform(libs.findLibrary("junitBom").get()))
        add("testImplementation", libs.findLibrary("junitJupiter").get())
        add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
        add("testImplementation", platform(libs.findLibrary("mockitoBom").get()))
        add("testImplementation", libs.findLibrary("mockitoJunitJupiter").get())
        add("testImplementation", libs.findLibrary("assertjCore").get())
    }

    tasks.withType<Test> {
        useJUnitPlatform()
    }
}
