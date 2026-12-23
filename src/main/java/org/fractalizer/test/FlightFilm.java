package org.fractalizer.test;

import org.fractalizer.ui.GLSLFractalizerController;

import javafx.application.Platform;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A flight through a scene as a film: the camera follows a smooth curve through waypoints
 * (eye and what it looks at, one per line of a text file) at an even, eased pace, while
 * parameters of the fractal leaves may go from one value to another and back (uniforms, so
 * nothing recompiles); every frame a still export, FFmpeg makes the MP4.
 *
 * Usage: scene outDir WxH samples seconds fps path.txt [key=from..to ...]
 *   path.txt: "ex ey ez tx ty tz" per line, '#' starts a comment.
 *   seconds = 0 renders one still per waypoint instead (to choose the path), the parameters
 *   going from their first value at the first waypoint to their second at the last (a sweep).
 */
public class FlightFilm {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        String spec = args[0];
        File outDir = new File(args[1]);
        String[] res = args[2].split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        int samples = Integer.parseInt(args[3]);
        double seconds = Double.parseDouble(args[4]);
        int fps = Integer.parseInt(args[5]);
        List<double[]> way = new ArrayList<>();
        for (String line : Files.readAllLines(new File(args[6]).toPath())) {
            String s = line.contains("#") ? line.substring(0, line.indexOf('#')) : line;
            s = s.trim();
            if (s.isEmpty()) continue;
            String[] t = s.split("[\\s,]+");
            double[] p = new double[6];
            for (int i = 0; i < 6; i++) p[i] = Double.parseDouble(t[i]);
            way.add(p);
        }
        List<MorphFilm.Move> moves = new ArrayList<>();
        double hold = 0;
        for (int k = 7; k < args.length; k++) {
            String[] kv = args[k].split("=", 2);
            if (kv[0].equals("hold")) { hold = Double.parseDouble(kv[1]); continue; }
            moves.add(MorphFilm.Move.parse(args[k]));
        }
        outDir.mkdirs();

        GLSLFractalizerController controller = PrecisionLab.start(w, h);
        FocusPickProbe.loadScene(controller, spec);
        boolean stills = seconds <= 0;
        if (stills) fps = 1;                       // one waypoint a second, one frame each
        int flown = stills ? way.size() : Math.max(2, (int) Math.round(seconds * fps));
        int frames = flown + (int) Math.round(hold * fps);
        double[] lengths = stills ? null : arcLengths(way);
        System.out.printf(Locale.ROOT, "=== FlightFilm: %s, %d %s, %d waypoints, %s ===%n",
                spec, frames, stills ? "stills" : "frames at " + fps + " fps", way.size(), moves);
        FilmPreset film = new FilmPreset(controller, frames, fps, false);
        double share = (flown - 1.0) / (frames - 1.0);   // of the film, until the camera arrives
        for (double t : stills ? film.keysPerFrame() : film.keys()) {
            double x = Math.min(1, t / share);
            double[] p = stills ? way.get((int) Math.round(t * (frames - 1))) : at(way, lengths, x * x * (3 - 2 * x));
            float[] eye = {(float) p[0], (float) p[1], (float) p[2]};
            film.camera(t, new double[]{eye[0], eye[1], eye[2]},
                    CameraUtils.lookAt(eye, new float[]{(float) p[3], (float) p[4], (float) p[5]}));
            // a film: 0 -> 1 -> 0, along the flight or, with hold, once the camera has arrived; stills: a sweep
            double m = hold > 0 ? Math.max(0, (t - share) / (1 - share)) : t;
            film.move(t, moves, stills ? t : 0.5 - 0.5 * Math.cos(2 * Math.PI * m));
        }
        int code = PresetFilm.render(controller, film.save(outDir, spec), outDir, w, h, samples, 1, 0);
        controller.close();
        Platform.exit();
        System.exit(code);
    }

    private static final int FINE = 64;   // samples per span of the curve, for its length

    /** Catmull-Rom through the waypoints, t in [0, n-1]; all six numbers together. */
    static double[] spline(List<double[]> way, double t) {
        int n = way.size();
        int i = Math.min((int) Math.floor(t), n - 2);
        double f = t - i;
        double[] a = way.get(Math.max(i - 1, 0)), b = way.get(i), c = way.get(i + 1), d = way.get(Math.min(i + 2, n - 1));
        double[] out = new double[6];
        for (int k = 0; k < 6; k++) {
            out[k] = 0.5 * (2 * b[k] + (c[k] - a[k]) * f + (2 * a[k] - 5 * b[k] + 4 * c[k] - d[k]) * f * f
                    + (3 * b[k] - a[k] - 3 * c[k] + d[k]) * f * f * f);
        }
        return out;
    }

    /** Length of the eye's curve up to each fine sample. */
    static double[] arcLengths(List<double[]> way) {
        int m = (way.size() - 1) * FINE;
        double[] len = new double[m + 1];
        double[] prev = spline(way, 0);
        for (int j = 1; j <= m; j++) {
            double[] p = spline(way, (double) j / FINE);
            len[j] = len[j - 1] + Math.sqrt(sq(p[0] - prev[0]) + sq(p[1] - prev[1]) + sq(p[2] - prev[2]));
            prev = p;
        }
        return len;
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
