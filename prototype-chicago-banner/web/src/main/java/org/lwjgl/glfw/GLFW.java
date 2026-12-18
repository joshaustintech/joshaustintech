package org.lwjgl.glfw;

import org.teavm.interop.Async;
import org.teavm.interop.AsyncCallback;
import org.teavm.jso.JSBody;
import org.teavm.jso.JSFunctor;
import org.teavm.jso.JSObject;

/** Web stand-in for LWJGL's GLFW: the "window" is the page canvas, and swapping buffers waits for the next animation frame. */
public final class GLFW {
    @JSFunctor private interface Frame extends JSObject { void run(); }
    public static boolean glfwInit() { return true; }
    public static void glfwTerminate() { }
    public static void glfwWindowHint(int k, int v) { }
    public static void glfwSwapInterval(int n) { }
    public static void glfwMakeContextCurrent(long w) { }
    public static void glfwPollEvents() { }
    public static boolean glfwWindowShouldClose(long w) { return false; }
    public static long glfwCreateWindow(int w, int h, CharSequence title, long monitor, long share) { return open() ? 1 : 0; }
    @JSBody(script = "window.GL = {o: [null], add: function(x) { return x ? GL.o.push(x) - 1 : 0; }};"
        + "window.gl = document.getElementById('chicago').getContext('webgl2', {antialias: true, alpha: false, powerPreference: 'low-power'}); return !!window.gl;")
    private static native boolean open();
    @JSBody(script = "return performance.now() / 1000;") public static native double glfwGetTime();
    // always two pixels per CSS pixel: on ordinary displays the browser shrinks it, which keeps small window lights crisp
    @JSBody(script = "var c = gl.canvas, r = 2 * (window.pixelScale || 1), w = Math.round(c.clientWidth * r); if (c.width !== w) c.width = w; return w;") private static native int width();
    @JSBody(script = "var c = gl.canvas, r = 2 * (window.pixelScale || 1), h = Math.round(c.clientHeight * r); if (c.height !== h) c.height = h; return h;") private static native int height();
    public static void glfwGetFramebufferSize(long win, int[] w, int[] h) { w[0] = Math.max(1, width()); h[0] = Math.max(1, height()); }
    @Async public static native void glfwSwapBuffers(long w);
    private static void glfwSwapBuffers(long w, AsyncCallback<Void> cb) { next(() -> cb.complete(null)); }
    @JSBody(params = {"f"}, script = "window.nextFrame(f);") private static native void next(Frame f);
}
