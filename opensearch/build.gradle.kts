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
}

tasks.bootJar {
    archiveFileName.set("opensearch-mcp-server.jar")
}
