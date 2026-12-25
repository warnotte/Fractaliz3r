package org.fractalizer.test;

import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.Atmosphere;
import org.fractalizer.ui.GLSLFractalizerController;

import javafx.application.Platform;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A flight with the sun's rays in the air, as a film: the camera follows a smooth curve through
 * waypoints as in {@link FlightFilm}, and each waypoint may say what the atmosphere is there:
 * where the sun stands, its colour and strength, how dense the air is and what colour. Between
 * two waypoints everything goes smoothly from one to the other, so the sun moves, a day passes,
 * the air thickens (the timeline's lightDir, lightColor, lightIntensity, fogDensity, fogColor and
 * fogScattering tracks). The pace is even in what changes: the way travelled, the turn of the
 * view and the turn of the sun all count, so the camera may rest while the sun goes on.
 * What comes out first is the animated preset; the frames are drawn from it by {@link PresetFilm}.
 *
 * Usage: scene outDir WxH samples seconds fps path.txt [name=NAME] [ease=1] [turn=0.6] [sunpace=0.8]
 *        [bloom=0.2] [vignette=0.25] [fogsteps=32] [key=from..to | key=from:to ...]
 *   path.txt: "ex ey ez tx ty tz [word ...]" per line, '#' starts a comment. Words, each staying
 *   true for the waypoints after it until another says otherwise:
 *     atmo=GOLDEN_HOUR   an atmosphere of the Environment panel: its sun (place, colour, strength) and its air
 *     sun=0.585,0.6,1    the sun right, up and forward of the camera at this waypoint
 *     sunw=x,y,z         the sun as a direction of the world;  sun=keep: where it stood at the waypoint before
 *     air=0.3 scatter=0.8 strength=7 suncol=r,g,b aircol=r,g,b
 *     wait=1.5           more time arriving at this waypoint, as so much way travelled (this waypoint only)
 *     roll=20            the camera rolled about its view by so many degrees
 *     any other word     a parameter of the scene as the timeline names it (scale=3.1 for every node that has
 *                        a scale, Nave.scale=3.1 for one, fov=60): its value at this waypoint
 *   bloom=0.3 and vignette=0.25 switch these on in the film's display settings; fogsteps=16 draws the air
 *   with fewer samples than the 32 a ray gets otherwise (a heavy scene).
 *   A path that names no atmosphere starts with SUN_RAYS (its sun, colour, strength and air), not with the
 *   scene's own light. The pace follows the way travelled, the turn of the view and the turn of the sun: a
 *   waypoint that changes only the air, a colour or a parameter, at the same place, needs wait= to take time.
 *   The film always has the fog on and the depth of field off.
 *   samples = 0 writes the preset and stops; seconds = 0 draws one still per waypoint instead of a film.
 *   The preset is saved with the fast preview shading off: played in the viewport it keeps its air and its rays
 *   (grainy without DLSS while moving, clean with it).
 */
public class RaysFilm {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    // a waypoint: eye 0-2, target 3-5, sun (world) 6-8, sun colour 9-11, strength 12, air 13, scattering 14, air colour 15-17
    // and 18: the time to spend arriving there beyond what the changes ask for, as so much way
    // 19: the camera's roll about its view, degrees; from 20 on: the path's own parameter words (scale=3.1, fov=60...), in the order they first appear
    static final int BASE = 20, SUN = 6, SUN_COLOUR = 9, STRENGTH = 12, AIR = 13, SCATTER = 14, AIR_COLOUR = 15, WAIT = 18, ROLL = 19;
    static final List<String> EXTRAS = new ArrayList<>();
    private static final java.util.Set<String> WORDS = java.util.Set.of("atmo", "sun", "sunw", "air", "scatter", "strength", "suncol", "aircol", "wait", "roll");

