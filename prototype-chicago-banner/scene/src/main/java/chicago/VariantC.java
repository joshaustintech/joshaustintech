package chicago;

/** Ride the L: one full lap of the real Loop elevated, so the journey itself is the loop. */
final class VariantC implements Variant {
    private final float[] p = new float[4], q = new float[4];
    public String name() { return "Ride the Loop"; }
    public float period() { return 48; }
    public void frame(float t, Scene s, View v) {
        // average several points so the right-angle corners become sweeping turns
        double ex = 0, ez = 0, ax = 0, az = 0; int n = 9;
        for (int i = 0; i < n; i++) {
            s.sample(0, t + (i - n / 2) * .0016f, p); ex += p[0]; ez += p[2];
            s.sample(0, t + .026f + (i - n / 2) * .0045f, q); ax += q[0]; az += q[2];
        }
        v.eye(ex / n, 19, ez / n);
        v.at(ax / n, 19, az / n);
        v.lens(48, 1.5f, 6000);
        v.fog(150, 2600);
        v.lampSize = .8f;
    }
}
