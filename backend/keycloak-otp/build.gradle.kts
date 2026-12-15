// Keycloak extension (SPI): login by mobile number with a one-time code sent through the AmraCare backend.
// Built as a plain jar and copied into Keycloak's /opt/keycloak/providers. Keycloak 26 runs on Java 21.
plugins { java }

group = "in.amracare"
version = "0.1.0"

repositories { mavenCentral() }

val keycloakVersion = "26.4.7"   // must match the Keycloak image (infra/compose.yaml)

java { toolchain { languageVersion = JavaLanguageVersion.of((findProperty("javaVersion") ?: "25").toString().toInt()) } }
tasks.withType<JavaCompile> { options.release = 21 }

dependencies {
    compileOnly("org.keycloak:keycloak-server-spi:$keycloakVersion")
    compileOnly("org.keycloak:keycloak-server-spi-private:$keycloakVersion")
    compileOnly("org.keycloak:keycloak-services:$keycloakVersion")
    compileOnly("org.keycloak:keycloak-core:$keycloakVersion")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("org.testcontainers:testcontainers:2.0.5")
}

tasks.jar { archiveFileName = "amracare-keycloak-otp.jar" }

tasks.test {
    useJUnitPlatform()
    dependsOn(tasks.jar)
    systemProperty("amracare.extensionJar", tasks.jar.get().archiveFile.get().asFile.absolutePath)
    systemProperty("amracare.realmFile", rootProject.file("../infra/keycloak/amracare-realm.json").absolutePath)
    systemProperty("amracare.keycloakVersion", keycloakVersion)
    testLogging { events("passed", "skipped", "failed") }
}
