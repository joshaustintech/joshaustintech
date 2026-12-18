package chicago;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** A private headless Chrome, used for the AV1 encoder it contains and to decode pictures exactly as a visitor's browser would. */
final class Chrome implements AutoCloseable {
    private final Path profile = Files.createTempDirectory("chicago-chrome");
    private final Process process;
    private final WebSocket socket;
    private final Map<Integer, CompletableFuture<String>> answers = new ConcurrentHashMap<>();
    private int id;

    Chrome(String url) throws Exception {
        process = new ProcessBuilder(find(), "--headless=new", "--remote-debugging-port=0", "--user-data-dir=" + profile, "--no-first-run", "--disable-extensions", "about:blank")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            Path port = profile.resolve("DevToolsActivePort");
            for (int i = 0; !(Files.exists(port) && Files.readString(port).contains("\n")); i++) {
                if (i > 600 || !process.isAlive()) throw new IOException("Chrome did not start");
                Thread.sleep(50);
            }
            HttpClient http = HttpClient.newHttpClient();
            String tab = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + Files.readString(port).lines().findFirst().orElseThrow() + "/json/new?" + url))
                .PUT(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).body();
            StringBuilder text = new StringBuilder();
            socket = http.newWebSocketBuilder().buildAsync(URI.create(tab.replaceAll("(?s).*\"webSocketDebuggerUrl\":\\s*\"([^\"]+)\".*", "$1")), new WebSocket.Listener() {
                public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) {
                    text.append(d);
                    if (last) {
                        String s = text.toString(); text.setLength(0);
                        var m = java.util.regex.Pattern.compile("^\\{\"id\":(\\d+)").matcher(s);
                        if (m.find()) answers.remove(Integer.parseInt(m.group(1))).complete(s);
                    }
                    w.request(1); return null;
                }
            }).join();
            for (int i = 0; !eval("String(window.ready)").equals("true"); i++) { if (i > 200) throw new IOException("Page did not load"); Thread.sleep(50); }
        } catch (Exception e) { process.destroy(); throw e; }
    }

    /** Runs a script that yields a string, waiting for promises. */
    synchronized String eval(String js) throws Exception {
        var answer = new CompletableFuture<String>(); answers.put(++id, answer);
        socket.sendText("{\"id\":" + id + ",\"method\":\"Runtime.evaluate\",\"params\":{\"awaitPromise\":true,\"returnByValue\":true,\"expression\":\""
            + js.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"}}", true).join();
        String s = answer.get(60, TimeUnit.MINUTES);
        var m = java.util.regex.Pattern.compile("\"type\":\"string\",\"value\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(s);
        if (s.contains("exceptionDetails") || !m.find()) throw new IOException("Chrome: " + s);
        return m.group(1);
    }

    private static String find() {
        if (System.getenv("CHROME") != null) return System.getenv("CHROME");
        for (String p : List.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", "/usr/bin/google-chrome", "/usr/bin/chromium", "C:/Program Files/Google/Chrome/Application/chrome.exe"))
            if (Files.exists(Path.of(p))) return p;
        throw new IllegalStateException("Chrome not found; set CHROME to its path");
    }

    public void close() throws Exception {
        process.destroy(); process.waitFor();
        try (var f = Files.walk(profile)) { f.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete()); } catch (Exception e) { /* temp dir */ }
    }
}
