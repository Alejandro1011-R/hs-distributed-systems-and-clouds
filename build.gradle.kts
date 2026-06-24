plugins {
    application
    java
}

group = "com.coffeeplace"
version = "1.0.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.19.0")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.19.0")
    implementation("info.picocli:picocli:4.7.7")
    implementation("org.apache.commons:commons-csv:1.14.0")
    implementation("org.postgresql:postgresql:42.7.7")
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")

    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass = "com.coffeeplace.importer.PaymentImporterApplication"
}

tasks.register<JavaExec>("runLoadBalancer") {
    group = "application"
    description = "Runs the HTTP 302 redirect load balancer."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "com.coffeeplace.loadbalancer.RedirectLoadBalancerApplication"
}

tasks.register<JavaExec>("runOrderAhead") {
    group = "application"
    description = "Runs the durable order-ahead workflow server."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "com.coffeeplace.importer.PaymentImporterApplication"
    args("order-ahead")
}

tasks.test {
    useJUnitPlatform()
}
