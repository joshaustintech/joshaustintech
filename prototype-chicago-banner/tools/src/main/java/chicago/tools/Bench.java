package chicago.tools;

import com.sun.net.httpserver.SimpleFileServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.concurrent.*;

/**
 * Objective frame-rate measurement: serves a built site to a private headless Chrome and reports, for the Living map,
 *   fps     frames actually drawn per second on 60, 75, 120 and 144 Hz displays, and the 95th percentile gap between them
 *   frame   cost of one frame in ms, CPU submit + GPU completion (forced with readPixels), median and p95 over the orbit
 * usage: Bench siteDir [label] [cssWidth] [dpr]
 */
public final class Bench {
    static final String PROBE = """
        (async () => {
          const until = async f => { for (let i = 0; i < 600 && !f(); i++) await new Promise(r => setTimeout(r, 50)); if (!f()) throw Error('timeout'); };
          await until(() => window.gl && /draw calls/.test(document.getElementById('status').textContent));
          for (let same = 0, w = 0; same < 20; same++) { if (gl.canvas.width !== w) { w = gl.canvas.width; same = 0; } await new Promise(r => setTimeout(r, 50)); }   // let resolution settle
          const clear = gl.clear, pct = (a, p) => a.slice().sort((x, y) => x - y)[Math.floor(a.length * p)];
          const at = []; gl.clear = function(m) { at.push(performance.now()); clear.call(gl, m); };
          const native = window.requestAnimationFrame, wait = ms => new Promise(r => setTimeout(r, ms)), rates = [];
          for (const hz of window.benchHz) {                              // 0 = Chrome's own 60 Hz vsync, others emulate that display
            let queue = [], alive = true;
            if (hz) {
              window.requestAnimationFrame = f => queue.push(f);
              const c = new MessageChannel(), step = 1000 / hz; let due = performance.now() + step;
              c.port1.onmessage = () => { const n = performance.now(); if (n >= due) { const q = queue, t = due; queue = []; due = Math.max(due + step, n); q.forEach(f => f(t)); } if (alive) c.port2.postMessage(0); };
              c.port2.postMessage(0);
            } else window.requestAnimationFrame = native;
            wake(); await wait(400); at.length = 0; await wait(2500);
            const gaps = at.slice(1).map((t, i) => t - at[i]);
            rates.push(`${hz || 60} Hz: ${(1000 * gaps.length / (at.at(-1) - at[0])).toFixed(1)} fps (p95 gap ${pct(gaps, .95).toFixed(1)} ms)`);
            alive = false; const left = queue; window.requestAnimationFrame = native; left.forEach(f => native(f));
          }
          gl.clear = clear;
          const real = window.nextFrame, px = new Uint8Array(4); let go = null; window.nextFrame = f => { go = f; };
          await until(() => go);
          const yieldNow = () => new Promise(r => { const c = new MessageChannel(); c.port1.onmessage = r; c.port2.postMessage(0); });
          const cpu = [], all = [], clock = performance.now.bind(performance); let jump = 0; performance.now = () => clock() + jump;
          for (let k = 0; k < window.benchFrames + 20; k++) {
            jump += 120000 / window.benchFrames;                                                    // samples spread over the whole two-minute orbit
            gl.readPixels(0, 0, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, px);
            const f = go; go = null; const t = clock(); f(); while (!go) await yieldNow();
            const s = clock(); gl.readPixels(0, 0, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, px);
            if (k >= 20) { cpu.push(s - t); all.push(clock() - t); }
          }
          performance.now = clock; window.nextFrame = real; real(go);
          const r = x => x.toFixed(2);
          return `${rates.join(', ')} | frame ${r(pct(all, .5))} ms, p95 ${r(pct(all, .95))} | submit ${r(pct(cpu, .5))} ms | ${gl.canvas.width}x${gl.canvas.height} | ${document.getElementById('status').textContent.split(' · ').slice(2, 4).join(', ')}`
            + (gl.getError() ? ' GL ERROR' : '');
        })()""";

    public static void main(String[] a) throws Exception { run(a, false); run(a, true); }

    /** software: Chrome's CPU rasteriser, a stand-in for a machine with no usable GPU. */
    static void run(String[] a, boolean software) throws Exception {
        Path site = Path.of(a[0]).toAbsolutePath().normalize();
        String label = a.length > 1 ? a[1] : "current"; int width = a.length > 2 ? Integer.parseInt(a[2]) : 1200; String dpr = a.length > 3 ? a[3] : "2";
        var server = SimpleFileServer.createFileServer(new InetSocketAddress("127.0.0.1", 0), site, SimpleFileServer.OutputLevel.NONE);
        server.start();
        Path profile = Files.createTempDirectory("chicago-bench");
        String chrome = System.getenv().getOrDefault("CHROME", "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        var command = new java.util.ArrayList<>(java.util.List.of(chrome, "--headless=new", "--remote-debugging-port=0", "--user-data-dir=" + profile, "--no-first-run", "--disable-extensions",
            "--window-size=" + width + ",900", "--force-device-scale-factor=" + dpr, "about:blank"));
        if (software) command.addAll(1, java.util.List.of("--use-angle=swiftshader", "--enable-unsafe-swiftshader"));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            Path port = profile.resolve("DevToolsActivePort");
            for (int i = 0; i < 200 && !(Files.exists(port) && Files.readString(port).contains("\n")); i++) Thread.sleep(50);
            String base = "http://127.0.0.1:" + Files.readString(port).lines().findFirst().orElseThrow();
            HttpClient http = HttpClient.newHttpClient();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/index.html?variant=B";
            String tab = http.send(HttpRequest.newBuilder(URI.create(base + "/json/new?" + url)).PUT(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).body();
            String ws = tab.replaceAll("(?s).*\"webSocketDebuggerUrl\":\\s*\"([^\"]+)\".*", "$1");
            String js = "window.benchHz = " + (software ? "[0]; window.benchFrames = 60" : "[0, 75, 120, 144]; window.benchFrames = 240") + ";" + PROBE, out = "";
            for (int tries = 0; tries < 20; tries++) {                           // the first attempt can land while the tab is still navigating
                var answer = new CompletableFuture<String>(); var text = new StringBuilder();
                WebSocket socket = http.newWebSocketBuilder().buildAsync(URI.create(ws), new WebSocket.Listener() {
                    public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { text.append(d); if (last) answer.complete(text.toString()); w.request(1); return null; }
                }).join();
                socket.sendText("{\"id\":1,\"method\":\"Runtime.evaluate\",\"params\":{\"awaitPromise\":true,\"expression\":\"" + js.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"}}", true).join();
                out = answer.get(120, TimeUnit.SECONDS); socket.abort();
                if (!out.contains("context was destroyed") && !out.contains("null")) break;
            }
            System.out.println(label + (software ? " | no GPU | " : " | GPU | ") + (out.contains("\"value\":\"") ? out.replaceAll("(?s).*\"value\":\"(.*?)\"}.*", "$1") : out));
        } finally {
            p.destroy(); p.waitFor(); server.stop(0);
            try (var f = Files.walk(profile)) { f.sorted(java.util.Comparator.reverseOrder()).forEach(x -> x.toFile().delete()); } catch (Exception e) { /* temp dir */ }
        }
    }
}
