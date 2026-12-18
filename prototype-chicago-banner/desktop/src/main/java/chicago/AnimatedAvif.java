package chicago;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;

/** Wraps an AV1 stream (one temporal unit per frame, a key frame every gop frames) as an endlessly looping AVIF image sequence.
 *  Apple's decoder starts again from the last key frame for every picture it shows, so without regular key frames Safari slows to a crawl. */
final class AnimatedAvif {
    static long write(Path file, int w, int h, int fps, int gop, List<byte[]> raw) throws IOException {
        List<byte[]> frames = raw.stream().map(AnimatedAvif::withoutDelimiter).toList();
        int n = frames.size(); long media = frames.stream().mapToLong(f -> f.length).sum();
        byte[] av1C = av1C(frames.getFirst()), ftyp = box("ftyp", "avis", 0, "avis", "avif", "mif1", "miaf", "msf1", "iso8");
        byte[] colr = box("colr", "nclx", (short) 1, (short) 13, (short) 1, (byte) 0x80), pixi = full("pixi", 0, 0, (byte) 3, (byte) 8, (byte) 8, (byte) 8);
        int[] keys = java.util.stream.IntStream.range(0, n).filter(i -> i % gop == 0).map(i -> i + 1).toArray();
        for (int k : keys) if ((frames.get(k - 1)[0] >> 3 & 15) != 1) throw new IllegalStateException("Frame " + k + " is not a key frame");
        byte[][] head = new byte[1][];
        int start = 0;
        for (int pass = 0; pass < 2; pass++) {                                  // the second pass knows where the picture data starts
            byte[] meta = full("meta", 0, 0,
                full("hdlr", 0, 0, 0, "pict", 0, 0, 0, (byte) 0), full("pitm", 0, 0, (short) 1),
                full("iloc", 0, 0, (byte) 0x44, (byte) 0, (short) 1, (short) 1, (short) 0, (short) 1, start, frames.getFirst().length),
                full("iinf", 0, 0, (short) 1, full("infe", 2, 0, (short) 1, (short) 0, "av01", (byte) 0)),
                box("iprp", box("ipco", full("ispe", 0, 0, w, h), pixi, av1C, colr), full("ipma", 0, 0, 1, (short) 1, (byte) 4, (byte) 1, (byte) 2, (byte) 0x83, (byte) 4)));
            Object matrix = new int[] {0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000};
            byte[] entry = box("av01", 0, (short) 0, (short) 1, new int[4], (short) w, (short) h, 0x480000, 0x480000, 0, (short) 1, new byte[32], (short) 24, (short) -1,
                av1C, colr, full("ccst", 0, 0, 0x7c000000));
            int[] sizes = frames.stream().mapToInt(f -> f.length).toArray();
            byte[] stbl = box("stbl", full("stsd", 0, 0, 1, entry), full("stts", 0, 0, 1, n, 1), full("stsc", 0, 0, 1, 1, n, 1),
                full("stsz", 0, 0, 0, n, sizes), full("stco", 0, 0, 1, start), full("stss", 0, 0, keys.length, keys));
            byte[] mdia = box("mdia", full("mdhd", 0, 0, 0, 0, fps, n, (short) 0x55c4, (short) 0), full("hdlr", 0, 0, 0, "pict", 0, 0, 0, (byte) 0),
                box("minf", full("vmhd", 0, 1, 0L), box("dinf", full("dref", 0, 0, 1, full("url ", 0, 1))), stbl));
            // an edit list flagged "repeat" inside a track of unlimited length is how AVIF says "loop forever"
            byte[] moov = box("moov", full("mvhd", 1, 0, 0L, 0L, fps, -1L, 0x10000, (short) 0x100, new byte[10], matrix, new byte[24], 2),
                box("trak", full("tkhd", 1, 3, 0L, 0L, 1, 0, -1L, 0L, 0, 0, matrix, w << 16, h << 16), box("edts", full("elst", 0, 1, 1, n, 0, 0x10000)), mdia));
            head[0] = bytes(ftyp, meta, moov); start = head[0].length + 8;
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (var out = new BufferedOutputStream(Files.newOutputStream(file))) {
            out.write(head[0]); out.write(bytes((int) (media + 8), "mdat")); for (byte[] f : frames) out.write(f);
        }
        return Files.size(file);
    }

    private static byte[] withoutDelimiter(byte[] f) { return f.length > 1 && f[0] == 0x12 && f[1] == 0 ? java.util.Arrays.copyOfRange(f, 2, f.length) : f; }

    /** Codec settings box: the stream's own sequence header, with the profile, level and tier copied out of it. */
    private static byte[] av1C(byte[] key) {
        if ((key[0] >> 3 & 15) != 1) throw new IllegalStateException("Stream does not start with a sequence header");
        int at = 1, len = 0; for (int s = 0; ; s += 7) { int b = key[at++]; len |= (b & 127) << s; if (b >= 0) break; }
        byte[] obu = java.util.Arrays.copyOfRange(key, 0, at + len); int a = key[at] & 255, b = key[at + 1] & 255, c = key[at + 2] & 255;
        int profile = a >> 5; if ((a & 0x0c) != 0) throw new IllegalStateException("Unexpected sequence header");        // reduced header or timing info
        // still(3) reduced(4) timing(5) display-delay(6) points(7..11) idc(12..23) level(24..28) tier(29, when level > 7)
        int level = (key[at + 3] & 255) >> 3, tier = level > 7 ? (key[at + 3] & 255) >> 2 & 1 : 0;
        return box("av1C", (byte) 0x81, (byte) (profile << 5 | level), (byte) (tier << 7 | (profile == 1 ? 0 : 0x0c)), (byte) 0, obu);
    }

    private static byte[] full(String type, int version, int flags, Object... parts) { return box(type, version << 24 | flags, bytes(parts)); }
    private static byte[] box(String type, Object... parts) { byte[] b = bytes(parts); return bytes(b.length + 8, type, b); }
    private static byte[] bytes(Object... parts) {
        var o = new ByteArrayOutputStream(); var d = new DataOutputStream(o);
        try {
            for (Object p : parts) switch (p) {
                case Byte v -> d.writeByte(v); case Short v -> d.writeShort(v); case Integer v -> d.writeInt(v); case Long v -> d.writeLong(v);
                case byte[] v -> d.write(v); case int[] v -> { for (int i : v) d.writeInt(i); }
                case String v -> d.write(v.getBytes(StandardCharsets.US_ASCII)); default -> throw new IllegalArgumentException(p.getClass().getName());
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return o.toByteArray();
    }
}
