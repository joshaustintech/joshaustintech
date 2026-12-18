pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }

rootProject.name = "prototype-chicago-banner"
// scene = all the rendering code, compiled against real LWJGL 3; desktop runs it natively;
// web runs the same bytecode through TeaVM with org.lwjgl.* backed by WebGL2; tools = map fetch, bake, benchmark.
include("scene", "desktop", "web", "tools")
