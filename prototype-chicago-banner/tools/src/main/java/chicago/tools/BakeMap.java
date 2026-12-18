package chicago.tools;

import com.google.gson.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.prep.*;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.locationtech.jts.triangulate.polygon.PolygonTriangulator;

/**
 * Bakes a raw Overpass snapshot into chicago.bin (little endian). usage: BakeMap raw.json[.gz] query.ql out.bin
 * <pre>
 * header : 'CHI3', int nVerts, nIndices, nTiles, nLights, nPaths, float towerX, towerZ
 * verts  : int16 x,y,z,aux (0.1 m) + uint8 nx,nz (127 biased), kind, seed   = 12 bytes
 * indices: uint32, counter-clockwise from outside, grouped by tile; inside a tile: buildings near water, other buildings, everything else
 * tiles  : float32 min x,y,z, max x,y,z; int32 first index, index count, near-water count, building count = 40 bytes
 * lights : int16 x,y,z (0.1 m) + uint8 kind, seed                          = 8 bytes
 * paths  : int32 closed, n; n * float32 x,y,z
 * </pre>
 * Inside this class plan coordinates are metres east, north of the origin; the file's z is -north.
 */
public final class BakeMap {
    static final double LAT0 = 41.8835, LON0 = -87.6265, KX = 111320 * Math.cos(Math.toRadians(LAT0)), KY = 111132, WATER_Y = -5, EL_Y = 6.5;
    static final int GROUND = 0, PARK = 1, ONE_WAY = 2, WALL = 3, ROOF = 4, STEEL = 5, TRUSS = 6, TWO_WAY = 7, BANK = 8, TRACK = 9, TREE = 10;
    static final GeometryFactory GF = new GeometryFactory();

    record Tags(JsonObject o) {
        String get(String k) { var e = o.get(k); return e == null ? null : e.getAsString(); }
        String get(String k, String d) { String s = get(k); return s == null ? d : s; }
        boolean has(String k) { return o.has(k); }
        double num(String k, double d) { Double v = number(get(k)); return v == null ? d : v; }
        double layer() { return num("layer", 0); }
        boolean bridge() { return !get("bridge", "no").equals("no"); }
        boolean tunnel() { return !get("tunnel", "no").equals("no") || "yes".equals(get("indoor")) || "yes".equals(get("covered")) && layer() < 0; }
    }
    record Element(long id, boolean way, Tags tags, JsonObject json) { }
    record Footprint(Polygon shape, Tags tags, long id) { }
    record Deck(double x, double y, double n) { }

    final ByteArrayOutputStream verts = new ByteArrayOutputStream(1 << 22), lights = new ByteArrayOutputStream();
    int nVerts, nLights;
    Ints out = new Ints();
    final List<Element> elements = new ArrayList<>();
    final List<float[]> paths = new ArrayList<>(); final List<Boolean> closed = new ArrayList<>();
    Geometry box, water; PreparedGeometry inBox, inWater;
    int spans, legs;

    static final class Ints { int[] a = new int[1 << 12]; int n; void add(int v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; } void addAll(Ints o) { for (int i = 0; i < o.n; i++) add(o.a[i]); } }

    public static void main(String[] a) throws Exception { new BakeMap().bake(Path.of(a[0]), Files.readString(Path.of(a[1])), Path.of(a[2])); }