    static void run(String[] args) throws Exception {
        String spec = args[0];
        File outDir = new File(args[1]);
        String[] res = args[2].split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        int samples = Integer.parseInt(args[3]);
        double seconds = Double.parseDouble(args[4]);
        int fps = Integer.parseInt(args[5]);
        File pathFile = new File(args[6]);
        String name = new File(spec).getName().replaceAll("(?i)\\.frac$", "") + "_RAYS";
        double ease = 1, turn = 0.6, sunPace = 0.8, bloom = 0, vignette = 0;
        int fogSteps = 32;
        List<MorphFilm.Move> moves = new ArrayList<>();
        for (int k = 7; k < args.length; k++) {
            String[] kv = args[k].split("=", 2);
            switch (kv[0]) {
                case "name" -> name = kv[1];
                case "ease" -> ease = Double.parseDouble(kv[1]);
                case "turn" -> turn = Double.parseDouble(kv[1]);
                case "sunpace" -> sunPace = Double.parseDouble(kv[1]);
                case "bloom" -> bloom = Double.parseDouble(kv[1]);
                case "vignette" -> vignette = Double.parseDouble(kv[1]);
                case "fogsteps" -> fogSteps = Integer.parseInt(kv[1]);
                default -> moves.add(MorphFilm.Move.parse(args[k]));
            }
        }
        outDir.mkdirs();

        GLSLFractalizerController controller = PrecisionLab.start(w, h);
        FocusPickProbe.loadScene(controller, spec);
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        List<double[]> way = readPath(pathFile, params.getCamera());
        // the scene opens on the first waypoint's atmosphere; the tracks then move it
        double[] first = way.get(0);
        place(params.getCamera(), first);
        params.setVolumetricFogEnabled(true);
        params.setFogSteps(fogSteps);
        params.setDofEnabled(false);
        params.setPreviewFog(true);             // light in the air: the fast preview keeps it, so the film plays as itself on any card
        atmosphere(params, first);
        org.fractalizer.engine.GLSLEngine.PostProcessParams post = controller.getEngine().getPostProcessParams();
        if (bloom > 0) { post.bloomEnabled = true; post.bloomIntensity = (float) bloom; }
        if (vignette > 0) { post.vignetteEnabled = true; post.vignetteIntensity = (float) vignette; }

        boolean stills = seconds <= 0;      // one still per waypoint: to choose the path and its atmospheres
        if (stills) fps = 1;
        int frames = stills ? way.size() : Math.max(2, (int) Math.round(seconds * fps));
        double[] lengths = arcLengths(way, turn, sunPace);
        boolean[] moving = new boolean[first.length];
        for (double[] p : way) for (int k = 0; k < first.length; k++) if (Math.abs(p[k] - first[k]) > 1e-6) moving[k] = true;
        List<List<String>> extraTracks = new ArrayList<>();     // the timeline tracks each parameter word means
        for (String key : EXTRAS) extraTracks.add(FilmPreset.tracksOf(params, key));
        if (!stills) {      // when the camera is at each waypoint: the film's storyboard in seconds
            StringBuilder when = new StringBuilder("waypoints at (s):");
            for (int i = 0; i < way.size(); i++) {
                double x = lengths[i * FINE] / lengths[lengths.length - 1], lo = 0, hi = 1;
                for (int it = 0; it < 40; it++) {
                    double m = (lo + hi) / 2, sm = m * m * (3 - 2 * m);
                    if (ease * sm + (1 - ease) * m < x) lo = m; else hi = m;
                }
                when.append(String.format(Locale.ROOT, " %d=%.1f", i, lo * seconds));
            }
            System.out.println(when);
        }
        System.out.printf(Locale.ROOT, "=== RaysFilm: %s, %d frames at %d fps, %d waypoints, pace length %.2f ===%n",
                spec, frames, fps, way.size(), lengths[lengths.length - 1]);
        FilmPreset film = new FilmPreset(controller, frames, fps, false);
        for (double t : stills ? film.keysPerFrame() : film.keys()) {
            // rest, an even pace, rest: ease = 1 is a smooth step over the whole film, 0 an even pace throughout
            double smooth = t * t * (3 - 2 * t), x = ease * smooth + (1 - ease) * t;
            double[] p = stills ? way.get((int) Math.round(t * (frames - 1))) : at(way, lengths, x);
            film.camera(t, new double[]{p[0], p[1], p[2]}, look(p));
            film.sun(t, unit(p, SUN));
            if (any(moving, SUN_COLOUR, 3)) film.colour("lightColor", t, positive(p, SUN_COLOUR));
            if (moving[STRENGTH]) film.key("lightIntensity", t, Math.max(0, p[STRENGTH]));
            if (moving[AIR]) film.key("fogDensity", t, Math.max(0.001, p[AIR]));
            if (moving[SCATTER]) film.key("fogScattering", t, Math.max(-0.95, Math.min(0.95, p[SCATTER])));
            if (any(moving, AIR_COLOUR, 3)) film.colour("fogColor", t, positive(p, AIR_COLOUR));
            for (int k = 0; k < EXTRAS.size(); k++) for (String track : extraTracks.get(k)) film.key(track, t, p[BASE + k]);
            film.move(t, moves, 0.5 - 0.5 * Math.cos(2 * Math.PI * t));
        }
        File preset = film.save(outDir, name);
        int code = PresetFilm.render(controller, preset, outDir, w, h, samples, 1, 0);
        controller.close();
        Platform.exit();
        System.exit(code);
    }

