import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlinSerialization)
}

group = "com.annie.appianway"
version = "1.0.0"

application {
    mainClass = "com.annie.appianway.server.MainKt"
}

// `./gradlew :server:buildFatJar`: build/libs/appianway-server.jar.
ktor {
    fatJar {
        archiveFileName.set("appianway-server.jar")
    }
}

val websiteFiles = rootProject.layout.projectDirectory.dir("webApp/build/dist/composeWebCompatibility/productionExecutable")

val bundleWebsite by tasks.registering(Sync::class) {
    dependsOn(":webApp:composeCompatibilityBrowserDistribution")
    from(websiteFiles) {
        exclude("**/*.map")
    }
    into(layout.buildDirectory.dir("website/web"))
}

tasks.named<Jar>("shadowJar") {
    dependsOn(bundleWebsite)
    from(layout.buildDirectory.dir("website"))
}

// For testing: `./gradlew :server:run` keeps data under build/
tasks.named<JavaExec>("run") {
    val site = websiteFiles.asFile
    val home = layout.buildDirectory.dir("run").get().asFile
    workingDir = home
    doFirst {
        home.mkdirs()
        if (File(site, "index.html").isFile) environment("APPIANWAY_WEB", site.path)
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.serverCore)
    implementation(libs.ktor.serverNetty)
    implementation(libs.ktor.serverAuth)
    implementation(libs.ktor.serverStatusPages)
    implementation(libs.ktor.serverRateLimit)
    implementation(libs.ktor.serverCompression)
    implementation(libs.ktor.serverAutoHeadResponse)
    implementation(libs.ktor.serverConditionalHeaders)
    implementation(libs.ktor.serverDefaultHeaders)
    implementation(libs.ktor.serverCallLogging)
    implementation(libs.logback)
    implementation(libs.sqlite.jdbc)
    implementation(libs.bouncycastle)    // Argon2id

    testImplementation(libs.ktor.serverTestHost)
    testImplementation(libs.kotlin.testJunit)
    testImplementation(libs.kotlinx.coroutines.test)
}
