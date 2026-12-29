rootProject.name = "tools-root"
include("ADO")
include("anonymizer")
include("bitbucket")

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("./libs.versions.toml"))
        }
    }
}


