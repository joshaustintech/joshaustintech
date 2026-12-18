package chicago;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

/**
 * PROTOTYPE. Native LWJGL launcher.
 *   map.bin B                                          opens a window
 *   map.bin B --banner out.avif width height fps kbps gop  renders one whole loop to an endlessly repeating image
 *   map.bin B --stills dir width height 0,0.5,1            writes PNGs at those loop fractions
 *   map.bin B --climb dir "candidate candidate"            scores banner settings, see Climb
 */
public final class DesktopMain {
    private static int W, H, ms, flat;
    private static ByteBuffer px;

    public static void main(String[] a) throws Exception {
        ByteBuffer map = ByteBuffer.wrap(Files.readAllBytes(Path.of(a[0])));
        int v = a[1].charAt(0) - 'A';
        if (a.length == 2) { App.run(map, c -> v, System.out::println); return; }
        if (a[2].equals("--climb")) {
            Scene scene = offscreen(map, Climb.RW, Climb.RH);
            Climb.run((t, w, h) -> { size(w, h); return shrink(render(scene, v, t)); }, Scene.period(v), a[4].split(" "), Path.of(a[3]));
            glfwTerminate(); return;
        }
        int w = Integer.parseInt(a[4]), h = Integer.parseInt(a[5]);
        Scene scene = offscreen(map, w, h);
        if (a[2].equals("--stills")) {
            new File(a[3]).mkdirs();
            for (String at : a[6].split(",")) ImageIO.write(shrink(render(scene, v, Float.parseFloat(at))), "png", new File(a[3], (char) ('A' + v) + "-" + at + ".png"));
        } else {
            int fps = Integer.parseInt(a[6]), n = Math.round(Scene.period(v) * fps), kbps = Integer.parseInt(a[7]), gop = Integer.parseInt(a[8]);
            // the GPU renders in order on this thread, conversion fans out, and Chrome collects frames as it encodes; the backlog is bounded
            int threads = Math.max(2, Runtime.getRuntime().availableProcessors() - 2); Semaphore backlog = new Semaphore(threads * 2 + 8);
            List<CompletableFuture<byte[]>> frames = new ArrayList<>(); for (int f = 0; f < n; f++) frames.add(new CompletableFuture<>());
            try (var av1 = new Av1(); var pool = Executors.newFixedThreadPool(threads); var encoder = Executors.newSingleThreadExecutor()) {
                var stream = encoder.submit(() -> av1.encode(n, w, h, fps, kbps, "quality", "", gop, f -> {
                    byte[] yuv = frames.get(f).join(); frames.set(f, null); backlog.release(); return yuv;
                }));
                for (int f = 0; f < n; f++) {
                    while (!backlog.tryAcquire(1, TimeUnit.SECONDS)) if (stream.isDone()) stream.get();          // surfaces an encoder failure
                    byte[] rgba = render(scene, v, (float) ((double) f / n)); var frame = frames.get(f);
                    pool.submit(() -> { try { frame.complete(Av1.i420(shrink(rgba).getRGB(0, 0, w, h, null, 0, w), w, h)); } catch (Throwable e) { frame.completeExceptionally(e); } });
                }
                Path out = Path.of(a[3]); long size = AnimatedAvif.write(out, w, h, fps, gop, stream.get());
                System.out.printf("%s: %d frames, %d s loop, %.1f MB%n", out.getFileName(), n, n / fps, size / 1e6);
            }
        }
        if (glGetError() != 0) throw new IllegalStateException("GL error");
        glfwTerminate();
    }

    /** One finished frame at loop fraction t. */
    interface Frames { BufferedImage at(float t, int w, int h); }

    private static Scene offscreen(ByteBuffer map, int w, int h) {
        if (!glfwInit()) throw new IllegalStateException("GLFW init failed");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3); glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE); glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        glfwMakeContextCurrent(glfwCreateWindow(64, 64, "capture", 0, 0));
        GL.createCapabilities();
        size(w, h);
        return new Scene(map);
    }

    private static void size(int w, int h) {
        if (W == w * 2 && H == h * 2) return;
        W = w * 2; H = h * 2; ms = target(4); flat = target(0); px = BufferUtils.createByteBuffer(W * H * 4);
    }

    private static byte[] render(Scene scene, int v, float t) {
        glBindFramebuffer(GL_FRAMEBUFFER, ms);
        scene.draw(v, t, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, ms); glBindFramebuffer(GL_DRAW_FRAMEBUFFER, flat);
        glBlitFramebuffer(0, 0, W, H, 0, 0, W, H, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_FRAMEBUFFER, flat);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px);
        byte[] out = new byte[W * H * 4]; px.get(0, out); return out;
    }

    /** Frames are drawn at twice the size and averaged down, bottom row first as OpenGL returns them. */
    private static BufferedImage shrink(byte[] s) {
        BufferedImage img = new BufferedImage(W / 2, H / 2, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < H / 2; y++) for (int x = 0; x < W / 2; x++) {
            int rgb = 0;
            for (int c = 0; c < 3; c++) {
                int sum = 2;
                for (int k = 0; k < 4; k++) sum += s[((H - 1 - (y * 2 + k / 2)) * W + x * 2 + k % 2) * 4 + c] & 255;
                rgb = rgb << 8 | sum / 4;
            }
            img.setRGB(x, y, rgb);
        }
        return img;
    }

    private static int target(int samples) {
        int f = glGenFramebuffers(); glBindFramebuffer(GL_FRAMEBUFFER, f);
        int[][] parts = {{GL_RGBA8, GL_COLOR_ATTACHMENT0}, {GL_DEPTH_COMPONENT24, GL_DEPTH_ATTACHMENT}};
        for (int[] p : parts) {
            int r = glGenRenderbuffers(); glBindRenderbuffer(GL_RENDERBUFFER, r);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, p[0], W, H);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, p[1], GL_RENDERBUFFER, r);
        }
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("framebuffer");
        return f;
    }
}
