# PROTOTYPE: Chicago at night, for the profile banner

**Question:** which view of the city should the banner show?
**Answer:** B, the Living map, with the camera circling the Sears (Willis) Tower once every two minutes, always pointed at it.
The other views (A River panorama, C Ride the Loop, D Lakefront skyline) are still here behind `?variant=` and the arrow keys.

Needs a JDK (built with 27); Gradle downloads itself. Rendering the banner and the benchmarks also need Google Chrome (`CHROME` overrides its path).

```sh
./gradlew :web:serve        # build everything, then open http://localhost:8093
./gradlew :desktop:run      # the same scene in a native LWJGL window
./gradlew :desktop:banner   # render the two-minute loop to banners/B.avif  (-Pwidth -Pheight -Pfps -Pkbps)
./gradlew :desktop:climb    # score banner settings for quality and size (-Ptry="av1:1692:528:24:200 webp:800:250:8:10")
./gradlew :web:bench        # measure frame rate in headless Chrome
./gradlew :tools:fetchMap   # optional: download a fresh OpenStreetMap snapshot
```

GitHub READMEs cannot run scripts, so the profile shows the rendered `.avif`. On every push to `main` that touches this folder,
`.github/workflows/banner.yml` builds the project, renders the loop and replaces the `banner` branch the profile README points at.

- `map/`: the Overpass query and the OpenStreetMap snapshot it returned
- `tools/`: map download, baking to a low-poly mesh (JTS), and the benchmark
- `scene/`: all rendering code, compiled against real LWJGL 3 (`GL33C`, `GLFW`)
- `desktop/`: runs it natively and renders the banner
- `web/`: the same scene bytecode through TeaVM; small `org.lwjgl.*` stand-ins call WebGL2

## Frame rate

Living map at 1692×528 on an Apple M5, headless Chrome. "No GPU" is Chrome's CPU renderer, the worst case. Steps are cumulative.

| Step | 60 Hz | 75 Hz | 120 Hz | 144 Hz | GPU frame | No-GPU frame | Triangles |
|---|---|---|---|---|---|---|---|
| Start | 60 | **37.5** | 60 | 48 | 1.3 ms | 94 ms | 316k |
| 1. Frame limiter no longer drops every other 75 Hz refresh | 60 | **75** | 60 | 72 | 1.3 ms | 95 ms | 316k |
| 2. City drawn before sky and reflections; only waterside buildings reflected | 60 | 75 | 60 | 72 | 0.9 ms | 71 ms | 215k |
| 3. Back faces skipped | 60 | 75 | 60 | 72 | 0.9 ms | 61 ms | 215k |
| 4. Per-building maths moved out of the pixel shader | 60 | 75 | 60 | 72 | 1.0–2.6 ms (noise) | 58 ms | 215k |
| 5. Off-screen 400 m tiles skipped, nearest drawn first | 60 | 75 | 60 | 72 | 1.0–2.6 ms (noise) | 42 ms | 71k |
| 6. Resolution drops to about half if the GPU cannot keep up | 60 | 75 | 60 | 72 | 1.0 ms | 27 ms (26 fps) | 71k |

75, 120 and 144 Hz are emulated by the benchmark.

## Banner quality

The banner is AV1 video inside an AVIF image, encoded by the AV1 encoder in headless Chrome. `:desktop:climb` decodes each candidate in Chrome, scales it to
1692×528 (what a Retina profile page shows) and compares it with lossless 24 fps frames, so blur, coding damage and choppiness all count.
MS-SSIM is in dB, higher is better. Sizes are projected from three 4 s clips.

| Setting | Full loop | MS-SSIM |
|---|---|---|
| WebP 800×250, 8 fps (before) | 16.7 MB | 6.0 dB |
| AV1 800×250, 8 fps, 1000 kbit/s | 14.5 MB | 7.0 dB |
| AV1 1280×400, 24 fps, 350 kbit/s | 8.6 MB | 8.7 dB |
| AV1 1440×450, 24 fps, 250 kbit/s | 10.5 MB | 9.4 dB |
| AV1 1692×528, 12 fps, 200 kbit/s | 6.8 MB | 10.1 dB |
| AV1 1692×528, 16 fps, 200 kbit/s | 7.8 MB | 10.3 dB |
| **AV1 1692×528, 24 fps, 200 kbit/s (chosen)** | **11.5 MB** | **12.3 dB** |
| AV1 1692×528, 24 fps, 700 kbit/s | 15.0 MB | 12.7 dB |
| AV1 1692×528, 24 fps, 1000 kbit/s | 23.1 MB | 14.4 dB |

Scored over the finished two-minute files: WebP 16.5 MB, 6.1 dB; AVIF 10.7 MB, 12.1 dB. At the chosen setting the encoder is already at its
coarsest, so asking for fewer kbit/s saves little; smaller files need a lower frame rate.

## What is real

From OpenStreetMap: building footprints, streets, bridge positions, L and main-line tracks, river, lake, parks.
Heights are surveyed where tagged, otherwise from floor counts, otherwise guessed.
Stylised: window lights, crown colours, truss shapes, trestle leg spacing, street lamps, trees, traffic, train timing. Lower-level streets and tunnels are left out.

Map data © OpenStreetMap contributors, ODbL. Keep that credit beside the banner.