    void bake(Path raw, String query, Path file) throws IOException {
        Matcher m = Pattern.compile("\\[bbox:([-\\d.]+),([-\\d.]+),([-\\d.]+),([-\\d.]+)]").matcher(query);
        if (!m.find()) throw new IOException("No bbox in the query");
        double[] b = new double[4]; for (int i = 0; i < 4; i++) b[i] = Double.parseDouble(m.group(i + 1));
        box = GF.toGeometry(new Envelope(east(b[1]), east(b[3]), north(b[0]), north(b[2]))); inBox = PreparedGeometryFactory.prepare(box);
        if (Math.max(Math.abs(east(b[1])), Math.abs(east(b[3]))) > 3276 || Math.max(Math.abs(north(b[0])), Math.abs(north(b[2]))) > 3276) throw new IOException("Map is too wide for 16-bit positions");
        InputStream in = new BufferedInputStream(Files.newInputStream(raw)); if (raw.toString().endsWith(".gz")) in = new GZIPInputStream(in);
        try (var r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            for (var e : JsonParser.parseReader(r).getAsJsonObject().getAsJsonArray("elements")) {
                var o = e.getAsJsonObject(); String type = o.get("type").getAsString();
                if (type.equals("node")) continue;
                elements.add(new Element(o.get("id").getAsLong(), type.equals("way"), new Tags(o.has("tags") ? o.getAsJsonObject("tags") : new JsonObject()), o));
            }
        }
        List<Geometry> wet = new ArrayList<>();
        for (var e : elements) if ("water".equals(e.tags.get("natural"))) { var g = area(e); if (!e.way || g.getArea() > 1500) wet.add(g.intersection(box)); }
        water = UnaryUnionOp.union(wet).buffer(0); inWater = PreparedGeometryFactory.prepare(water);

        Ints near = new Ints(), far = new Ints(), rest = new Ints();
        List<Footprint> outlines = new ArrayList<>(); Footprint tower = null;
        int[] counts = buildings(near, far, outlines);
        for (var f : outlines) if ("Willis Tower".equals(f.tags.get("name"))) tower = f;
        if (tower == null) throw new IOException("Willis (Sears) Tower is missing from the map");
        out = rest;
        Geometry parks = ground();
        List<Element> roads = roads();
        railways();
        int trees = trees(parks, roads, outlines);

        Ints all = new Ints(); ByteBuffer tiles = tiles(all, near, far, rest); int nTiles = tiles.remaining() / 40, nb = near.n + far.n;
        int size = 32 + verts.size() + all.n * 4 + tiles.remaining() + lights.size(); for (var p : paths) size += 8 + p.length * 4;
        ByteBuffer o = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        Point c = tower.shape.getCentroid();
        o.put("CHI3".getBytes(StandardCharsets.US_ASCII)).putInt(nVerts).putInt(all.n).putInt(nTiles).putInt(nLights).putInt(paths.size()).putFloat((float) c.getX()).putFloat((float) -c.getY());
        o.put(verts.toByteArray()); for (int i = 0; i < all.n; i++) o.putInt(all.a[i]); o.put(tiles); o.put(lights.toByteArray());
        for (int i = 0; i < paths.size(); i++) { o.putInt(closed.get(i) ? 1 : 0).putInt(paths.get(i).length / 3); for (float f : paths.get(i)) o.putFloat(f); }
        Files.createDirectories(file.toAbsolutePath().getParent()); Files.write(file, o.array());
        System.out.printf("buildings %d, parts %d, bridge spans %d, trestle legs %d, trees %d, lights %d, vertices %d, triangles %d (buildings %d, near water %d), %.1f MB, tower at %.0f,%.0f%n",
            counts[0], counts[1], spans, legs, trees, nLights, nVerts, all.n / 3, nb / 3, near.n / 3, size / 1e6, c.getX(), -c.getY());
    }

