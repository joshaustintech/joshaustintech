package chicago;

import static org.lwjgl.opengl.GL33C.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.lwjgl.BufferUtils;

/** PROTOTYPE. Static city in one vertex buffer; all motion is a function of loop phase t, computed in shaders (only trains touch the CPU). */
public final class Scene {
    static final Variant[] VARIANTS = {new VariantA(), new VariantB(), new VariantC(), new VariantD()};
    private static final int MAX_CARS = 96;

    int drawCalls, triangles;
    final float towerX, towerZ;                        // Sears (Willis) Tower, from the map
    private final int nLights, nTiles;
    private final float[] tileBox; private final int[] tileRange, order; private final float[] depth;   // see BakeMap for the layout
    private final float[][] paths; private final boolean[] closed;
    private final int city, lights, water, car, empty;
    private final int pCity, pLight, pWater, pCar, pSky;
    private final float[] proj = new float[16], view = new float[16], vp = new float[16], cars = new float[MAX_CARS * 4], tmp = new float[4], tmp2 = new float[4];
    private final Variant.View cam = new Variant.View();
    private final float[] fwd = new float[3], right = new float[3], up = new float[3];

    public Scene(ByteBuffer b) {
        b.order(ByteOrder.LITTLE_ENDIAN);
        int nv = b.getInt(4); int nIndex = b.getInt(8); nTiles = b.getInt(12); nLights = b.getInt(16);
        int np = b.getInt(20), at = 32; towerX = b.getFloat(24); towerZ = b.getFloat(28);
        city = glGenVertexArrays(); glBindVertexArray(city);
        upload(GL_ARRAY_BUFFER, b, at, nv * 12); at += nv * 12;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 4, GL_SHORT, false, 12, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, false, 12, 8);
        upload(GL_ELEMENT_ARRAY_BUFFER, b, at, nIndex * 4); at += nIndex * 4;
        tileBox = new float[nTiles * 6]; tileRange = new int[nTiles * 4]; order = new int[nTiles]; depth = new float[nTiles];
        for (int i = 0; i < nTiles; i++, at += 40) {
            for (int k = 0; k < 6; k++) tileBox[i * 6 + k] = b.getFloat(at + k * 4);
            for (int k = 0; k < 4; k++) tileRange[i * 4 + k] = b.getInt(at + 24 + k * 4);
        }
        lights = glGenVertexArrays(); glBindVertexArray(lights);
        upload(GL_ARRAY_BUFFER, b, at, nLights * 8); at += nLights * 8;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_SHORT, false, 8, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 2, GL_UNSIGNED_BYTE, false, 8, 6);
        paths = new float[np][]; closed = new boolean[np];
        for (int i = 0; i < np; i++) {
            closed[i] = b.getInt(at) != 0; int n = b.getInt(at + 4); at += 8;
            float[] p = paths[i] = new float[n * 3];
            for (int k = 0; k < p.length; k++, at += 4) p[k] = b.getFloat(at);
        }
        water = glGenVertexArrays(); glBindVertexArray(water);
        floats(new float[] {-9000, -5, -9000, 9000, -5, -9000, 9000, -5, 9000, -9000, -5, -9000, 9000, -5, 9000, -9000, -5, 9000}, 3);
        car = glGenVertexArrays(); glBindVertexArray(car);
        floats(box(), 4);
        empty = glGenVertexArrays();
        pCity = program(Shaders.CITY_VS, Shaders.CITY_FS); pLight = program(Shaders.LIGHT_VS, Shaders.LIGHT_FS);
        pWater = program(Shaders.WATER_VS, Shaders.WATER_FS); pCar = program(Shaders.CAR_VS, Shaders.CAR_FS); pSky = program(Shaders.SKY_VS, Shaders.SKY_FS);
        glEnable(GL_PROGRAM_POINT_SIZE);
        glDepthFunc(GL_LEQUAL);
    }

    public static int variants() { return VARIANTS.length; }
    public static float period(int variant) { return VARIANTS[variant].period(); }

    public void draw(int variant, float t, int w, int h) {
        drawCalls = triangles = 0;
        cam.sky = true; cam.nearReflections = false; cam.lampSize = 1;                              // the view object is reused between variants
        VARIANTS[variant].frame(t, this, cam);
        matrices((float) w / h);
        t = t * VARIANTS[variant].cycles() % 1;                        // from here on, phase of the ambient motion
        int nCars = trains(t);
        glViewport(0, 0, w, h);
        glClearColor(.012f, .02f, .045f, 1);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

        // opaque front layers first, so hidden sky and reflections are rejected by the depth test instead of being shaded
        glDisable(GL_BLEND); glEnable(GL_DEPTH_TEST);
        glEnable(GL_CULL_FACE); glFrontFace(GL_CCW);
        use(pCity, t, h, 0); glBindVertexArray(city); tiles(1, false);
        glDisable(GL_CULL_FACE);
        use(pCar, t, h, 0); glUniform4fv(u(pCar, "u_cars"), cars); glBindVertexArray(car);
        glDrawArraysInstanced(GL_TRIANGLES, 0, 36, nCars); drawCalls++; triangles += 12 * nCars;
        if (cam.sky) {
            use(pSky, t, h, 0);
            float k = (float) Math.tan(cam.fovY / 2);
            glUniform3f(u(pSky, "u_f"), fwd[0], fwd[1], fwd[2]);
            glUniform3f(u(pSky, "u_r"), right[0] * k * w / h, right[1] * k * w / h, right[2] * k * w / h);
            glUniform3f(u(pSky, "u_u"), up[0] * k, up[1] * k, up[2] * k);
            glBindVertexArray(empty); arrays(GL_TRIANGLES, 3);
        }
        // the city upside down, seen only where water is; from above, only buildings near the water can show
        glEnable(GL_CULL_FACE); glFrontFace(GL_CW);                    // mirroring flips the winding
        use(pCity, t, h, 1); glBindVertexArray(city); tiles(cam.nearReflections ? 2 : 3, true);
        glDisable(GL_CULL_FACE);
        glEnable(GL_BLEND); glDepthMask(false);
        glBlendFunc(GL_ONE, GL_ONE);
        use(pLight, t, h, 1); glBindVertexArray(lights); arrays(GL_POINTS, nLights);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        use(pWater, t, h, 0); glBindVertexArray(water); arrays(GL_TRIANGLES, 6);
        glBlendFunc(GL_ONE, GL_ONE);
        use(pLight, t, h, 0); glBindVertexArray(lights); arrays(GL_POINTS, nLights);
        glDepthMask(true);
    }

    /** Position on a route at loop fraction f: x, y, z, heading. */
    void sample(int path, float f, float[] out) {
        float[] p = paths[path]; int n = p.length / 3;
        f -= (float) Math.floor(f);
        float s = f * (closed[path] ? n : n - 1); int i = Math.min((int) s, n - 1), j = (i + 1) % n; s -= i;
        for (int k = 0; k < 3; k++) out[k] = p[i * 3 + k] + (p[j * 3 + k] - p[i * 3 + k]) * s;
        out[3] = (float) Math.atan2(p[j * 3 + 2] - p[i * 3 + 2], p[j * 3] - p[i * 3]);
    }

    /** Evenly spaced trains advance exactly one slot per loop, so frame 0 equals frame N. */
    private int trains(float t) {
        int c = 0;
        for (int r = 0; r < paths.length; r++) {
            int slots = r == 0 ? 8 : 3, len = 6; float metres = paths[r].length / 3 * 8f;
            for (int k = 0; k < slots; k++) for (int m = 0; m < len && c < MAX_CARS; m++) {
                float f = (k + t) / slots - m * 15.4f / metres;
                if (!closed[r] && (f < 0 || f > 1)) continue;
                sample(r, f, tmp); sample(r, f + 5 / metres, tmp2);
                boolean end = !closed[r] && f + 5 / metres >= 1;
                cars[c * 4] = tmp[0]; cars[c * 4 + 1] = tmp[1]; cars[c * 4 + 2] = tmp[2];
                cars[c * 4 + 3] = end ? tmp[3] : (float) Math.atan2(tmp2[2] - tmp[2], tmp2[0] - tmp[0]);
                c++;
            }
        }
        return c;
    }

    private void arrays(int mode, int n) { glDrawArrays(mode, 0, n); drawCalls++; if (mode == GL_TRIANGLES) triangles += n / 3; }
    /** Draws the visible tiles, nearest first. count: 1 everything, 2 near-water buildings, 3 all buildings. */
    private void tiles(int count, boolean mirror) {
        int n = 0;
        for (int i = 0; i < nTiles; i++) {
            if (tileRange[i * 4 + count] == 0 || !visible(i * 6, mirror)) continue;
            float dx = (tileBox[i * 6] + tileBox[i * 6 + 3]) / 2 - cam.eye[0], dz = (tileBox[i * 6 + 2] + tileBox[i * 6 + 5]) / 2 - cam.eye[2], d = dx * dx + dz * dz;
            int k = n++; while (k > 0 && depth[k - 1] > d) { depth[k] = depth[k - 1]; order[k] = order[k - 1]; k--; }
            depth[k] = d; order[k] = i;
        }
        for (int k = 0; k < n; k++) {
            int r = order[k] * 4, c = tileRange[r + count];
            glDrawElements(GL_TRIANGLES, c, GL_UNSIGNED_INT, tileRange[r] * 4L); drawCalls++; triangles += c / 3;
        }
    }
    /** False only if all eight corners of the box lie outside the same clip plane. */
    private boolean visible(int b, boolean mirror) {
        int out = 63;
        for (int k = 0; k < 8 && out != 0; k++) {
            float x = tileBox[b + (k & 1) * 3], y = tileBox[b + 1 + (k >> 1 & 1) * 3], z = tileBox[b + 2 + (k >> 2) * 3]; if (mirror) y = -10 - y;
            float cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12], cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13], cz = vp[2] * x + vp[6] * y + vp[10] * z + vp[14], cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
            out &= (cx < -cw ? 1 : 0) | (cx > cw ? 2 : 0) | (cy < -cw ? 4 : 0) | (cy > cw ? 8 : 0) | (cz < -cw ? 16 : 0) | (cz > cw ? 32 : 0);
        }
        return out == 0;
    }
    private static int u(int p, String n) { return glGetUniformLocation(p, n); }
    private void use(int p, float t, int h, int mirror) {
        glUseProgram(p);
        glUniformMatrix4fv(u(p, "u_vp"), false, vp);
        glUniform3f(u(p, "u_eye"), cam.eye[0], cam.eye[1], cam.eye[2]);
        glUniform1f(u(p, "u_t"), t);
        glUniform1f(u(p, "u_mirror"), mirror);
        glUniform2f(u(p, "u_fog"), cam.fogStart, cam.fogEnd);
        glUniform1f(u(p, "u_px"), cam.lampSize * h / (2 * (float) Math.tan(cam.fovY / 2)));
        glUniform1f(u(p, "u_h"), h);
    }

    private void matrices(float aspect) {
        float l = 0;
        for (int i = 0; i < 3; i++) { fwd[i] = cam.at[i] - cam.eye[i]; l += fwd[i] * fwd[i]; }
        l = (float) Math.sqrt(l); for (int i = 0; i < 3; i++) fwd[i] /= l;
        l = (float) Math.sqrt(fwd[0] * fwd[0] + fwd[2] * fwd[2]);
        right[0] = -fwd[2] / l; right[1] = 0; right[2] = fwd[0] / l;
        up[0] = right[1] * fwd[2] - right[2] * fwd[1]; up[1] = right[2] * fwd[0] - right[0] * fwd[2]; up[2] = right[0] * fwd[1] - right[1] * fwd[0];
        for (int i = 0; i < 3; i++) { view[i * 4] = right[i]; view[i * 4 + 1] = up[i]; view[i * 4 + 2] = -fwd[i]; view[i * 4 + 3] = 0; }
        view[12] = -dot(right, cam.eye); view[13] = -dot(up, cam.eye); view[14] = dot(fwd, cam.eye); view[15] = 1;
        float f = 1 / (float) Math.tan(cam.fovY / 2), n = cam.near, z = cam.far;
        proj[0] = f / aspect; proj[5] = f; proj[10] = (z + n) / (n - z); proj[11] = -1; proj[14] = 2 * z * n / (n - z);
        for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) {
            float s = 0; for (int k = 0; k < 4; k++) s += proj[k * 4 + r] * view[c * 4 + k];
            vp[c * 4 + r] = s;
        }
    }
    private static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static void upload(int target, ByteBuffer b, int at, int n) {
        ByteBuffer d = BufferUtils.createByteBuffer(n);
        for (int i = 0; i < n; i++) d.put(i, b.get(at + i));
        glBindBuffer(target, glGenBuffers()); glBufferData(target, d, GL_STATIC_DRAW);
    }
    private static void floats(float[] f, int size) {
        glBindBuffer(GL_ARRAY_BUFFER, glGenBuffers()); glBufferData(GL_ARRAY_BUFFER, f, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, size, GL_FLOAT, false, size * 4, 0);
    }
    /** Unit rail car: xyz + face id (0/1 sides, 2 roof/floor, 3/4 ends). */
    private static float[] box() {
        float[] o = new float[36 * 4]; int at = 0;
        int[] tri = {0, 1, 2, 0, 2, 3};
        for (int f = 0; f < 6; f++) for (int k : tri) {
            float a = k == 1 || k == 2 ? 1 : -1, b = k > 1 ? 1 : -1, s = f % 2 == 0 ? 1 : -1;
            float x = f < 2 ? a : f < 4 ? a : s, y = f < 2 ? b : f < 4 ? s : b, z = f < 2 ? s : f < 4 ? b : a;
            o[at++] = x * 7.1f; o[at++] = (y + 1) * 1.8f; o[at++] = z * 1.4f; o[at++] = f < 2 ? 0 : f < 4 ? 2 : s > 0 ? 3 : 4;
        }
        return o;
    }
    private static int program(String vs, String fs) {
        int p = glCreateProgram();
        for (int i = 0; i < 2; i++) {
            int s = glCreateShader(i == 0 ? GL_VERTEX_SHADER : GL_FRAGMENT_SHADER);
            glShaderSource(s, Shaders.HEAD + (i == 0 ? vs : Shaders.COMMON + fs)); glCompileShader(s);
            if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) throw new IllegalStateException(glGetShaderInfoLog(s));
            glAttachShader(p, s);
        }
        glLinkProgram(p);
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) throw new IllegalStateException(glGetProgramInfoLog(p));
        return p;
    }
}
