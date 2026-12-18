package chicago;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;

/**
 * Scores banner settings. Reference: lossless frames at the size a Retina profile page shows (1692 x 528), 24 a second.
 * Every candidate is decoded and scaled by Chrome to that size, then compared at each of the 24 moments with whatever frame would be on screen,
 * so blur from scaling, coding damage and choppiness all count. Size is projected to the full loop from three 4 s clips.
 *   candidate = webp|av1:width:height:fps:quality (above 63: kbit/s)[:mode[:hint[:key frame interval]]]
 *   or file=path:fps                 scores a finished banner at 41 moments spread over the whole loop
 */
final class Climb {
    static final int RW = 1692, RH = 528, RF = 24, SECONDS = 4; static final double[] CLIPS = {.1, .43, .77};

    static void run(DesktopMain.Frames gl, double period, String[] candidates, Path dir) throws Exception {
        Files.createDirectories(dir);
        if (candidates[0].startsWith("file=")) { for (String f : candidates) whole(gl, period, f.substring(5).split(":")); return; }
        byte[][][] ref = new byte[CLIPS.length][][];                           // luma, plus colour for the colour error
        for (int c = 0; c < CLIPS.length; c++) ref[c] = clip(gl, period, RW, RH, RF, c);
        System.out.println("candidate | full loop MB | MS-SSIM dB | still MS-SSIM dB | PSNR-Y | PSNR-UV | encode fps");
        try (var av1 = new Av1(); var pool = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors() - 2))) {
            for (String name : candidates) {
                String[] k = name.split(":", -1); int w = Integer.parseInt(k[1]), h = Integer.parseInt(k[2]), fps = Integer.parseInt(k[3]), q = Integer.parseInt(k[4]), n = fps * SECONDS, gop = k.length > 7 ? Integer.parseInt(k[7]) : 48;
                double bytes = 0, spent = 0; List<Future<double[]>> scores = new ArrayList<>();
                for (int c = 0; c < CLIPS.length; c++) {
                    Path file = dir.resolve(name.replace(':', '_') + "-" + c + "." + (k[0].equals("webp") ? "webp" : "avif"));
                    if (k[0].equals("webp")) {
                        List<Future<byte[]>> f = new ArrayList<>();
                        for (int i = 0; i < n; i++) { var img = gl.at((float) time(period, c, i, fps), w, h); f.add(CompletableFuture.completedFuture(AnimatedWebP.still(img, q / 100f))); }
                        bytes += AnimatedWebP.write(file, w, h, 1000 / fps, f) / (double) SECONDS / CLIPS.length * period;
                    } else {
                        byte[][] in = clip(gl, period, w, h, fps, c); long t = System.nanoTime();
                        var out = av1.encode(n, w, h, fps, q, k.length > 5 ? k[5] : "quality", k.length > 6 ? k[6] : "", gop, i -> in[i]); spent += (System.nanoTime() - t) / 1e9;
                        AnimatedAvif.write(file, w, h, fps, gop, out);
                        double key = IntStream.range(0, n).filter(i -> i % gop == 0).map(i -> out.get(i).length).average().orElseThrow(), rest = IntStream.range(0, n).filter(i -> i % gop != 0).map(i -> out.get(i).length).average().orElse(0), keys = Math.ceil(period * fps / gop);
                        bytes += (key * keys + rest * (period * fps - keys)) / CLIPS.length;
                    }
                    byte[][] r = ref[c]; Semaphore room = new Semaphore(16);
                    String info = av1.show(file, k[0].equals("webp") ? "image/webp" : "image/avif", RW, RH, (i, rgba) -> {
                        room.acquireUninterruptibly();
                        synchronized (scores) { scores.add(pool.submit(() -> {
                            try {
                                int[] rgb = new int[RW * RH]; for (int p = 0; p < rgb.length; p++) rgb[p] = (rgba[p * 4] & 255) << 16 | (rgba[p * 4 + 1] & 255) << 8 | rgba[p * 4 + 2] & 255;
                                if (i == n * 5 / 8) {                                              // a look at an ordinary frame, well after the key frame
                                    var img = new BufferedImage(RW, RH, BufferedImage.TYPE_INT_RGB); img.setRGB(0, 0, RW, RH, rgb, 0, RW);
                                    javax.imageio.ImageIO.write(img, "png", Path.of(file + ".png").toFile());
                                }
                                byte[] got = Av1.i420(rgb, RW, RH); double[] s = new double[6];
                                for (int m = 0; m < r.length; m++) if (m * fps / RF == i) {
                                    double v = msssim(r[m], got); s[0] += v; s[1]++; s[4] += mse(r[m], got, 0, RW * RH); s[5] += mse(r[m], got, RW * RH, got.length);
                                    if (m * fps % RF == 0) { s[2] += v; s[3]++; }
                                }
                                return s;
                            } finally { room.release(); }
                        })); }
                    });
                    if (!info.startsWith(n + " ")) throw new IllegalStateException(name + " decoded as " + info);
                }
                double[] s = new double[6]; for (var f : scores) { double[] v = f.get(); for (int i = 0; i < 6; i++) s[i] += v[i]; }
                System.out.printf("%-44s | %6.2f | %6.2f | %6.2f | %5.2f | %5.2f | %.0f%n", name, bytes / 1e6, db(s[0] / s[1]), db(s[2] / s[3]),
                    10 * Math.log10(65025 * s[1] / s[4]), 10 * Math.log10(65025 * s[1] / s[5]), n * CLIPS.length / spent);
            }
        }
    }

    private static void whole(DesktopMain.Frames gl, double period, String[] k) throws Exception {
        int fps = Integer.parseInt(k[1]), all = (int) Math.round(period * RF); Path file = Path.of(k[0]);
        Map<Integer, byte[]> ref = new TreeMap<>(); for (int m = 0; m < all; m += 71) ref.put(m, Av1.i420(gl.at((float) ((double) m / all), RW, RH).getRGB(0, 0, RW, RH, null, 0, RW), RW, RH));
        Map<Integer, Double> score = new ConcurrentSkipListMap<>();
        try (var av1 = new Av1()) {
            String info = av1.show(file, k[0].endsWith("webp") ? "image/webp" : "image/avif", RW, RH, (i, rgba) -> ref.forEach((m, r) -> {
                if (m * fps / RF != i) return;
                int[] rgb = new int[RW * RH]; for (int p = 0; p < rgb.length; p++) rgb[p] = (rgba[p * 4] & 255) << 16 | (rgba[p * 4 + 1] & 255) << 8 | rgba[p * 4 + 2] & 255;
                score.put(m, msssim(r, Av1.i420(rgb, RW, RH)));
            }));
            double[] quarter = new double[4]; int[] n = new int[4]; score.forEach((m, v) -> { quarter[m * 4 / all] += v; n[m * 4 / all]++; });
            System.out.printf("%s: %.1f MB, frames and repeats %s, MS-SSIM mean %.2f dB, worst %.2f dB, by quarter", file.getFileName(), Files.size(file) / 1e6, info,
                db(score.values().stream().mapToDouble(v -> v).average().orElseThrow()), db(Collections.min(score.values())));
            for (int q = 0; q < 4; q++) System.out.printf(" %.2f", db(quarter[q] / n[q])); System.out.println();
        }
    }

    static double time(double period, int clip, int i, int fps) { return (CLIPS[clip] + i / (fps * period)) % 1; }
    static byte[][] clip(DesktopMain.Frames gl, double period, int w, int h, int fps, int c) {
        byte[][] out = new byte[fps * SECONDS][];
        BufferedImage[] img = new BufferedImage[out.length];
        for (int i = 0; i < out.length; i++) img[i] = gl.at((float) time(period, c, i, fps), w, h);
        IntStream.range(0, out.length).parallel().forEach(i -> out[i] = Av1.i420(img[i].getRGB(0, 0, w, h, null, 0, w), w, h));
        return out;
    }

    private static double db(double s) { return -10 * Math.log10(1 - s); }
    private static double mse(byte[] a, byte[] b, int from, int to) { long s = 0; for (int i = from; i < to; i++) { int d = (a[i] & 255) - (b[i] & 255); s += d * d; } return s / (double) (to - from); }

    /** Multi-scale structural similarity of brightness (Wang et al. 2003), 8 x 8 windows every 4 pixels, five scales. */
    static double msssim(byte[] x, byte[] y) {
        float[] a = new float[RW * RH], b = new float[RW * RH]; for (int i = 0; i < a.length; i++) { a[i] = x[i] & 255; b[i] = y[i] & 255; }
        double[] weight = {.0448, .2856, .3001, .2363, .1333}; double out = 1; int w = RW, h = RH;
        for (int s = 0; s < 5; s++) {
            double cs = 0, l = 0; int n = 0;
            for (int j = 0; j + 8 <= h; j += 4) for (int i = 0; i + 8 <= w; i += 4) {
                double ma = 0, mb = 0, aa = 0, bb = 0, ab = 0;
                for (int v = 0; v < 8; v++) for (int u = 0, at = (j + v) * w + i; u < 8; u++, at++) { double p = a[at], q = b[at]; ma += p; mb += q; aa += p * p; bb += q * q; ab += p * q; }
                ma /= 64; mb /= 64; aa = aa / 64 - ma * ma; bb = bb / 64 - mb * mb; ab = ab / 64 - ma * mb;
                double c = (2 * ab + 58.5225) / (aa + bb + 58.5225); cs += c; l += c * (2 * ma * mb + 6.5025) / (ma * ma + mb * mb + 6.5025); n++;
            }
            out *= Math.pow(Math.max(0, (s == 4 ? l : cs) / n), weight[s]);
            int W = w / 2, H = h / 2; float[] p = new float[W * H], q = new float[W * H];
            for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) { int at = j * 2 * w + i * 2; p[j * W + i] = (a[at] + a[at + 1] + a[at + w] + a[at + w + 1]) / 4; q[j * W + i] = (b[at] + b[at + 1] + b[at + w] + b[at + w + 1]) / 4; }
            a = p; b = q; w = W; h = H;
        }
        return out;
    }
}
