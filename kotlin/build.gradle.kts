import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	kotlin("jvm") version "2.2.10"
	`maven-publish`
}

group = "io.github.yomitsuapp"
version = "1.0.0"

repositories {
	mavenCentral()
}

java {
	sourceCompatibility = JavaVersion.VERSION_17
	targetCompatibility = JavaVersion.VERSION_17
	withSourcesJar()
}

kotlin {
	compilerOptions {
		jvmTarget.set(JvmTarget.JVM_17)
	}
}

dependencies {
	implementation("com.squareup.okhttp3:okhttp:5.1.0")
	implementation("org.json:json:20240303")
	implementation("org.jsoup:jsoup:1.18.3")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

	testImplementation(kotlin("test"))
	testImplementation("junit:junit:4.13.2")
	testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

publishing {
	publications {
		create<MavenPublication>("mavenJava") {
			from(components["java"])
			artifactId = "yomitsu-translate"
		}
	}
}

tasks.test {
	systemProperty("translate.live", System.getProperty("translate.live", "false"))
}
