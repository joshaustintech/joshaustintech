plugins { java }

val lwjgl: String by project

dependencies {
    // compileOnly: each launcher supplies its own org.lwjgl
    compileOnly("org.lwjgl:lwjgl-opengl:$lwjgl")
    compileOnly("org.lwjgl:lwjgl-glfw:$lwjgl")
}

tasks.compileJava { options.release = 17 }
