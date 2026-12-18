package chicago;

/** Aerial panorama from over the river mouth, looking west up the main branch: bridges, streets and skyline in one sweep. */
final class VariantA implements Variant {
    public String name() { return "River panorama"; }
    public float period() { return 16; }
    public void frame(float t, Scene s, View v) {
        double a = 2 * Math.PI * t;
        v.eye(1400 + 60 * Math.cos(a), 315 + 12 * Math.cos(a), -565 + 45 * Math.sin(a));
        v.at(-300, 75, -455 + 12 * Math.sin(a));
        v.lens(27, 20, 9000);
        v.fog(1300, 4600);
        v.lampSize = 1;
    }
}
