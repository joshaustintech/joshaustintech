plugins { java }

dependencies {
    implementation("org.locationtech.jts:jts-core:1.20.0")
    implementation("com.google.code.gson:gson:2.15.0")
}

tasks.compileJava { options.release = 21 }

val query = rootProject.layout.projectDirectory.file("map/chicago.ql")
val raw = rootProject.layout.projectDirectory.file("map/chicago.osm.json.gz")

// Not part of the normal build: the downloaded snapshot is kept so builds are repeatable and work offline.
tasks.register<JavaExec>("fetchMap") {
    description = "Downloads a fresh OpenStreetMap snapshot into map/"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "chicago.tools.FetchMap"
    args(query.asFile.path, raw.asFile.path)
}

tasks.register<JavaExec>("bakeMap") {
    description = "Turns the OpenStreetMap snapshot into the low-poly mesh chicago.bin"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "chicago.tools.BakeMap"
    val out = layout.buildDirectory.file("map/chicago.bin")
    inputs.files(query, raw); outputs.file(out); outputs.cacheIf { true }
    args(raw.asFile.path, query.asFile.path, out.get().asFile.path)
}
