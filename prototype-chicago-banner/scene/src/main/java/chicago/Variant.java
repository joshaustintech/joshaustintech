package chicago;

/** PROTOTYPE. One way of looking at the same city. Everything must be periodic in t (0..1). */
interface Variant {
    String name();
    float period();                                   // seconds per seamless loop
    default int cycles() { return 1; }                // whole repeats of the ambient motion within one period
    void frame(float t, Scene scene, View out);

    final class View {
        final float[] eye = new float[3], at = new float[3];
        float fovY, near, far;
        float fogStart, fogEnd;                       // metres from the eye
        float lampSize = 1;
        boolean sky = true, nearReflections;
        void eye(double x, double y, double z) { eye[0] = (float) x; eye[1] = (float) y; eye[2] = (float) z; }
        void at(double x, double y, double z) { at[0] = (float) x; at[1] = (float) y; at[2] = (float) z; }
        void lens(double fovDeg, float near, float far) { fovY = (float) Math.toRadians(fovDeg); this.near = near; this.far = far; }
        void fog(float a, float b) { fogStart = a; fogEnd = b; }
    }
}
