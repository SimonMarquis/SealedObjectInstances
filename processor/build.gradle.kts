/*
 * Copyright (C) 2023 Simon Marquis
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import org.gradle.api.attributes.java.TargetJvmVersion
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    id("kotlin-jvm")
    id("spotless-convention")
    alias(libs.plugins.dokka)
    alias(libs.plugins.dokka.javadoc)
    alias(libs.plugins.nmcp)
    alias(libs.plugins.nmcp.aggregation)
    `maven-publish`
    signing
}

kotlin {
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()
}

/*
 * kotlin-compile-testing (test dependency) publishes JVM 17+ variants since 0.15.0.
 * Keep the library itself at JVM 11 for consumers, but let the test classpaths
 * resolve the 17+ test dependency.
 */
configurations.named("testCompileClasspath") {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17)
}
configurations.named("testRuntimeClasspath") {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17)
}

val sourcesJar = tasks.register("sourcesJar", Jar::class) {
    group = "publishing"
    description = "A JAR containing the main sources."
    from(sourceSets.main.get().allSource)
    archiveClassifier = "sources"
}

val javadocJar = tasks.register("javadocJar", Jar::class) {
    group = "publishing"
    description = "A JAR containing the Javadoc."
    from(tasks.javadoc)
    archiveClassifier = "javadoc"
}

dokka {
    moduleName.set("SealedObjectInstances")
    dokkaPublications.html {
        outputDirectory.fileValue(rootDir.resolve("build/dokka"))
    }
    dokkaPublications.javadoc {
        outputDirectory.fileValue(rootDir.resolve("build/javadoc"))
    }
}

val dokkaJavadocJar = tasks.register("dokkaJavadocJar", Jar::class) {
    group = "publishing"
    description = "A JAR containing the Dokka-generated Javadoc."
    from(tasks.dokkaGeneratePublicationJavadoc.flatMap { it.outputDirectory })
    archiveClassifier = "javadoc"
}

val dokkaHtmlJar = tasks.register("dokkaHtmlJar", Jar::class) {
    group = "publishing"
    description = "A JAR containing the Dokka-generated HTML documentation."
    from(tasks.dokkaGeneratePublicationHtml.flatMap { it.outputDirectory })
    archiveClassifier = "html-docs"
}

publishing {
    repositories {
        mavenLocal {
            url = uri(rootDir.resolve("build/.m2/repository"))
        }
        maven {
            name = "GitHub"
            url = uri("https://maven.pkg.github.com/SimonMarquis/SealedObjectInstances")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
    publications {
        register<MavenPublication>("SealedObjectInstances") {
            artifactId = project.property("artifactId") as String
            from(components.named("kotlin").get())
            artifact(sourcesJar)
            artifact(dokkaJavadocJar)
            artifact(dokkaHtmlJar)
            pom {
                name = "SealedObjectInstances"
                description = "A Kotlin Symbol Processor to list sealed object instances."
                url = "https://github.com/SimonMarquis/SealedObjectInstances"
                licenses {
                    license {
                        name = "Apache-2.0 license"
                        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                    }
                }
                developers {
                    developer {
                        name = "Simon Marquis"
                        email = "contact@simon-marquis.fr"
                    }
                }
                scm {
                    url = "https://github.com/SimonMarquis/SealedObjectInstances"
                }
            }
        }
    }
}

/* https://docs.gradle.org/current/userguide/signing_plugin.html */
signing {
    val signingKey: String? = project.findProperty("signingKey") as String?
    val signingPassword: String? = project.findProperty("signingPassword") as String?
    if (signingKey == null || signingPassword == null) return@signing
    useInMemoryPgpKeys(signingKey, signingPassword)
    sign(publishing.publications)
    isRequired = true
}

nmcpAggregation {
    centralPortal {
        username = System.getenv("CENTRAL_PORTAL_USERNAME")
        password = System.getenv("CENTRAL_PORTAL_PASSWORD")
        publishingType = "AUTOMATIC"
    }
}

val isSnapshotVersion = version.toString().endsWith("-SNAPSHOT")
tasks.publish.configure {
    if (isSnapshotVersion) {
        dependsOn("publishAggregationToCentralSnapshots")
    } else {
        dependsOn("publishAggregationToCentralPortal")
    }
}

dependencies {
    compileOnly(libs.ksp.api)
    compileOnly(libs.kotlin.reflect)
    kspTest(projects.processor)
    testRuntimeOnly(libs.junit.runtime)
    testImplementation(libs.ksp.api)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit.api)
    testImplementation(libs.kotlin.compileTestingKsp)
    testImplementation(libs.kotlin.reflect)
}
