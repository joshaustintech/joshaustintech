package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import org.teavm.jso.JSBody;
import org.teavm.jso.JSByRef;

/** Web stand-in for LWJGL's GL33C: same signatures, WebGL2 behind them. Only what the scene calls. `GL.o` maps int names to WebGL objects. */
public final class GL33C {
    @JSBody(params = {"n"}, script = "return GL.add(gl.createVertexArray());") private static native int vao(int n);
    @JSBody(params = {"n"}, script = "return GL.add(gl.createBuffer());") private static native int buf(int n);
    public static int glGenVertexArrays() { return vao(0); }
    public static int glGenBuffers() { return buf(0); }
    @JSBody(params = {"a"}, script = "gl.bindVertexArray(GL.o[a]);") public static native void glBindVertexArray(int a);
    @JSBody(params = {"t", "b"}, script = "gl.bindBuffer(t, GL.o[b]);") public static native void glBindBuffer(int t, int b);
    @JSBody(params = {"t", "d", "u"}, script = "gl.bufferData(t, d, u);") private static native void data(int t, @JSByRef byte[] d, int u);
    @JSBody(params = {"t", "d", "u"}, script = "gl.bufferData(t, d, u);") public static native void glBufferData(int t, @JSByRef float[] d, int u);
    public static void glBufferData(int t, ByteBuffer d, int u) { data(t, d.array(), u); }
    @JSBody(params = {"i"}, script = "gl.enableVertexAttribArray(i);") public static native void glEnableVertexAttribArray(int i);
    @JSBody(params = {"i", "n", "t", "z", "s", "p"}, script = "gl.vertexAttribPointer(i, n, t, z, s, p);") private static native void attrib(int i, int n, int t, boolean z, int s, int p);
    public static void glVertexAttribPointer(int i, int n, int t, boolean z, int s, long p) { attrib(i, n, t, z, s, (int) p); }

    @JSBody(params = {"t"}, script = "return GL.add(gl.createShader(t));") public static native int glCreateShader(int t);
    @JSBody(params = {"s", "c"}, script = "gl.shaderSource(GL.o[s], c.replace('#version 330 core', '#version 300 es'));") private static native void source(int s, String c);
    public static void glShaderSource(int s, CharSequence c) { source(s, c.toString()); }
    @JSBody(params = {"s"}, script = "gl.compileShader(GL.o[s]);") public static native void glCompileShader(int s);
    @JSBody(params = {"s", "q"}, script = "return gl.getShaderParameter(GL.o[s], q) ? 1 : 0;") public static native int glGetShaderi(int s, int q);
    @JSBody(params = {"s"}, script = "return gl.getShaderInfoLog(GL.o[s]) || '';") public static native String glGetShaderInfoLog(int s);
    @JSBody(script = "var p = gl.createProgram(); p.u = {}; return GL.add(p);") public static native int glCreateProgram();
    @JSBody(params = {"p", "s"}, script = "gl.attachShader(GL.o[p], GL.o[s]);") public static native void glAttachShader(int p, int s);
    @JSBody(params = {"p"}, script = "gl.linkProgram(GL.o[p]);") public static native void glLinkProgram(int p);
    @JSBody(params = {"p", "q"}, script = "return gl.getProgramParameter(GL.o[p], q) ? 1 : 0;") public static native int glGetProgrami(int p, int q);
    @JSBody(params = {"p"}, script = "return gl.getProgramInfoLog(GL.o[p]) || '';") public static native String glGetProgramInfoLog(int p);
    @JSBody(params = {"p"}, script = "gl.useProgram(GL.o[p]);") public static native void glUseProgram(int p);
    /** Locations are cached per program: getUniformLocation is a slow round trip in browsers. */
    @JSBody(params = {"p", "n"}, script = "var u = GL.o[p].u; return n in u ? u[n] : (u[n] = GL.add(gl.getUniformLocation(GL.o[p], n)));") private static native int loc(int p, String n);
    public static int glGetUniformLocation(int p, CharSequence n) { return loc(p, n.toString()); }
    @JSBody(params = {"l", "x"}, script = "gl.uniform1f(GL.o[l], x);") public static native void glUniform1f(int l, float x);
    @JSBody(params = {"l", "x", "y"}, script = "gl.uniform2f(GL.o[l], x, y);") public static native void glUniform2f(int l, float x, float y);
    @JSBody(params = {"l", "x", "y", "z"}, script = "gl.uniform3f(GL.o[l], x, y, z);") public static native void glUniform3f(int l, float x, float y, float z);
    @JSBody(params = {"l", "v"}, script = "gl.uniform4fv(GL.o[l], v);") public static native void glUniform4fv(int l, @JSByRef float[] v);
    @JSBody(params = {"l", "t", "v"}, script = "gl.uniformMatrix4fv(GL.o[l], t, v);") public static native void glUniformMatrix4fv(int l, boolean t, @JSByRef float[] v);

    @JSBody(params = {"c"}, script = "if (c !== 0x8642) gl.enable(c);") public static native void glEnable(int c);   // PROGRAM_POINT_SIZE is always on in WebGL
    @JSBody(params = {"c"}, script = "gl.disable(c);") public static native void glDisable(int c);
    @JSBody(params = {"f"}, script = "gl.frontFace(f);") public static native void glFrontFace(int f);
    @JSBody(params = {"f"}, script = "gl.depthFunc(f);") public static native void glDepthFunc(int f);
    @JSBody(params = {"m"}, script = "gl.depthMask(m);") public static native void glDepthMask(boolean m);
    @JSBody(params = {"s", "d"}, script = "gl.blendFunc(s, d);") public static native void glBlendFunc(int s, int d);
    @JSBody(params = {"x", "y", "w", "h"}, script = "gl.viewport(x, y, w, h);") public static native void glViewport(int x, int y, int w, int h);
    @JSBody(params = {"r", "g", "b", "a"}, script = "gl.clearColor(r, g, b, a);") public static native void glClearColor(float r, float g, float b, float a);
    @JSBody(params = {"m"}, script = "gl.clear(m);") public static native void glClear(int m);
    @JSBody(params = {"m", "f", "n"}, script = "gl.drawArrays(m, f, n);") public static native void glDrawArrays(int m, int f, int n);
    @JSBody(params = {"m", "f", "n", "i"}, script = "gl.drawArraysInstanced(m, f, n, i);") public static native void glDrawArraysInstanced(int m, int f, int n, int i);
    @JSBody(params = {"m", "n", "t", "p"}, script = "gl.drawElements(m, n, t, p);") private static native void elements(int m, int n, int t, int p);
    public static void glDrawElements(int m, int n, int t, long p) { elements(m, n, t, (int) p); }
}