    private static boolean any(boolean[] b, int from, int n) {
        for (int k = from; k < from + n; k++) if (b[k]) return true;
        return false;
    }

    private static double[] unit(double[] p, int from) {
        double l = Math.sqrt(p[from] * p[from] + p[from + 1] * p[from + 1] + p[from + 2] * p[from + 2]);
        return l < 1e-9 ? new double[]{0, 1, 0} : new double[]{p[from] / l, p[from + 1] / l, p[from + 2] / l};
    }

    private static double[] positive(double[] p, int from) {
        return new double[]{Math.max(0, p[from]), Math.max(0, p[from + 1]), Math.max(0, p[from + 2])};
    }

    /** Looking from the waypoint's eye to its target, the camera rolled about its view by the waypoint's roll. */
    private static float[] look(double[] p) {
        float[] eye = {(float) p[0], (float) p[1], (float) p[2]}, target = {(float) p[3], (float) p[4], (float) p[5]};
        if (Math.abs(p[ROLL]) < 1e-9) return CameraUtils.lookAt(eye, target);
        double[] f = unit(new double[]{p[3] - p[0], p[4] - p[1], p[5] - p[2]}, 0);
        double[] ref = Math.abs(f[1]) > 0.999 ? new double[]{1, 0, 0} : new double[]{0, 1, 0};
        double[] r = unit(new double[]{ref[1] * f[2] - ref[2] * f[1], ref[2] * f[0] - ref[0] * f[2], ref[0] * f[1] - ref[1] * f[0]}, 0);
        double[] u = {f[1] * r[2] - f[2] * r[1], f[2] * r[0] - f[0] * r[2], f[0] * r[1] - f[1] * r[0]};
        double a = Math.toRadians(p[ROLL]), c = Math.cos(a), s = Math.sin(a);
        return CameraUtils.lookAt(eye, target, new float[]{(float) (c * u[0] + s * r[0]), (float) (c * u[1] + s * r[1]), (float) (c * u[2] + s * r[2])});
    }

    private static void place(Camera camera, double[] p) {
        float[] q = look(p);     // rolled as the film's camera is there: "sun=right,up,forward" is told from the picture
        camera.setPosition(p[0], p[1], p[2]);
        camera.setQuaternion(q[0], q[1], q[2], q[3]);
    }

    /** The scene's sun and air as a waypoint has them. */
    private static void atmosphere(AbstractFractalParams params, double[] p) {
        double[] s = unit(p, SUN);
        params.setLightDirection((float) s[0], (float) s[1], (float) s[2]);
        params.setLightColor((float) p[SUN_COLOUR], (float) p[SUN_COLOUR + 1], (float) p[SUN_COLOUR + 2]);
        params.setLightIntensity((float) p[STRENGTH]);
        params.setFogDensity((float) p[AIR]);
        params.setFogScattering((float) p[SCATTER]);
        params.setFogColor((float) p[AIR_COLOUR], (float) p[AIR_COLOUR + 1], (float) p[AIR_COLOUR + 2]);
    }

