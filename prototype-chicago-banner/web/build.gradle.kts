import org.teavm.gradle.api.OptimizationLevel

plugins {
    java
    id("org.teavm") version "0.17.1"
}

evaluationDependsOn(":tools")

dependencies {
    implementation(project(":scene"))
    implementation(teavm.libs.jsoApis)
}

tasks.compileJava { options.release = 17 }

teavm.js {
    mainClass = "chicago.WebMain"
    targetFileName = "chicago.js"
    asyncEnabled = true          // lets the ordinary blocking LWJGL loop wait for the next animation frame
    obfuscated = true
    optimization = OptimizationLevel.AGGRESSIVE
}

val site by tasks.registering(Sync::class) {
    description = "Assembles the finished web page in web/build/site"
    from("src/main/webapp")
    from(tasks.generateJavaScript) { include("**/chicago.js"); eachFile { path = name }; includeEmptyDirs = false }
    from(project(":tools").tasks.named("bakeMap"))
    into(layout.buildDirectory.dir("site"))
}

tasks.assemble { dependsOn(site) }

tasks.register<Exec>("serve") {
    description = "Serves the page at http://localhost:8093"
    dependsOn(site)
    commandLine(File(System.getProperty("java.home"), "bin/java").path, "-m", "jdk.httpserver", "-b", "127.0.0.1", "-p", "8093", "-d", site.get().destinationDir.path)
}

tasks.register<JavaExec>("bench") {
    description = "Measures frame rate and frame cost in headless Chrome (-Plabel)"
    dependsOn(site)
    classpath = project(":tools").extensions.getByType<SourceSetContainer>()["main"].runtimeClasspath
    mainClass = "chicago.tools.Bench"
    args(site.get().destinationDir.path, providers.gradleProperty("label").getOrElse("current"))
}