    /** Groups triangles into 400 m squares so the renderer can skip what is off screen and draw near tiles first. Oversized triangles share one tile. */
    ByteBuffer tiles(Ints all, Ints... layers) {
        ByteBuffer v = ByteBuffer.wrap(verts.toByteArray()).order(ByteOrder.LITTLE_ENDIAN); Map<Integer, Ints[]> grid = new TreeMap<>();
        for (int l = 0; l < layers.length; l++) for (int i = 0; i < layers[l].n; i += 3) {
            int x0 = 1 << 20, x1 = -x0, z0 = x0, z1 = -x0;
            for (int k = 0; k < 3; k++) { int at = layers[l].a[i + k] * 12, x = v.getShort(at), z = v.getShort(at + 4); x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z); }
            int key = Math.max(x1 - x0, z1 - z0) > 4000 ? -1 : Math.floorDiv((x0 + x1) / 2 + 32768, 4000) * 100 + Math.floorDiv((z0 + z1) / 2 + 32768, 4000);
            Ints g = grid.computeIfAbsent(key, q -> new Ints[] {new Ints(), new Ints(), new Ints()})[l];
            for (int k = 0; k < 3; k++) g.add(layers[l].a[i + k]);
        }
        ByteBuffer o = ByteBuffer.allocate(grid.size() * 40).order(ByteOrder.LITTLE_ENDIAN);
        for (Ints[] g : grid.values()) {
            int first = all.n; for (Ints l : g) all.addAll(l);
            int[] lo = {1 << 20, 1 << 20, 1 << 20}, hi = {-1 << 20, -1 << 20, -1 << 20};
            for (int i = first; i < all.n; i++) for (int k = 0; k < 3; k++) { int q = v.getShort(all.a[i] * 12 + k * 2); lo[k] = Math.min(lo[k], q); hi[k] = Math.max(hi[k], q); }
            for (int q : lo) o.putFloat(q / 10f); for (int q : hi) o.putFloat(q / 10f);
            o.putInt(first).putInt(all.n - first).putInt(g[0].n).putInt(g[0].n + g[1].n);
        }
        return o.flip();
    }

    // ---- mesh primitives
    static double east(double lon) { return (lon - LON0) * KX; }
    static double north(double lat) { return (lat - LAT0) * KY; }
    static int s16(double v) { return (int) Math.max(-32768, Math.min(32767, Math.round(v * 10))); }
    static void le16(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); }
    int vertex(double x, double y, double n, double aux, double nx, double nn, int kind, int seed) { return raw(x, y, n, aux, 127 + 127 * nx, 127 - 127 * nn, kind, seed); }
    int raw(double x, double y, double n, double aux, double b0, double b1, int kind, int seed) {
        le16(verts, s16(x)); le16(verts, s16(y)); le16(verts, s16(-n)); le16(verts, s16(aux));
        verts.write((int) Math.round(b0)); verts.write((int) Math.round(b1)); verts.write(kind); verts.write(seed);
        return nVerts++;
    }
    void tri(int a, int b, int c) { out.add(a); out.add(b); out.add(c); }
    void quad(int a, int b, int c, int d) { tri(a, b, c); tri(a, c, d); }
    void sheet(int a, int b, int c, int d) { quad(a, b, c, d); quad(d, c, b, a); }                      // visible from both sides
    void light(double x, double y, double n, int kind, int seed) { le16(lights, s16(x)); le16(lights, s16(y)); le16(lights, s16(-n)); lights.write(kind); lights.write(seed); nLights++; }
    void cap(Polygon p, double y, int kind, int seed, double aux) {
        Map<Coordinate, Integer> ids = new HashMap<>(); Geometry tris = PolygonTriangulator.triangulate(p);
        for (int i = 0; i < tris.getNumGeometries(); i++) {
            Coordinate[] c = tris.getGeometryN(i).getCoordinates(); int[] v = new int[3];
            if (c.length < 4) continue;
            for (int k = 0; k < 3; k++) v[k] = ids.computeIfAbsent(c[k], q -> vertex(q.x, y, q.y, aux, 0, 0, kind, seed));
            if (Orientation.index(c[0], c[1], c[2]) == Orientation.COUNTERCLOCKWISE) tri(v[0], v[1], v[2]); else tri(v[2], v[1], v[0]);
        }
    }
    static Coordinate[] ring(LinearRing r, boolean ccw) { Coordinate[] c = r.getCoordinates(); if (Orientation.isCCW(c) != ccw) { c = c.clone(); CoordinateArrays.reverse(c); } return c; }
    void walls(Polygon p, double y0, double y1, int kind, int seed, double aux) {
        for (int r = -1; r < p.getNumInteriorRing(); r++) {
            Coordinate[] c = r < 0 ? ring(p.getExteriorRing(), true) : ring(p.getInteriorRingN(r), false);
            for (int i = 0; i + 1 < c.length; i++) {
                double l = c[i].distance(c[i + 1]); if (l < .3) continue;
                double nx = (c[i + 1].y - c[i].y) / l, nn = -(c[i + 1].x - c[i].x) / l;
                quad(vertex(c[i].x, y0, c[i].y, aux, nx, nn, kind, seed), vertex(c[i + 1].x, y0, c[i + 1].y, aux, nx, nn, kind, seed),
                    vertex(c[i + 1].x, y1, c[i + 1].y, aux, nx, nn, kind, seed), vertex(c[i].x, y1, c[i].y, aux, nx, nn, kind, seed));
            }
        }
    }
    void pyramid(Polygon p, double y0, double y1, int kind, int seed, double aux) {
        Coordinate[] c = ring(p.getExteriorRing(), true); Point o = p.getCentroid();
        for (int i = 0; i + 1 < c.length; i++) {
            double l = c[i].distance(c[i + 1]); if (l == 0) continue;
            double nx = .7 * (c[i + 1].y - c[i].y) / l, nn = -.7 * (c[i + 1].x - c[i].x) / l;
            tri(vertex(c[i].x, y0, c[i].y, aux, nx, nn, kind, seed), vertex(c[i + 1].x, y0, c[i + 1].y, aux, nx, nn, kind, seed), vertex(o.getX(), y1, o.getY(), aux, nx, nn, kind, seed));
        }
    }
    void post(double x, double n, double r, double y0, double y1, int kind, int seed, boolean roof) {
        Polygon p = (Polygon) GF.toGeometry(new Envelope(x - r, x + r, n - r, n + r)); walls(p, y0, y1, kind, seed, y1);
        if (roof) pyramid((Polygon) GF.toGeometry(new Envelope(x - r - .6, x + r + .6, n - r - .6, n + r + .6)), y1, y1 + 2.5, STEEL, 0, y1);
    }

    // ---- reading OpenStreetMap
    static Double number(String s) {
        if (s == null) return null;
        try { s = s.strip().split(";")[0]; return s.contains("'") ? Double.parseDouble(s.split("'")[0]) * .3048 : Double.parseDouble(s.replace("m", "").strip()); }
        catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { return null; }
    }
    static Coordinate[] coords(JsonObject o) {
        var g = o.getAsJsonArray("geometry"); if (g == null) return new Coordinate[0];
        Coordinate[] c = new Coordinate[g.size()];
        for (int i = 0; i < c.length; i++) { var p = g.get(i).getAsJsonObject(); c[i] = new Coordinate(east(p.get("lon").getAsDouble()), north(p.get("lat").getAsDouble())); }
        return c;
    }
    static Geometry rings(Element e, String role) {
        List<Geometry> l = new ArrayList<>();
        for (var x : e.json.getAsJsonArray("members")) { var m = x.getAsJsonObject(); if (role.equals(m.get("role").getAsString())) { var c = coords(m); if (c.length > 1) l.add(GF.createLineString(c)); } }
        if (l.isEmpty()) return GF.createPolygon();
        Polygonizer p = new Polygonizer(); p.add(UnaryUnionOp.union(l));
        @SuppressWarnings("unchecked") Collection<Geometry> polys = p.getPolygons();
        return polys.isEmpty() ? GF.createPolygon() : UnaryUnionOp.union(polys);
    }
    static Geometry area(Element e) {
        Geometry g;
        if (e.way) { var c = coords(e.json); g = c.length > 3 && c[0].equals2D(c[c.length - 1]) ? GF.createPolygon(c) : GF.createPolygon(); }
        else g = rings(e, "outer").difference(rings(e, "inner"));
        return g.isValid() ? g : GeometryFixer.fix(g);
    }
    static List<Polygon> polygons(Geometry g) {
        List<Polygon> l = new ArrayList<>();
        for (int i = 0; i < g.getNumGeometries(); i++) { Geometry p = g.getGeometryN(i); if (p instanceof Polygon q) { if (!q.isEmpty()) l.add(q); } else if (p != g) l.addAll(polygons(p)); }
        return l;
    }
    static int crc(String s) { CRC32 c = new CRC32(); c.update(s.getBytes(StandardCharsets.UTF_8)); return (int) (c.getValue() & 0x7fffffff); }
    static int hash(String s) { return crc(s) & 255; }
    static Point point(double x, double n) { return GF.createPoint(new Coordinate(x, n)); }

    // ---- buildings
    static double height(Footprint f) {
        Double h = number(f.tags.get("height")), lv = number(f.tags.get("building:levels"));
        if (h != null && h != 0) return h;
        if (lv != null && lv != 0) return lv * 3.8 + 1;
        CRC32 c = new CRC32(); c.update(Long.toString(f.id).getBytes(StandardCharsets.UTF_8));
        return (f.shape.getArea() < 250 ? 7 : 13) + c.getValue() % 9;
    }
    int[] buildings(Ints near, Ints far, List<Footprint> outlines) {
        List<Footprint> parts = new ArrayList<>();
        for (var e : elements) {
            Tags t = e.tags;
            if ("underground".equals(t.get("location")) || "no".equals(t.get("building")) || "no".equals(t.get("building:part"))) continue;
            if (!t.has("building") && !t.has("building:part")) continue;
            for (Polygon g : polygons(area(e))) if (g.getArea() > 4 && inBox.contains(g.getCentroid())) (t.has("building:part") ? parts : outlines).add(new Footprint(g, t, e.id));
        }
        STRtree tree = new STRtree(); for (int i = 0; i < outlines.size(); i++) tree.insert(outlines.get(i).shape.getEnvelopeInternal(), i);
        double[] covered = new double[outlines.size()]; long[] owner = new long[parts.size()];
        for (int k = 0; k < parts.size(); k++) {
            Footprint p = parts.get(k); owner[k] = p.id; Point c = p.shape.getInteriorPoint();
            for (Object j : tree.query(c.getEnvelopeInternal())) { var o = outlines.get((Integer) j); if (o.shape.contains(c)) { covered[(Integer) j] += p.shape.getArea(); owner[k] = o.id; } }
        }
        PreparedGeometry shore = PreparedGeometryFactory.prepare(water.buffer(150)); int used = 0;
        for (int i = 0; i < outlines.size(); i++) if (covered[i] < .5 * outlines.get(i).shape.getArea()) { building(outlines.get(i), outlines.get(i).id, shore, near, far); used++; }
        for (int k = 0; k < parts.size(); k++) building(parts.get(k), owner[k], shore, near, far);
        return new int[] {used, parts.size()};
    }
    void building(Footprint f, long own, PreparedGeometry shore, Ints near, Ints far) {
        out = shore.intersects(f.shape) ? near : far;
        Tags t = f.tags; Polygon g = f.shape; double h = Math.max(height(f), 4), y0 = t.num("min_height", 0);
        if (y0 == 0) y0 = t.num("building:min_level", 0) * 3.8;
        if (y0 >= h) y0 = 0;
        int seed = hash(Long.toString(own)); double peak = 0;
        if (Set.of("pyramidal", "cone", "dome", "onion", "hipped").contains(t.get("roof:shape", ""))) { peak = t.num("roof:height", 0); if (peak == 0) peak = Math.sqrt(g.getArea()) * .5; peak = Math.min(peak, h - y0); }
        for (Polygon s : polygons(TopologyPreservingSimplifier.simplify(g, g.getArea() > 120 ? 1.2 : .3))) {
            if (peak < h - y0) walls(s, y0, h - peak, WALL, seed, h);
            if (peak > 0) pyramid(s, h - peak, h, ROOF, seed, h); else cap(s, h, ROOF, seed, h);
        }
        if (h > 190 && g.getArea() > 60 && peak == 0) { Point c = g.getInteriorPoint(); light(c.getX(), h + 3, c.getY(), 1, seed); }
    }

    // ---- land, embankments, parks
    Geometry ground() {
        Geometry land = TopologyPreservingSimplifier.simplify(box.difference(water), .8).buffer(0);
        for (Polygon p : polygons(land)) if (p.getArea() > 30) { cap(p, 0, GROUND, 0, 0); walls(p, WATER_Y - 1, 0, BANK, 0, 0); }
        List<Geometry> green = new ArrayList<>(); for (var e : elements) if ("park".equals(e.tags.get("leisure"))) green.add(area(e).intersection(box));
        Geometry parks = UnaryUnionOp.union(green).intersection(land);
        for (Polygon p : polygons(TopologyPreservingSimplifier.simplify(parks, 1))) if (p.getArea() > 200) cap(p, .1, PARK, 0, 0);
        return parks;
    }

    // ---- roads: ribbons whose aux is distance along the way, b0 the side, b1 the heading
    static String roadClass(Tags t) { return t.get("highway").split("_")[0]; }
    static double deckHeight(Tags t) {
        boolean big = Set.of("motorway", "trunk").contains(roadClass(t));
        double layer = t.layer(); return t.bridge() ? big ? 6 * Math.max(1, layer == 0 ? 1 : layer) : .5 : .3;
    }
    void ribbon(List<Deck> p, double half, int kind, int seed, double skirt) {
        double a = 0; int[] prev = null;
        for (int k = 0; k < p.size(); k++) {
            Deck q = p.get(k); double dx = 0, dn = 0;
            for (int u = k - 1; u <= k; u++) if (u >= 0 && u + 1 < p.size()) {
                Deck s = p.get(u), e = p.get(u + 1); double l = Math.hypot(e.x - s.x, e.n - s.n); if (l == 0) l = 1; dx += (e.x - s.x) / l; dn += (e.n - s.n) / l;
            }
            double l = Math.hypot(dx, dn); if (l == 0) l = 1; dx /= l; dn /= l;
            double w = half * Math.min(1.4, k > 0 && k < p.size() - 1 ? 2 / l : 1);
            if (k > 0) a += Math.hypot(q.x - p.get(k - 1).x, q.n - p.get(k - 1).n);
            int[] cur = new int[6]; double sx = dn * w, sn = -dx * w;                                    // right-hand side
            for (int i = 0; i < 2; i++) {
                int side = i * 2 - 1; cur[i] = raw(q.x + side * sx, q.y, q.n + side * sn, a, 127 + 127 * side, 127 + 127 * Math.atan2(dn, dx) / Math.PI, kind, seed);
                if (skirt > 0) for (int j = 0; j < 2; j++) cur[2 + i * 2 + j] = vertex(q.x + side * sx, q.y - skirt * j, q.n + side * sn, a, dn * side, -dx * side, STEEL, 0);
            }
            if (prev != null) { quad(prev[0], prev[1], cur[1], cur[0]); if (skirt > 0) { sheet(prev[2], prev[3], cur[3], cur[2]); sheet(prev[4], prev[5], cur[5], cur[4]); } }
            prev = cur;
        }
    }
    void trusses(LineString line, double half, double y, double top, boolean houses) {
        Geometry over = line.intersection(water);
        for (int i = 0; i < over.getNumGeometries(); i++) {
            if (!(over.getGeometryN(i) instanceof LineString s) || s.getLength() < 25) continue;
            spans++; Coordinate a = s.getCoordinateN(0), b = s.getCoordinateN(s.getNumPoints() - 1);
            double l = a.distance(b), dx = (b.x - a.x) / l, dn = (b.y - a.y) / l, ax = a.x - dx * 4, an = a.y - dn * 4; l += 8;
            for (int side = -1; side <= 1; side += 2) {
                double ox = dn * side * (half + .5), on = -dx * side * (half + .5); int[] prev = null;
                for (int k = 0; k <= 8; k++) {                                                          // two leaves, each deepest at its trunnion
                    double f = k / 8., hh = top * (.38 + .62 * Math.pow(Math.abs(2 * f - 1), 1.5)), x = ax + dx * l * f + ox, n = an + dn * l * f + on; int[] c = new int[2];
                    for (int j = 0; j < 2; j++) c[j] = vertex(x, j == 0 ? y - 1.3 : y + hh, n, l * f, dn * side, -dx * side, TRUSS, (int) Math.round(hh * 10));
                    if (prev != null) sheet(prev[0], c[0], c[1], prev[1]);
                    prev = c;
                }
                if (houses) { double f = side < 0 ? 0 : 1; post(ax + dx * l * f + ox * 1.35, an + dn * l * f + on * 1.35, 2.6, WATER_Y, 9, BANK, 1, true); }
            }
        }
    }
    static LineString simplified(LineString l, double d) { return (LineString) TopologyPreservingSimplifier.simplify(l, d); }
    static long[] nodes(Element e) { var a = e.json.getAsJsonArray("nodes"); long[] n = new long[a.size()]; for (int i = 0; i < n.length; i++) n[i] = a.get(i).getAsLong(); return n; }
    List<Element> roads() {
        List<Element> roads = new ArrayList<>(); Map<Long, double[]> level = new HashMap<>(); Set<Long> lamps = new HashSet<>();
        for (var e : elements) if (e.way && e.tags.has("highway") && !e.tags.tunnel() && !"elevator".equals(e.tags.get("highway")) && e.tags.layer() >= 0) {
            roads.add(e); for (long q : nodes(e)) { double[] s = level.computeIfAbsent(q, x -> new double[2]); s[0] += deckHeight(e.tags); s[1]++; }
        }
        for (var e : roads) {
            Tags t = e.tags; String cl = roadClass(t); boolean link = t.get("highway").contains("_link"), big = cl.equals("motorway") || cl.equals("trunk");
            double lanes = t.num("lanes", 0); if (lanes == 0) lanes = switch (cl) { case "motorway", "trunk", "secondary" -> 3; case "primary" -> 4; default -> 2; };
            if (link) lanes = Math.min(lanes, 2);
            double half = lanes * 1.7 + (link || big ? 0 : 2.2), y = deckHeight(t);                      // + parking lanes, absent from lane counts
            Coordinate[] c = coords(e.json); long[] nd = nodes(e); if (c.length < 2) continue;
            LineString line = GF.createLineString(c); if (!inBox.intersects(line)) continue;
            Set<Coordinate> keep = new HashSet<>(Arrays.asList(simplified(line, .4).getCoordinates())); List<Deck> p = new ArrayList<>();
            for (int k = 0; k < c.length; k++) if (keep.contains(c[k])) { double[] s = level.get(nd[k]); p.add(new Deck(c[k].x, k == 0 || k == c.length - 1 ? s[0] / s[1] : y, c[k].y)); }
            ribbon(p, half, "yes".equals(t.get("oneway")) ? ONE_WAY : TWO_WAY, hash(t.get("name", "x")), t.bridge() ? 1.2 : 0);
            if (t.bridge() && y < 2) trusses(line, half, .5, 5.5, true);
            LengthIndexedLine at = new LengthIndexedLine(line); int i = 0;
            for (double d = 10; d < line.getLength(); d += 32, i++) {
                Coordinate q = at.extractPoint(d), r = at.extractPoint(Math.min(d + 1, line.getLength())); double l = q.distance(r); if (l == 0) l = 1; int side = i % 2 == 0 ? 1 : -1;
                double x = q.x + (r.y - q.y) / l * side * (half + 1), n = q.y - (r.x - q.x) / l * side * (half + 1); long gx = (long) Math.floor(x / 14), gn = (long) Math.floor(n / 14);
                if (!inBox.contains(point(x, n)) || !lamps.add(gx * 100003 + gn)) continue;
                light(x, y + 8, n, 0, hash(gx + "," + gn));
            }
        }
        return roads;
    }

    // ---- railways: the L on steel trestles, main lines at grade or on viaducts; train routes over the real track graph
    final Map<Long, Map<Long, Double>> graph = new LinkedHashMap<>(); final Map<Long, Coordinate> pos = new HashMap<>();
    void railways() {
        for (var e : elements) {
            Tags t = e.tags; String r = t.get("railway", "");
            if (!e.way || !Set.of("subway", "rail", "light_rail").contains(r) || t.tunnel() || t.layer() < 0) continue;
            boolean el = r.equals("subway"), up = t.bridge(); double y = up ? el ? EL_Y : 5 : .4; Coordinate[] c = coords(e.json); LineString line = GF.createLineString(c);
            if (el) { long[] n = nodes(e); for (int k = 0; k < c.length; k++) { pos.put(n[k], c[k]); if (k > 0) { double w = c[k].distance(c[k - 1]); graph.computeIfAbsent(n[k - 1], x -> new LinkedHashMap<>()).put(n[k], w); graph.computeIfAbsent(n[k], x -> new LinkedHashMap<>()).put(n[k - 1], w); } } }
            if (!inBox.intersects(line)) continue;
            List<Deck> p = new ArrayList<>(); for (var q : simplified(line, .3).getCoordinates()) p.add(new Deck(q.x, y, q.y));
            ribbon(p, 1.7, TRACK, el ? 1 : 0, up ? 1.3 : 0);
            if (!up) continue;
            trusses(line, 2.2, y, 6, false);
            LengthIndexedLine at = new LengthIndexedLine(line);
            if (el) for (double d = 4; d < line.getLength(); d += 15) {
                Coordinate q = at.extractPoint(d), s = at.extractPoint(Math.min(d + 1, line.getLength())); double l = q.distance(s); if (l == 0) l = 1;
                for (int side = -1; side <= 1; side += 2) {
                    double x = q.x + (s.y - q.y) / l * side * 2.4, n = q.y - (s.x - q.x) / l * side * 2.4; Point v = point(x, n);
                    if (inBox.contains(v) && !inWater.contains(v)) { post(x, n, .35, 0, EL_Y - 1, STEEL, 0, false); legs++; }
                }
            }
        }
        long[] stop = {near(41.88575, -87.6300), near(41.8815, -87.62605), near(41.87685, -87.6300), near(41.8815, -87.63385)};
        List<Long> loop = new ArrayList<>(List.of(stop[0]));
        for (int i = 0; i < 4; i++) { List<Long> leg = route(stop[i], stop[(i + 1) % 4], new HashSet<>(loop.subList(1, Math.max(1, loop.size() - 1)))); loop.addAll(leg.subList(1, leg.size())); }
        path(loop.subList(0, loop.size() - 1), true);
        double west = LON0 + box.getEnvelopeInternal().getMinX() / KX + .0005;
        double[][] lines = {{41.8868, -87.6339, 41.9010, -87.6360}, {41.88575, -87.6345, 41.8855, west}, {41.8762, -87.6261, 41.8660, -87.6260}};
        for (double[] l : lines) path(route(near(l[0], l[1]), near(l[2], l[3]), Set.of()), false);
    }
    long near(double lat, double lon) { Coordinate p = new Coordinate(east(lon), north(lat)); return graph.keySet().stream().min(Comparator.comparingDouble(q -> pos.get(q).distance(p))).orElseThrow(); }
    List<Long> route(long a, long b, Set<Long> ban) {
        record Step(double d, long n) { }
        Map<Long, Double> best = new HashMap<>(Map.of(a, 0.)); Map<Long, Long> from = new HashMap<>(); var queue = new PriorityQueue<Step>(Comparator.comparingDouble(Step::d)); queue.add(new Step(0, a));
        while (!queue.isEmpty()) {
            Step s = queue.poll(); if (s.n == b) break; if (s.d > best.get(s.n)) continue;
            graph.get(s.n).forEach((v, w) -> { if (ban.contains(v) && v != b) return; double d = s.d + w; if (d < best.getOrDefault(v, 1e9)) { best.put(v, d); from.put(v, s.n); queue.add(new Step(d, v)); } });
        }
        LinkedList<Long> o = new LinkedList<>(List.of(b)); while (o.getFirst() != a) { Long p = from.get(o.getFirst()); if (p == null) throw new IllegalStateException("No track between stops"); o.addFirst(p); }
        return o;
    }
    void path(List<Long> ids, boolean loop) {
        List<Coordinate> c = new ArrayList<>(); for (long q : ids) c.add(pos.get(q)); if (loop) c.add(c.get(0));
        LineString line = GF.createLineString(c.toArray(Coordinate[]::new)); LengthIndexedLine at = new LengthIndexedLine(line); int m = (int) (line.getLength() / 8), n = loop ? m : m + 1;
        double[][] s = new double[n][]; for (int k = 0; k < n; k++) { Coordinate q = at.extractPoint(line.getLength() * k / m); s[k] = new double[] {q.x, q.y}; }
        for (int pass = 0; pass < 3; pass++) {                                                           // takes the kinks out of crossovers
            double[][] t = new double[n][];
            for (int k = 0; k < n; k++) { double[] u = s[(k + n - 1) % n], v = s[(k + 1) % n]; t[k] = !loop && (k == 0 || k == n - 1) ? s[k] : new double[] {(u[0] + 2 * s[k][0] + v[0]) / 4, (u[1] + 2 * s[k][1] + v[1]) / 4}; }
            s = t;
        }
        float[] f = new float[n * 3]; for (int k = 0; k < n; k++) { f[k * 3] = (float) s[k][0]; f[k * 3 + 1] = (float) (EL_Y + .2); f[k * 3 + 2] = (float) -s[k][1]; }
        paths.add(f); closed.add(loop); System.out.printf("train route: %.0f m%s%n", line.getLength(), loop ? ", closed (the Loop)" : "");
    }

    // ---- decorative low-poly trees on real parks: the only invented geometry
    int trees(Geometry parks, List<Element> roads, List<Footprint> outlines) {
        PreparedGeometry in = PreparedGeometryFactory.prepare(parks); Random rnd = new Random(7); Envelope b = parks.getEnvelopeInternal(); STRtree taken = new STRtree(); int count = 0;
        for (var e : roads) { var c = coords(e.json); if (c.length > 1) { Geometry g = GF.createLineString(c).buffer(10, 2); taken.insert(g.getEnvelopeInternal(), g); } }
        for (var f : outlines) taken.insert(f.shape.getEnvelopeInternal(), f.shape);
        for (double gx = b.getMinX(); gx < b.getMaxX(); gx += 19) for (double gn = b.getMinY(); gn < b.getMaxY(); gn += 19) {
            double x = gx + rnd.nextDouble() * 14 - 7, n = gn + rnd.nextDouble() * 14 - 7, r = 3 + 2 * rnd.nextDouble(), h = 8 + 5 * rnd.nextDouble(); int seed = rnd.nextInt(256); Point p = point(x, n);
            if (rnd.nextDouble() > .6 || !in.contains(p)) continue;
            boolean free = true; for (Object g : taken.query(p.getEnvelopeInternal())) if (((Geometry) g).intersects(p)) { free = false; break; }
            if (free) { pyramid((Polygon) p.buffer(r, 1), 1.5, h, TREE, seed, 0); count++; }
        }
        return count;
    }
}