    /** The waypoints, each with its atmosphere whole: the words of a line change what the line before left. */
    static List<double[]> readPath(File file, Camera camera) throws Exception {
        List<double[]> way = new ArrayList<>();
        double[] offsets = {Atmosphere.SUN_RAYS.right, Atmosphere.SUN_RAYS.up, Atmosphere.SUN_RAYS.forward};
        double[] world = null;               // the sun as a direction of the world, when a line says so
        List<String> lines = Files.readAllLines(file.toPath());
        EXTRAS.clear();                      // every other word is a parameter of the scene: a number per waypoint
        for (String line : lines) {
            String s = (line.contains("#") ? line.substring(0, line.indexOf('#')) : line).trim();
            String[] t = s.split("\\s+");
            for (int k = 6; k < t.length; k++) {
                String key = t[k].split("=", 2)[0];
                if (!WORDS.contains(key) && !EXTRAS.contains(key)) EXTRAS.add(key);
            }
        }
        double[] now = new double[BASE + EXTRAS.size()];
        java.util.Arrays.fill(now, BASE, now.length, Double.NaN);
        set(now, Atmosphere.SUN_RAYS);
        for (String line : lines) {
            String s = line.contains("#") ? line.substring(0, line.indexOf('#')) : line;
            s = s.trim();
            if (s.isEmpty()) continue;
            String[] t = s.split("\\s+");
            double[] p = now.clone();
            p[WAIT] = 0;                    // a wait is its own waypoint's
            for (int i = 0; i < 6; i++) p[i] = Double.parseDouble(t[i]);
            boolean keep = false;
            for (int k = 6; k < t.length; k++) {
                String[] kv = t[k].split("=", 2);
                if (kv.length < 2) throw new IllegalArgumentException("word=value expected, not " + t[k] + " in: " + line);
                switch (kv[0]) {
                    case "atmo" -> {
                        Atmosphere a = Atmosphere.valueOf(kv[1]);
                        set(p, a);
                        offsets = new double[]{a.right, a.up, a.forward};
                        world = null;
                    }
                    case "sun" -> {
                        if (kv[1].equals("keep")) keep = true;
                        else { offsets = numbers(kv[1], 3); world = null; }
                    }
                    case "sunw" -> world = numbers(kv[1], 3);
                    case "air" -> p[AIR] = Double.parseDouble(kv[1]);
                    case "scatter" -> p[SCATTER] = Double.parseDouble(kv[1]);
                    case "strength" -> p[STRENGTH] = Double.parseDouble(kv[1]);
                    case "suncol" -> System.arraycopy(numbers(kv[1], 3), 0, p, SUN_COLOUR, 3);
                    case "aircol" -> System.arraycopy(numbers(kv[1], 3), 0, p, AIR_COLOUR, 3);
                    case "wait" -> p[WAIT] = Double.parseDouble(kv[1]);
                    case "roll" -> p[ROLL] = Double.parseDouble(kv[1]);
                    default -> p[BASE + EXTRAS.indexOf(kv[0])] = Double.parseDouble(kv[1]);
                }
            }
            double[] sun;
            if (keep) {
                if (way.isEmpty()) throw new IllegalArgumentException("sun=keep on the first waypoint: no sun before it");
                sun = unit(way.get(way.size() - 1), SUN);
            } else if (world != null) {
                sun = world;
            } else {
                place(camera, p);
                float[] r = camera.getRightVector(), u = camera.getUpVector(), f = camera.getForwardVector();
                sun = new double[3];
                for (int i = 0; i < 3; i++) sun[i] = r[i] * offsets[0] + u[i] * offsets[1] + f[i] * offsets[2];
            }
            System.arraycopy(sun, 0, p, SUN, 3);
            System.arraycopy(unit(p, SUN), 0, p, SUN, 3);
            way.add(p);
            now = p;
        }
        if (way.size() < 2) throw new IllegalArgumentException("a path needs two waypoints, " + file + " has " + way.size());
        for (int k = BASE; k < now.length; k++) {      // before a parameter's first word, the value of that word
            double firstValue = Double.NaN;
            for (double[] p : way) if (!Double.isNaN(p[k])) { firstValue = p[k]; break; }
            for (double[] p : way) { if (Double.isNaN(p[k])) p[k] = firstValue; else break; }
        }
        return way;
    }

