plugins { java }

evaluationDependsOn(":tools")

val lwjgl: String by project
val os = System.getProperty("os.name").lowercase()
val arm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
val natives = "natives-" + (if ("mac" in os) "macos" else if ("win" in os) "windows" else "linux") + if (arm) "-arm64" else ""

dependencies {
    implementation(project(":scene"))
    for (m in listOf("lwjgl", "lwjgl-opengl", "lwjgl-glfw")) {
        implementation("org.lwjgl:$m:$lwjgl")
        runtimeOnly("org.lwjgl:$m:$lwjgl:$natives")
    }
    runtimeOnly("com.github.usefulness:webp-imageio:0.11.0")
}

tasks.compileJava { options.release = 21 }

val map = project(":tools").tasks.named("bakeMap")

fun JavaExec.launcher() {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "chicago.DesktopMain"
    if ("mac" in os) jvmArgs("-XstartOnFirstThread")
    jvmArgs("-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
    inputs.files(map)
    val bin = map.map { it.outputs.files.singleFile.path }
    val variant = providers.gradleProperty("variant").orElse("B")
    argumentProviders.add { listOf(bin.get(), variant.get()) }
}

tasks.register<JavaExec>("run") {
    description = "Opens the scene in a native LWJGL window (-Pvariant=B)"
    launcher()
}

tasks.register<JavaExec>("banner") {
    description = "Renders one whole loop to banners/<variant>.avif (-Pvariant -Pwidth -Pheight -Pfps -Pkbps -Pgop); needs Chrome for its AV1 encoder"
    launcher()
    fun opt(name: String, default: String) = providers.gradleProperty(name).orElse(default)
    val out = rootProject.layout.projectDirectory.dir("banners").asFile.path
    val variant = opt("variant", "B"); val w = opt("width", "1692"); val h = opt("height", "528"); val fps = opt("fps", "24"); val q = opt("kbps", "200"); val gop = opt("gop", "48")
    argumentProviders.add { listOf("--banner", "$out/${variant.get()}.avif", w.get(), h.get(), fps.get(), q.get(), gop.get()) }
}

tasks.register<JavaExec>("stills") {
    description = "Writes PNG stills for checking (-Pdir=out -Pat=0,0.25,1 as loop fractions)"
    launcher()
    val dir = providers.gradleProperty("dir").orElse(layout.buildDirectory.dir("stills").map { it.asFile.path })
    val at = providers.gradleProperty("at").orElse("0,0.25,0.5,0.75,1")
    argumentProviders.add { listOf("--stills", dir.get(), "960", "300", at.get()) }
}

tasks.register<JavaExec>("climb") {
    description = "Scores banner settings for quality and size (-Ptry='av1:1692:528:12:40 webp:800:250:8:10')"
    launcher()
    jvmArgs("-Xmx8g")
    val dir = layout.buildDirectory.dir("climb").map { it.asFile.path }
    val candidates = providers.gradleProperty("try").orElse("webp:800:250:8:10 av1:1692:528:12:40")
    argumentProviders.add { listOf("--climb", dir.get(), candidates.get()) }
}
