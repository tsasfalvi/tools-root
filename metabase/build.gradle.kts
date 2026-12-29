plugins {
    alias(libs.plugins.springBootPlugin)
    alias(libs.plugins.springBootDependencyManagementPlugin)
}

dependencyManagement {
    imports {
        mavenBom(libs.springAiBom.get().toString())
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation(libs.springAiMcpServerWebMvc)
    implementation("org.yaml:snakeyaml")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("com.mysql:mysql-connector-j")
}

tasks.bootJar {
    archiveFileName.set("metabase-mcp-server.jar")
}
