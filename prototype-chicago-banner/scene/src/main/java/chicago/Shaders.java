package chicago;

/** PROTOTYPE. GLSL 3.30 core; the WebGL shim swaps the first line for "#version 300 es". Every u_t term uses whole cycles so the loop is exact. */
final class Shaders {
    static final String HEAD = """
        #version 330 core
        precision highp float; precision highp int;
        #define TAU 6.28318530718
        float hash(vec2 p) { p = fract(p * vec2(.1031, .1030)); p += dot(p, p.yx + 33.33); return fract((p.x + p.y) * p.x); }
        uniform mat4 u_vp; uniform vec3 u_eye; uniform float u_t, u_mirror, u_px, u_h; uniform vec2 u_fog;
        """;
    static final String COMMON = """
        out vec4 o;
        vec3 horizon = vec3(.155, .105, .185);
        vec3 fog(vec3 c, vec3 p) {
            float d = smoothstep(u_fog.x, u_fog.y, distance(p, u_eye));
            return mix(c, horizon * mix(1., .55, clamp(p.y / 450., 0., 1.)), d);
        }
        """;
    static final String CITY_VS = """
        layout(location=0) in vec4 a_p; layout(location=1) in vec4 a_n;
        out vec3 v_p; out float v_aux; out vec2 v_n; flat out int v_kind; flat out float v_seed;
        flat out vec4 v_win; flat out vec3 v_tint, v_stone;                   // per-building style, worked out once per corner rather than per pixel
        void main() {
            v_p = a_p.xyz * .1; v_aux = a_p.w * .1; v_n = (a_n.xy - 127.) / 127.; v_kind = int(a_n.z); v_seed = a_n.w;
            float s = v_seed, r1 = hash(vec2(s, 3.)), r3 = hash(vec2(s, 17.));
            v_win = vec4(r1 < .3 ? vec2(3.4, 7.6) : r1 < .6 ? vec2(7.5, 3.9) : vec2(4.6, 4.2), mix(.18, .5, hash(vec2(s, 9.))), hash(vec2(s, 77.)));
            v_tint = mix(mix(vec3(1., .62, .26), vec3(1., .82, .55), r3), vec3(.62, .82, 1.), step(.74, r3) * .85);
            v_stone = mix(vec3(.055, .075, .15), vec3(.11, .085, .14), hash(vec2(s, 1.)));
            vec3 p = v_p; if (u_mirror > .5) p.y = -10. - p.y;
            gl_Position = u_vp * vec4(p, 1);
        }
        """;
    static final String CITY_FS = """
        in vec3 v_p; in float v_aux; in vec2 v_n; flat in int v_kind; flat in float v_seed;
        flat in vec4 v_win; flat in vec3 v_tint, v_stone;
        vec3 windows(vec2 n) {
            float s = v_seed; vec2 cell = v_win.xy;                                 // ribbons, bands or grid
            float u = dot(v_p.xz, vec2(-n.y, n.x));
            vec2 q = vec2(u + s * 3.1, v_p.y) / cell, id = floor(q), f = fract(q), w = fwidth(q);
            float lod = smoothstep(.45, 1.1, max(w.x, w.y));
            float h = hash(id + vec2(s * 1.7, n.x * 31. + s)), floorLit = hash(vec2(id.y, s + 41.));
            float want = v_win.z + (floorLit > .88 ? .4 : 0.);
            float tw = h > .965 ? step(.0, sin(TAU * (u_t + h * 57.))) : 1.;                       // a few rooms switch once per loop
            vec2 m = smoothstep(vec2(.12) - w * .5, vec2(.12) + w * .5, f) * (1. - smoothstep(vec2(.8) - w * .5, vec2(.8) + w * .5, f));
            float lit = step(h, want) * tw * m.x * m.y * mix(.45, 1.25, hash(id.yx + s));
            lit = mix(lit, want * .36, lod);
            return lit * v_tint;
        }
        void main() {
            vec3 c; vec2 n = v_n; float side = v_n.x;
            float face = .5 + .5 * dot(n, normalize(vec2(.75, -.65)));                                 // moon over the lake
            if (v_kind == 3) {
                c = v_stone * mix(.4, 1.8, face) + windows(n) * .95;
                c += vec3(.55, .27, .09) * exp(-v_p.y / 13.) * .55;                                    // street glow climbing the base
                float crown = v_win.w;
                if (v_aux > 150. && crown > .45) {
                    vec3 k = crown > .85 ? vec3(.25, .5, 1.) : crown > .7 ? vec3(1., .3, .25) : vec3(1., .85, .6);
                    c += k * smoothstep(16., 0., v_aux - v_p.y) * .6;
                }
            } else if (v_kind == 4) {
                c = v_stone * mix(1.3, 2.3, length(n) > .1 ? face : .5);
                if (v_aux > 440.) c = vec3(.75, .8, .95);                                              // the Willis antennas
            } else if (v_kind == 2 || v_kind == 7) {
                c = vec3(.1, .08, .085) + vec3(.6, .32, .11) * .42 * (.65 + .35 * cos(v_aux * TAU / 32.)) * (1. - .35 * side * side);
                bool one = v_kind == 2; float lanes = one ? side * 1.5 + 1.5 : (side * .5 + .5) * 4.;
                float lane = clamp(floor(lanes), 0., one ? 2. : 3.), dir = one || side > 0. ? 1. : -1.;
                // dashes advance five slots per loop over a pattern that repeats every five slots
                float g = (v_aux * dir) / 44. - 5. * u_t + hash(vec2(lane, v_seed)) * 5.; float slot = mod(floor(g), 5.);
                float present = step(.38, hash(vec2(slot + lane * 7., v_seed + 5.)));
                float a = fract(g) * 44., lx = abs(fract(lanes) - .5);
                float beam = smoothstep(6., 0., abs(a - 24.)) , tail = smoothstep(3.5, 0., abs(a - 12.));
                // headlights if the car is coming at us, tail lights if it is leaving
                float ang = (v_n.y) * TAU * .5; vec2 hd = vec2(cos(ang), -sin(ang)) * dir;
                float toward = smoothstep(-.25, .25, dot(normalize(u_eye.xz - v_p.xz), hd));
                c += present * smoothstep(.45, .1, lx) * (vec3(1., .9, .7) * beam * mix(.35, 1.25, toward) + vec3(1., .07, .03) * tail * mix(1.3, .1, toward));
            } else if (v_kind == 0) { c = vec3(.15, .1, .095);
            } else if (v_kind == 1) { c = vec3(.025, .085, .07);
            } else if (v_kind == 10) { c = vec3(.03, .105, .08) * mix(.5, 1.6, face) * (.7 + .6 * hash(vec2(v_seed, 2.)));
            } else if (v_kind == 8) {
                c = v_seed > .5 ? vec3(.3, .23, .19) * mix(.4, 1.2, face) : vec3(.12, .1, .12) + vec3(.4, .2, .08) * .3 * smoothstep(-5., 1., v_p.y);
            } else if (v_kind == 9) {
                float tie = step(.5, fract(v_aux / 2.2)), rail = smoothstep(.12, .04, abs(abs(side) - .48));
                float k = smoothstep(.6, .15, fwidth(v_aux / 2.2));
                c = vec3(.07, .055, .06) + vec3(.06, .04, .03) * mix(.5, tie, k) + vec3(.3, .32, .38) * rail;
                if (v_seed > .5) c += vec3(.12, .065, .025);
            } else if (v_kind == 6) {
                // bridge truss: chords and diagonals cut out of one quad; top chord height is in the seed
                float y = v_p.y, top = v_seed * .1; float bay = fract(v_aux / 9.), d = abs(abs(bay - .5) * 2. - fract((y) / max(top, .1)));
                float base = fwidth(y);
                if (!(d < .16 || bay < .09 || y < 1.1 + base || y > top - .25)) discard;
                c = vec3(.36, .13, .1) * mix(.65, 1.4, face) + vec3(.35, .16, .06) * .5;
            } else { c = vec3(.085, .07, .09) * mix(.6, 1.6, face) + vec3(.35, .17, .06) * .3 * exp(-max(v_p.y, 0.) / 9.); }
            c = fog(c, v_p);
            if (u_mirror > .5) {
                // where this ray crossed the water, let ripples tear the reflection
                vec3 p = vec3(v_p.x, -10. - v_p.y, v_p.z), q = mix(u_eye, p, (u_eye.y + 5.) / (u_eye.y - p.y));
                float r = sin(q.x * .31 + q.z * .07 + TAU * 3. * u_t) + sin(q.x * .17 - q.z * .11 - TAU * 2. * u_t) + sin(q.x * .05 + q.z * .023 + TAU * u_t);
                c *= .75 + .28 * r; c = max(c, 0.);
            }
            o = vec4(c, 1);
        }
        """;
    static final String LIGHT_VS = """
        layout(location=0) in vec3 a_p; layout(location=1) in vec2 a_k;
        out vec3 v_c; out vec3 v_w;
        void main() {
            vec3 p = a_p * .1; v_w = p; if (u_mirror > .5) p.y = -10. - p.y;
            gl_Position = u_vp * vec4(p, 1);
            bool beacon = a_k.x > .5; float px = (beacon ? 11. : 7.) * u_px / gl_Position.w, least = (beacon ? 3.2 : 1.6) * u_h / 400.;
            gl_PointSize = clamp(px, least, 60. * u_h / 400.);
            float fade = min(1., px / least);
            float cyc = 6. + mod(a_k.y, 3.);
            v_c = beacon ? vec3(1., .1, .06) * pow(.5 + .5 * sin(TAU * (cyc * u_t + a_k.y / 255.)), 3.) * 1.3
                         : mix(vec3(1., .56, .2), vec3(1., .78, .5), step(.7, a_k.y / 255.)) * .62 * mix(.45, 1., fade);
            if (u_mirror > .5) v_c *= .5;
        }
        """;
    static final String LIGHT_FS = """
        in vec3 v_c; in vec3 v_w;
        void main() {
            float d = length(gl_PointCoord - .5) * 2.; if (d > 1.) discard;
            float k = pow(1. - d, 2.5) * .75 + smoothstep(.34, .2, d) * .8;
            float f = smoothstep(u_fog.x, u_fog.y, distance(v_w, u_eye));
            o = vec4(v_c * k * (1. - .8 * f), 1);
        }
        """;
    static final String WATER_VS = """
        layout(location=0) in vec3 a_p; out vec3 v_p;
        void main() { v_p = a_p; gl_Position = u_vp * vec4(a_p, 1); }
        """;
    static final String WATER_FS = """
        in vec3 v_p;
        void main() {
            vec2 p = v_p.xz; vec3 e = normalize(u_eye - v_p);
            float w = sin(p.x * .045 + p.y * .02 + TAU * u_t) + sin(p.x * .021 - p.y * .052 - TAU * 2. * u_t) + sin(p.x * .11 + p.y * .083 + TAU * 3. * u_t);
            float far = smoothstep(.25, .02, e.y), chop = smoothstep(1.3, 2.6, w) * smoothstep(2.5, .3, fwidth(p.x * .11) * 4.);
            vec3 c = mix(vec3(.025, .15, .235), vec3(.07, .06, .12), far) + vec3(.05, .085, .14) * chop;
            c = fog(c, v_p);
            o = vec4(c, mix(mix(.72, .42, far), 1., smoothstep(u_fog.x, u_fog.y, distance(v_p, u_eye))));
        }
        """;
    static final String CAR_VS = """
        layout(location=0) in vec4 a_p; uniform vec4 u_cars[96];
        out vec3 v_p, v_l; flat out float v_face, v_side;
        void main() {
            vec4 k = u_cars[gl_InstanceID]; float c = cos(k.w), s = sin(k.w);
            v_l = a_p.xyz; v_face = a_p.w; v_side = float(gl_InstanceID);
            v_p = k.xyz + vec3(a_p.x * c - a_p.z * s, a_p.y, a_p.x * s + a_p.z * c);
            gl_Position = u_vp * vec4(v_p, 1);
        }
        """;
    static final String CAR_FS = """
        in vec3 v_p, v_l; flat in float v_face, v_side;
        void main() {
            vec3 c = vec3(.34, .37, .44);
            if (v_face < .5) {
                float band = step(1.3, v_l.y) * step(v_l.y, 2.8), bay = fract(v_l.x / 2.3);
                c = mix(c * .6, vec3(1., .88, .6) * 1.25, band * max(step(.16, bay), step(.5, fwidth(v_l.x / 2.3))));
            } else if (v_face > 2.5) c = v_l.y > 1.4 && v_l.y < 2.9 ? (v_face < 3.5 ? vec3(1., .95, .8) : vec3(1., .12, .06)) : c * .5;
            o = vec4(fog(c, v_p), 1);
        }
        """;
    static final String SKY_VS = """
        out vec2 v_q;
        void main() { v_q = vec2(gl_VertexID == 1 ? 3. : -1., gl_VertexID == 2 ? 3. : -1.); gl_Position = vec4(v_q, 1, 1); }
        """;
    static final String SKY_FS = """
        in vec2 v_q; uniform vec3 u_f, u_r, u_u;
        void main() {
            vec3 d = normalize(u_f + u_r * v_q.x + u_u * v_q.y); float y = max(d.y, 0.);
            vec3 c = mix(horizon, vec3(.035, .04, .11), smoothstep(0., .13, y)); c = mix(c, vec3(.008, .014, .045), smoothstep(.08, .45, y));
            vec2 g = vec2(atan(d.z, d.x), d.y) * 190., id = floor(g), f = fract(g) - .5; float h = hash(id + 400.);
            vec2 off = (vec2(hash(id + 9.), hash(id + 21.)) - .5) * .7;
            float star = step(.93, h) * smoothstep(.11, .0, length(f - off)) * (.6 + .4 * sin(TAU * (2. * u_t + h * 90.)));
            o = vec4(c + star * vec3(.8, .85, 1.) * smoothstep(.02, .12, y), 1);
        }
        """;
}
