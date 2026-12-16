// DEV-001: backend build. Versions follow the architecture document (Java 25 LTS, Spring Boot 4.2).
// Not yet compiled: this workspace cannot reach Maven Central. Run ./gradlew build once it can.
plugins {
    java
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "in.amracare"
version = "0.1.0-SNAPSHOT"

// Java 25 in production; `-PjavaVersion=21` builds on a machine that only has JDK 21.
java { toolchain { languageVersion = JavaLanguageVersion.of((findProperty("javaVersion") ?: "25").toString().toInt()) } }

repositories { mavenCentral() }

extra["springModulithVersion"] = "2.2.0"   // 2.2 pairs with Boot 4.2 (2.0 breaks RabbitMQ externalization)

dependencyManagement {
    imports { mavenBom("org.springframework.modulith:spring-modulith-bom:${property("springModulithVersion")}") }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.3.0")  // OpenAPI description (DEV-013)   // Boot 4: RestClient.Builder bean (Gotenberg, WhatsApp)
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")   // DEV-016: /actuator/prometheus on the private management port
    implementation("org.springframework.boot:spring-boot-starter-aspectj")   // @ClinicalRead (DEV-008)
    implementation("org.thymeleaf:thymeleaf")                                 // PDF document templates (DEV-012), used standalone
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springframework.modulith:spring-modulith-starter-jdbc")   // event publication table (outbox)
    implementation("org.springframework.modulith:spring-modulith-events-amqp")    // sends @Externalized events to RabbitMQ
    implementation("org.springframework.boot:spring-boot-starter-rabbitmq")   // Boot 4: classic RabbitMQ (starter-amqp is AMQP 1.0)
    implementation("org.springframework.boot:spring-boot-starter-flyway")   // Boot 4: Flyway auto-config lives in its own starter
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-rabbitmq")
    testImplementation("org.apache.pdfbox:pdfbox:3.0.8")                     // reads and rasterises PDFs in document tests
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }   // CI logs show each test, so a skipped AppStartupIT is visible
}

// DEV-016: fixed name for the container image (backend/Dockerfile).
tasks.bootJar { archiveFileName = "amracare-backend.jar" }
tasks.jar { enabled = false }
