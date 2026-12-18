package chicago.tools;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.zip.GZIPOutputStream;

/** Runs the Overpass query and stores the gzipped JSON. The public server is often busy, so it backs off and retries. */
public final class FetchMap {
    public static void main(String[] a) throws Exception {
        String form = "data=" + URLEncoder.encode(Files.readString(Path.of(a[0])), StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(URI.create("https://overpass-api.de/api/interpreter")).timeout(Duration.ofMinutes(3))
            .header("User-Agent", "osm-prototype/0.1").header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        try (var http = HttpClient.newHttpClient()) {
            for (int wait = 15, n = 1; ; wait *= 2, n++) {
                var r = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                System.out.println("attempt " + n + ": HTTP " + r.statusCode() + ", " + r.body().length + " bytes");
                if (r.statusCode() == 200) {
                    String tail = new String(r.body(), Math.max(0, r.body().length - 400), Math.min(400, r.body().length), StandardCharsets.UTF_8);
                    if (tail.contains("\"remark\"")) throw new IOException("Overpass stopped early: " + tail);
                    Path out = Path.of(a[1]); Files.createDirectories(out.toAbsolutePath().getParent());
                    try (var z = new GZIPOutputStream(Files.newOutputStream(out))) { z.write(r.body()); }
                    return;
                }
                if (n == 7) throw new IOException("Overpass kept refusing; try again later");
                Thread.sleep(wait * 1000L);
            }
        }
    }
}
