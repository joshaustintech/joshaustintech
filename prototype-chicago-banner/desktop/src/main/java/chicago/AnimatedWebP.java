package chicago;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.Future;
import javax.imageio.*;

/** Joins individually encoded WebP stills into one endlessly looping file (RIFF container: VP8X, ANIM, then an ANMF per frame). */
final class AnimatedWebP {
    static byte[] still(BufferedImage img, float quality) throws IOException {
        ImageWriter w = ImageIO.getImageWritersByFormatName("webp").next(); ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); p.setCompressionType("Lossy"); p.setCompressionQuality(quality);
        var bytes = new ByteArrayOutputStream();
        try (var o = ImageIO.createImageOutputStream(bytes)) { w.setOutput(o); w.write(null, new IIOImage(img, null, null), p); } finally { w.dispose(); }
        ByteBuffer b = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        for (int at = 12; at + 8 <= b.limit(); ) {                              // keep only the picture chunk, padded to even length
            String id = new String(b.array(), at, 4, StandardCharsets.US_ASCII); int n = 8 + b.getInt(at + 4); n += n & 1;
            if (id.equals("VP8 ") || id.equals("VP8L")) { byte[] c = new byte[n]; System.arraycopy(b.array(), at, c, 0, Math.min(n, b.limit() - at)); return c; }
            at += n;
        }
        throw new IOException("No picture in encoded WebP");
    }

    static long write(Path file, int w, int h, int millis, List<Future<byte[]>> frames) throws Exception {
        try (var f = new RandomAccessFile(file.toFile(), "rw")) {
            f.setLength(0); f.write(chunk("RIFF", 4).putInt(0x50424557).array());                 // "WEBP"; length patched below
            f.write(u24(u24(chunk("VP8X", 10).putInt(2), w - 1), h - 1).array());                   // flag 2: animated
            f.write(chunk("ANIM", 6).putInt(0xff000000).putShort((short) 0).array());               // loop count 0: forever
            for (var frame : frames) {
                byte[] p = frame.get();
                f.write(u24(u24(u24(u24(u24(chunk("ANMF", 16), 0), 0), w - 1), h - 1), millis).put((byte) 2).array(), 0, 24);   // 2: no blending
                f.seek(f.getFilePointer() - 20); f.writeInt(Integer.reverseBytes(16 + p.length)); f.seek(f.getFilePointer() + 16); f.write(p);
            }
            long n = f.length(); f.seek(4); f.writeInt(Integer.reverseBytes((int) (n - 8))); return n;
        }
    }
    private static ByteBuffer chunk(String id, int size) { return ByteBuffer.allocate(8 + size).order(ByteOrder.LITTLE_ENDIAN).put(id.getBytes(StandardCharsets.US_ASCII)).putInt(size); }
    private static ByteBuffer u24(ByteBuffer b, int v) { return b.put((byte) v).put((byte) (v >> 8)).put((byte) (v >> 16)); }
}
