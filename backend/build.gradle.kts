plugins {
    kotlin("jvm") version "2.3.21"
    // Spring creates subclasses of our classes at runtime (e.g. for @Transactional).
    // Kotlin classes are `final` by default, so this plugin makes Spring-annotated classes `open`.
    kotlin("plugin.spring") version "2.3.21"
    // JPA needs every entity to have an empty constructor; this plugin generates one for @Entity classes.
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.1.1"
    // Lets us write dependencies without versions: Spring Boot picks versions that are tested together.
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.splitapp"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    // Web server (embedded Tomcat) + @RestController + JSON
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Teaches the JSON library (Jackson) about Kotlin data classes, default values and nullability
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // Bean Validation (@NotBlank, @Email, @Size...) for request DTOs, checked with @Valid
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // Spring Security: every request passes through a filter chain that decides who may call what.
    // The OAuth2 resource server part reads "Authorization: Bearer <JWT>" headers and verifies the token.
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    // Sending emails over SMTP (verification and password reset links)
    implementation("org.springframework.boot:spring-boot-starter-mail")
    // Reads our controllers and DTOs and serves an OpenAPI description at /v3/api-docs plus a clickable
    // Swagger UI at /swagger-ui.html. Not managed by Spring Boot, so the version is ours to pick:
    // 3.1.x is the line built for Spring Boot 4.1 (3.2.x already targets 4.2).
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.1.1")
    // springdoc still reads classes through Jackson 2 (our API itself uses Jackson 3). Without Jackson 2's
    // Kotlin module it can't see that `val amount: Long` is required and `val note: String?` is optional.
    runtimeOnly("com.fasterxml.jackson.module:jackson-module-kotlin")

    // Database: JPA/Hibernate (objects <-> tables), Flyway (runs our SQL migrations), PostgreSQL driver
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        // Treat Spring's @Nullable annotations as real Kotlin nullability (String? vs String)
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

// Hibernate also creates subclasses of entities (for lazy loading), so they must be `open` too.
allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
