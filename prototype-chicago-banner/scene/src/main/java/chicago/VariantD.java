package chicago;

/** Skyline panorama from a boat on Lake Michigan, drifting north and back. Horizon, sky, reflections. */
final class VariantD implements Variant {
    public String name() { return "Lakefront skyline"; }
    public float period() { return 16; }
    public void frame(float t, Scene s, View v) {
        double a = 2 * Math.PI * t;
        v.eye(2750 + 60 * Math.cos(a), 120 + 12 * Math.cos(a), 250 + 260 * Math.sin(a));
        v.at(0, 190, -60 + 60 * Math.sin(a));
        v.lens(19.5, 60, 12000);
        v.fog(1900, 6500);
        v.lampSize = 1.1f;
    }
}
