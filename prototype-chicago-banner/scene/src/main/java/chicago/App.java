package chicago;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import org.lwjgl.opengl.GL;

/** PROTOTYPE. An ordinary LWJGL window + main loop; runs unchanged on desktop and in the browser. */
public final class App {
    public static void run(ByteBuffer map, IntUnaryOperator variant, Consumer<String> status) {
        if (!glfwInit()) throw new IllegalStateException("GLFW init failed");
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        glfwWindowHint(GLFW_SAMPLES, 4);
        long window = glfwCreateWindow(1280, 400, "Chicago", 0, 0);
        if (window == 0) throw new IllegalStateException("No window");
        glfwMakeContextCurrent(window);
        GL.createCapabilities();
        glfwSwapInterval(1);
        Scene scene = new Scene(map);
        int[] w = new int[1], h = new int[1];
        double mark = glfwGetTime(); int frames = 0, current = 0;
        while (!glfwWindowShouldClose(window)) {
            glfwGetFramebufferSize(window, w, h);
            current = Math.floorMod(variant.applyAsInt(current), Scene.VARIANTS.length);
            Variant v = Scene.VARIANTS[current];
            double now = glfwGetTime();
            float t = (float) (now / v.period() % 1);
            scene.draw(current, t, w[0], h[0]);
            glfwSwapBuffers(window);
            glfwPollEvents();
            frames++;
            if (now - mark > .5) {
                status.accept((char) ('A' + current) + " (" + v.name() + ") · " + Math.round(frames / (now - mark)) + " fps · " + scene.drawCalls
                    + " draw calls · " + scene.triangles / 1000 + "k triangles · " + w[0] + "×" + h[0] + " · loop " + Math.round(t * v.period()) + "/" + (int) v.period() + " s");
                mark = now; frames = 0;
            }
        }
        glfwTerminate();
    }
}
