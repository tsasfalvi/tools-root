rootProject.name = "tools-root"
include("ADO")
include("anonymizer")
include("bitbucket")
include("metabase")
include("opensearch")
include("sentry")
include("mcp-cli")

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("./libs.versions.toml"))
        }
    }
}


