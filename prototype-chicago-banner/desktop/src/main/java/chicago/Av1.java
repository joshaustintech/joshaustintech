package chicago;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

/** Encodes frames as AV1 with the encoder inside Chrome, and shows finished pictures back as Chrome displays them. */
final class Av1 implements AutoCloseable {
    private static final String PAGE = """
        <!doctype html><script>
        // frames arrive as planar YUV; only a few are in flight, so any length fits in memory
        async function encode(job, n, w, h, fps, q, mode, hint, gop) {
          const config = { codec: 'av01.0.12M.08', width: w, height: h, framerate: fps, latencyMode: mode, bitrateMode: q > 63 ? 'variable' : 'quantizer' };
          if (q > 63) config.bitrate = q * 1000;                                // above the quantizer range, q is kbit/s
          if (hint.startsWith('L')) config.scalabilityMode = hint; else if (hint) config.contentHint = hint;
          if (!(await VideoEncoder.isConfigSupported(config)).supported) throw Error('no AV1 encoder');
          const sizes = [], parts = []; let failed = null;
          const enc = new VideoEncoder({ error: e => failed = e, output: c => { const b = new Uint8Array(c.byteLength); c.copyTo(b); parts.push(b); sizes.push(b.length); } });
          enc.configure(config);
          const get = i => fetch(`/frame/${job}/${i}`).then(r => { if (!r.ok) throw Error('frame ' + i); return r.arrayBuffer(); });
          const ahead = []; for (let i = 0; i < Math.min(4, n); i++) ahead.push(get(i));
          for (let i = 0; i < n; i++) {
            const data = await ahead.shift(); if (i + 4 < n) ahead.push(get(i + 4));
            const f = new VideoFrame(data, { format: 'I420', codedWidth: w, codedHeight: h, timestamp: Math.round(i * 1e6 / fps), duration: Math.round(1e6 / fps),
              colorSpace: { primaries: 'bt709', transfer: 'iec61966-2-1', matrix: 'bt709', fullRange: true } });
            enc.encode(f, q > 63 ? { keyFrame: i % gop === 0 } : { keyFrame: i % gop === 0, av1: { quantizer: q } }); f.close();
            while (enc.encodeQueueSize > 4 && !failed) await new Promise(r => setTimeout(r, 1));
            if (failed) throw failed;
          }
          await enc.flush(); enc.close();
          await fetch(`/done/${job}`, { method: 'POST', body: new Blob([new Uint32Array([sizes.length, ...sizes]), ...parts]) });
          return 'ok';
        }
        async function show(job, type, w, h) {
          const d = new ImageDecoder({ data: await (await fetch(`/file/${job}`)).arrayBuffer(), type });
          await d.completed; await d.tracks.ready; const t = d.tracks.selectedTrack, g = new OffscreenCanvas(w, h).getContext('2d', { willReadFrequently: true });
          g.imageSmoothingQuality = 'high';
          for (let i = 0; i < t.frameCount; i++) {
            const { image } = await d.decode({ frameIndex: i }); g.drawImage(image, 0, 0, w, h); image.close();
            await fetch(`/shown/${job}/${i}`, { method: 'POST', body: g.getImageData(0, 0, w, h).data });
          }
          return t.frameCount + ' ' + t.repetitionCount;
        }
        window.ready = true;
        </script>""";

    private final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<Integer, IntFunction<byte[]>> sources = new ConcurrentHashMap<>();
    private final Map<Integer, byte[]> done = new ConcurrentHashMap<>();
    private final Map<Integer, Path> files = new ConcurrentHashMap<>();
    private final Map<Integer, BiConsumer<Integer, byte[]>> viewers = new ConcurrentHashMap<>();
    private final Chrome chrome;
    private int jobs;

    Av1() throws Exception {
        server.setExecutor(pool);
        server.createContext("/", x -> {
            try (x) {
                String[] p = x.getRequestURI().getPath().split("/"); byte[] out = {};
                int job = p.length > 2 ? Integer.parseInt(p[2]) : 0;
                switch (p.length > 1 ? p[1] : "") {
                    case "" -> { x.getResponseHeaders().set("Content-Type", "text/html"); out = PAGE.getBytes(); }
                    case "frame" -> out = sources.get(job).apply(Integer.parseInt(p[3]));
                    case "file" -> out = Files.readAllBytes(files.get(job));
                    case "done" -> done.put(job, x.getRequestBody().readAllBytes());
                    case "shown" -> viewers.get(job).accept(Integer.parseInt(p[3]), x.getRequestBody().readAllBytes());
                    default -> { x.sendResponseHeaders(404, -1); return; }
                }
                x.sendResponseHeaders(200, out.length == 0 ? -1 : out.length); if (out.length > 0) x.getResponseBody().write(out);
            } catch (RuntimeException e) { e.printStackTrace(); throw e; }
        });
        server.start();
        chrome = new Chrome("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    List<byte[]> encode(int n, int w, int h, int fps, int q, String mode, String hint, int gop, IntFunction<byte[]> frames) throws Exception {
        int job = ++jobs; sources.put(job, frames);
        chrome.eval("encode(%d,%d,%d,%d,%d,%d,'%s','%s',%d)".formatted(job, n, w, h, fps, q, mode, hint, gop));
        sources.remove(job);
        ByteBuffer b = ByteBuffer.wrap(done.remove(job)).order(java.nio.ByteOrder.LITTLE_ENDIAN); int[] sizes = new int[b.getInt()];
        for (int i = 0; i < sizes.length; i++) sizes[i] = b.getInt();
        List<byte[]> out = new ArrayList<>(); for (int s : sizes) { byte[] f = new byte[s]; b.get(f); out.add(f); }
        if (out.size() != n) throw new IOException("Expected " + n + " frames, got " + out.size());
        return out;
    }

    /** Hands every frame of a picture file to the viewer as RGBA at w x h; answers "frames repetitions". */
    String show(Path file, String type, int w, int h, BiConsumer<Integer, byte[]> viewer) throws Exception {
        int job = ++jobs; files.put(job, file); viewers.put(job, viewer);
        return chrome.eval("show(" + job + ",'" + type + "'," + w + "," + h + ")");
    }

    /** BT.709 full-range planar YUV, colour averaged over 2 x 2 pixels. */
    static byte[] i420(int[] rgb, int w, int h) {
        byte[] o = new byte[w * h * 3 / 2]; int u = w * h, v = u + u / 4;
        for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) {
            float r = 0, g = 0, b = 0;
            for (int k = 0; k < 4; k++) {
                int at = (y + k / 2) * w + x + k % 2, p = rgb[at], pr = p >> 16 & 255, pg = p >> 8 & 255, pb = p & 255;
                r += pr; g += pg; b += pb; o[at] = (byte) Math.round(.2126f * pr + .7152f * pg + .0722f * pb);
            }
            float l = .2126f * r + .7152f * g + .0722f * b;
            o[u++] = (byte) clamp(128 + (b - l) / 4 / 1.8556f); o[v++] = (byte) clamp(128 + (r - l) / 4 / 1.5748f);
        }
        return o;
    }
    private static int clamp(float f) { return Math.max(0, Math.min(255, Math.round(f))); }

    public void close() throws Exception { chrome.close(); server.stop(0); pool.close(); }
}
