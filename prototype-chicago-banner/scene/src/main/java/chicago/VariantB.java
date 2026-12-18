package chicago;

/** The map as a model: a telephoto camera circles the Sears (Willis) Tower once every two minutes, always pointed at it. */
final class VariantB implements Variant {
    private static final double RADIUS = 5300, HEIGHT = 5100, AIM = 190;   // metres; AIM is mid-tower, so the whole tower stays in frame
    public String name() { return "Living map"; }
    public float period() { return 120; }
    public int cycles() { return 6; }                                       // traffic, trains, water and windows repeat every 20 s
    public void frame(float t, Scene s, View v) {
        double a = 2 * Math.PI * t - 2.2;
        v.eye(s.towerX + RADIUS * Math.cos(a), HEIGHT, s.towerZ + RADIUS * Math.sin(a));
        v.at(s.towerX, AIM, s.towerZ);
        v.lens(5.4, 4500, 10500);
        v.fog(11000, 16000);
        v.lampSize = .9f;
        v.sky = false;
        v.nearReflections = true;
    }
}