    private static void set(double[] p, Atmosphere a) {
        float[] sc = a.sunColor(), ac = a.airColor();
        for (int i = 0; i < 3; i++) { p[SUN_COLOUR + i] = sc[i]; p[AIR_COLOUR + i] = ac[i]; }
        p[STRENGTH] = a.strength;
        p[AIR] = a.air;
        p[SCATTER] = a.scattering;
    }

    private static double[] numbers(String list, int n) {
        String[] v = list.split(",");
        if (v.length != n) throw new IllegalArgumentException(n + " numbers expected, not " + list);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = Double.parseDouble(v[i]);
        return out;
    }

    private static final int FINE = 64;   // samples per span of the curve, for its length

    /** Catmull-Rom through the waypoints, t in [0, n-1]; every number together. */
    static double[] spline(List<double[]> way, double t) {
        int n = way.size();
        int i = Math.max(0, Math.min((int) Math.floor(t), n - 2));
        double f = t - i;
        double[] a = way.get(Math.max(i - 1, 0)), b = way.get(i), c = way.get(i + 1), d = way.get(Math.min(i + 2, n - 1));
        double[] out = new double[b.length];
        for (int k = 0; k < b.length; k++) {
            out[k] = 0.5 * (2 * b[k] + (c[k] - a[k]) * f + (2 * a[k] - 5 * b[k] + 4 * c[k] - d[k]) * f * f
                    + (3 * b[k] - a[k] - 3 * c[k] + d[k]) * f * f * f);
        }
        return out;
    }

    /** How much has changed up to each fine sample of the curve: the way travelled, plus the turn of the view and
     *  the turn of the sun, each radian counted as so much way. */
    static double[] arcLengths(List<double[]> way, double turn, double sunPace) {
        int m = (way.size() - 1) * FINE;
        double[] len = new double[m + 1];
        double[] prev = spline(way, 0);
        for (int j = 1; j <= m; j++) {
            double[] p = spline(way, (double) j / FINE);
            double moved = Math.sqrt(sq(p[0] - prev[0]) + sq(p[1] - prev[1]) + sq(p[2] - prev[2]));
            double[] la = {prev[3] - prev[0], prev[4] - prev[1], prev[5] - prev[2]}, lb = {p[3] - p[0], p[4] - p[1], p[5] - p[2]};
            double wait = way.get(Math.min((j - 1) / FINE + 1, way.size() - 1))[WAIT] / FINE;
            len[j] = len[j - 1] + moved + turn * (angle(unit(la, 0), unit(lb, 0)) + Math.toRadians(Math.abs(p[ROLL] - prev[ROLL])))
                    + sunPace * angle(unit(prev, SUN), unit(p, SUN)) + wait;
            prev = p;
        }
        return len;
    }

    private static double angle(double[] a, double[] b) {
        double d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        return Math.acos(Math.max(-1, Math.min(1, d)));
    }

    /** The pose at a fraction of the curve's length. */
    static double[] at(List<double[]> way, double[] len, double fraction) {
        double want = fraction * len[len.length - 1];
        int j = 1;
        while (j < len.length - 1 && len[j] < want) j++;
        double span = len[j] - len[j - 1];
        double f = span > 0 ? (want - len[j - 1]) / span : 0;
        return spline(way, (j - 1 + f) / FINE);
    }

    private static double sq(double v) { return v * v; }
}
