package org.fractalizer.test;

import javafx.application.Platform;
import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.ui.GLSLFractalizerController;

import javax.imageio.ImageIO;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Colour through a zoom: what each colouring mode shows of the palette as the camera goes
 * from the whole object down to a detail.
 *
 * <p>A ladder of cameras toward one surface point (the centre ray's hit, placed by the probe as
 * PrecisionLab does), all thirteen colouring modes at each rung. Nothing is changed in the
 * renderer; the measures are:
 * <ul>
 *   <li>the raw colouring factors over the surface in view (render mode ORBIT_TRAP, read in
 *       float): how much of the palette mode 0's lookup spans in this view (5th to 95th
 *       percentile), and how far it jumps from one pixel to its neighbour. A span near zero is a
 *       flat colour; a jump as large as the span is noise the pixel averages to mud;</li>
 *   <li>per mode, the hue buckets of the palette colour itself (render mode DIFFUSE, no light
 *       added) and of the final image, as ColorDemo counts them.</li>
 * </ul>
 * A last row renders mode 0 with Color Strength and Palette Shift fitted to the view's span
 * (existing parameters, the scene's own shading): what "the same palette range at every zoom"
 * would look like, before anything is built.
 *
 * Usage:
 *   ColorZoomLab scene outDir WxH samples ladder [eyeX,eyeY,eyeZ,targetX,targetY,targetZ] [key=value ...]
 * Rungs farther than the first camera's distance to the surface are skipped (nothing says the
 * way back is free). Writes sheet.png, a strip of mode 0, and metrics.csv.
 */
public class ColorZoomLab {

    record Span(double lo, double hi, double mean, double jump) {
        double width() { return hi - lo; }
    }
    record Hue(int buckets, double sat, double coloured) {}

    static final int LABEL = 18, MARGIN = 124;

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.flush();
            System.exit(1);
        }
    }

    static int run(String[] args) throws Exception {
        String spec = args.length > 0 ? args[0] : "MANDELBULB";
        String outDir = args.length > 1 ? args[1] : "out/colorzoom";
        String[] res = (args.length > 2 ? args[2] : "256x144").split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        int samples = args.length > 3 ? Integer.parseInt(args[3]) : 16;
        String ladderSpec = args.length > 4 ? args[4] : "3,1,0.3,0.1,0.03,0.01,1e-3,1e-4";
        new File(outDir).mkdirs();

        GLSLFractalizerController controller = PrecisionLab.start(w, h);
        FocusPickProbe.loadScene(controller, spec);
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        params.setPathTracingEnabled(false);
        params.setDofEnabled(false);
        DeepZoomLab.params = params;
        for (int k = 5; k < args.length; k++) {
            if (!args[k].contains("=") || args[k].startsWith("modes=")) continue;
            if (args[k].contains(",")) continue;
            String[] kv = args[k].split("=", 2);
            DeepZoomLab.applyVariant(kv[0], kv[1]);
            System.out.println("set " + kv[0] + " = " + kv[1]);
        }
        Camera camera = params.getCamera();
        if (args.length > 5 && args[5].contains(",")) {
            String[] v = args[5].split(",");
            float[] eye = {Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])};
            float[] q = CameraUtils.lookAt(eye, new float[]{Float.parseFloat(v[3]), Float.parseFloat(v[4]), Float.parseFloat(v[5])});
            camera.setPosition(eye[0], eye[1], eye[2]);
            camera.setQuaternion(q[0], q[1], q[2], q[3]);
        }

        // The surface point, by the probe in double, as PrecisionLab places it.
        params.setDeepPrecision(true);
        controller.renderStill(32, 18, 1, () -> false);
        float[] f = camera.getForwardVector();
        double fl = Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]);
        double[] fwd = {f[0] / fl, f[1] / fl, f[2] / fl};
        double[] eye0 = camera.getPositionD();
        double t0 = PrecisionLab.centreDistance(controller);
        if (!(t0 > 0)) {
            System.out.println("The centre ray misses: nothing to zoom into.");
            return 1;
        }
        double[] S = PrecisionLab.along(eye0, fwd, t0);

        float strength0 = params.getColorStrength(), offset0 = params.getPaletteOffset();
        int mode0 = params.getColoringMode();
        String[] modes = ColorDemo.MODE_NAMES;
        int rows = modes.length + 1;
        // "modes=0,9": only those rows are rendered (the fitted row counts as 13). A sheet of
        // large images is drawn with each tile reduced; the images themselves are kept beside it.
        java.util.Set<Integer> only = new java.util.TreeSet<>();
        for (String a : args) if (a.startsWith("modes=")) for (String v : a.substring(6).split(",")) only.add(Integer.parseInt(v.trim()));
        int tw = Math.min(w, 480), th = h * tw / w;

        List<Double> rungs = new ArrayList<>();
        for (String s : ladderSpec.split(",")) {
            double c = Double.parseDouble(s.trim());
            if (c > t0 * 1.0001) {
                System.out.printf(Locale.ROOT, "rung %s skipped: the camera starts %.4g from the surface%n", PrecisionLab.sci(c), t0);
                continue;
            }
            rungs.add(c);
        }
        if (rungs.isEmpty()) return 1;

        System.out.printf(Locale.ROOT, "=== ColorZoomLab: %s (%dx%d, %d spp), scene mode %d, colorStrength %.2f ===%n",
                spec, w, h, samples, mode0, strength0);
        System.out.printf(Locale.ROOT, "surface point (%.9f, %.9f, %.9f), first seen at %.5g%n", S[0], S[1], S[2], t0);

        BufferedImage sheet = new BufferedImage(MARGIN + tw * rungs.size(), (th + LABEL) * rows + LABEL, BufferedImage.TYPE_INT_RGB);
        BufferedImage strip = new BufferedImage(MARGIN + tw * rungs.size(), (th + LABEL) * 2 + LABEL, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics(), gs = strip.createGraphics();
        for (Graphics2D x : new Graphics2D[]{g, gs}) {
            x.setColor(new java.awt.Color(18, 18, 18));
            x.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            x.setFont(new Font("SansSerif", Font.BOLD, 12));
            x.setColor(java.awt.Color.WHITE);
        }
        for (int m = 0; m < rows; m++) {
            String name = m < modes.length ? modes[m] : "0 fitted to view";
            g.drawString(name, 6, LABEL + m * (th + LABEL) + LABEL + th / 2);
        }
        gs.drawString("0 Standard", 6, LABEL + LABEL + th / 2);
        gs.drawString("0 fitted to view", 6, LABEL + (th + LABEL) + LABEL + th / 2);

        try (PrintWriter csv = new PrintWriter(new File(outDir, "metrics.csv"), StandardCharsets.UTF_8)) {
            csv.println("distance,row,mode,cover,span_t,jump_t,span_structural,span_flow,span_depth,mean_structural,mean_depth,"
                    + "hues_albedo_pixel,hues_albedo,sat_albedo,hues_final,sat_final,coloured_final,fit_strength");
            for (int r = 0; r < rungs.size(); r++) {
                double c = rungs.get(r);
                // The camera c before the point, the point refined from there (PrecisionLab).
                params.setDeepPrecision(true);
                double[] eye = PrecisionLab.along(S, fwd, -c);
                camera.setPosition(eye[0], eye[1], eye[2]);
                double t = PrecisionLab.centreDistance(controller);
                if (t > 0) S = PrecisionLab.along(eye, fwd, t);
                eye = PrecisionLab.along(S, fwd, -c);
                camera.setPosition(eye[0], eye[1], eye[2]);

                params.setColoringMode(0);
                params.setColorStrength(strength0);
                params.setPaletteOffset(offset0);
                float[] depth = controller.renderDepthAOV(w, h);
                boolean[] surf = new boolean[w * h];
                int n = 0;
                for (int i = 0; i < surf.length; i++) { surf[i] = depth[i] > 0.02f; if (surf[i]) n++; }
                double cover = (double) n / surf.length;

                // The raw factors: structural, flow, depth. Mode 0 looks the palette up at
                // flow * colorStrength + paletteOffset + depth * 0.1.
                float[] fac = raw(controller, params, AbstractFractalParams.RENDER_ORBIT_TRAP, w, h);
                double[] tt = new double[w * h], st = new double[w * h], fw = new double[w * h], dp = new double[w * h];
                for (int i = 0; i < tt.length; i++) {
                    st[i] = fac[i * 4]; fw[i] = fac[i * 4 + 1]; dp[i] = fac[i * 4 + 2];
                    tt[i] = fw[i] * strength0 + dp[i] * 0.1;
                }
                Span sT = span(tt, surf, w, h), sS = span(st, surf, w, h), sF = span(fw, surf, w, h), sD = span(dp, surf, w, h);

                String head = String.format(Locale.ROOT, "%s  x%s", PrecisionLab.sci(c), PrecisionLab.sci(rungs.get(0) / c));
                g.drawString(head, MARGIN + r * tw + 6, 13);
                gs.drawString(head, MARGIN + r * tw + 6, 13);
                System.out.printf(Locale.ROOT, "%n--- distance %s (surface %.0f%% of the frame) ---%n", PrecisionLab.sci(c), 100 * cover);
                System.out.printf(Locale.ROOT, "palette span of mode 0: %.5f (jump to the next pixel %.5f)   structural %.4f  flow %.5f  depth %.4f   mean structural %.3f, depth %.3f%n",
                        sT.width(), sT.jump(), sS.width(), sF.width(), sD.width(), sS.mean(), sD.mean());
                System.out.printf("%-18s %6s %6s %6s | %6s %6s %9s%n", "mode", "px", "hues", "sat", "hues", "sat", "coloured%");

                for (int m = 0; m < rows; m++) {
                    if (!only.isEmpty() && !only.contains(m)) continue;
                    boolean fitted = m == modes.length;
                    double fit = 0;
                    params.setColoringMode(fitted ? 0 : m);
                    params.setColorStrength(strength0);
                    params.setPaletteOffset(offset0);
                    if (fitted) {
                        // The view's span of flow laid over the middle 80% of the palette.
                        double sw = Math.max(sF.width(), 1e-6);
                        fit = 0.8 / sw;
                        double off = 0.1 - sF.lo() * fit - 0.1 * sD.mean();
                        params.setColorStrength((float) fit);
                        params.setPaletteOffset((float) (off - Math.floor(off)));
                    }
                    float[] dif = raw(controller, params, AbstractFractalParams.RENDER_DIFFUSE, w, h);
                    Hue pixel = hues(dif, surf, 0.02);
                    Hue albedo = blockHues(dif, surf, w, h, 0.02);
                    BufferedImage img = controller.renderStill(w, h, samples, () -> false);
                    float[] fin = new float[w * h * 4];
                    for (int i = 0; i < w * h; i++) {
                        int p = img.getRGB(i % w, i / w);
                        fin[i * 4] = ((p >> 16) & 0xFF) / 255f; fin[i * 4 + 1] = ((p >> 8) & 0xFF) / 255f; fin[i * 4 + 2] = (p & 0xFF) / 255f;
                    }
                    Hue last = blockHues(fin, surf, w, h, 0.0);
                    String name = fitted ? "0 fitted to view" : modes[m];
                    System.out.printf(Locale.ROOT, "%-18s %6d %6d %6.3f | %6d %6.3f %9.0f%s%n", name, pixel.buckets(), albedo.buckets(), albedo.sat(),
                            last.buckets(), last.sat(), 100 * last.coloured(),
                            fitted ? String.format(Locale.ROOT, "   (colorStrength %.3g)", fit) : "");
                    System.out.flush();
                    csv.printf(Locale.ROOT, "%s,%d,%s,%.4f,%.6f,%.6f,%.6f,%.6f,%.6f,%.4f,%.4f,%d,%d,%.4f,%d,%.4f,%.4f,%.5g%n",
                            PrecisionLab.sci(c), m, name, cover, sT.width(), sT.jump(), sS.width(), sF.width(), sD.width(),
                            sS.mean(), sD.mean(), pixel.buckets(), albedo.buckets(), albedo.sat(), last.buckets(), last.sat(), last.coloured(), fit);
                    String tag = String.format(Locale.ROOT, "%d hues, sat %.2f", last.buckets(), last.sat());
                    ImageIO.write(img, "png", new File(outDir, String.format(Locale.ROOT, "d%s_m%02d.png", PrecisionLab.sci(c), m)));
                    java.awt.Image tile = tw == w ? img : img.getScaledInstance(tw, th, java.awt.Image.SCALE_AREA_AVERAGING);
                    int x = MARGIN + r * tw, y = LABEL + m * (th + LABEL);
                    g.drawImage(tile, x, y + LABEL, null);
                    g.drawString(tag, x + 6, y + 14);
                    if (m == 0 || fitted) {
                        int ys = LABEL + (fitted ? 1 : 0) * (th + LABEL);
                        gs.drawImage(tile, x, ys + LABEL, null);
                        gs.drawString(tag, x + 6, ys + 14);
                    }
                }
            }
        }
        g.dispose();
        gs.dispose();
        ImageIO.write(sheet, "png", new File(outDir, "sheet.png"));
        ImageIO.write(strip, "png", new File(outDir, "strip.png"));
        System.out.println();
        System.out.println("sheet -> " + new File(outDir, "sheet.png").getAbsolutePath());
        controller.close();
        Platform.exit();
        return 0;
    }

    /** One sample of a debug render mode, as the floats the shader wrote (the post-process
     *  passes those through untouched). */
    static float[] raw(GLSLFractalizerController controller, AbstractFractalParams params, int renderMode, int w, int h) {
        params.setRenderMode(renderMode);
        try {
            controller.renderStill(w, h, 1, () -> false);
            return controller.getEngine().readImage();
        } finally {
            params.setRenderMode(AbstractFractalParams.RENDER_FINAL);
        }
    }

    /** 5th and 95th percentile and mean of a value over the surface, and the mean step from a
     *  surface pixel to its right-hand neighbour. */
    static Span span(double[] v, boolean[] surf, int w, int h) {
        int n = 0;
        for (boolean b : surf) if (b) n++;
        if (n < 20) return new Span(0, 0, 0, 0);
        double[] s = new double[n];
        double sum = 0, jump = 0;
        long pairs = 0;
        int k = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!surf[i]) continue;
                s[k++] = v[i];
                sum += v[i];
                if (x + 1 < w && surf[i + 1]) { jump += Math.abs(v[i + 1] - v[i]); pairs++; }
            }
        }
        Arrays.sort(s);
        return new Span(s[(int) (0.05 * (n - 1))], s[(int) (0.95 * (n - 1))], sum / n, pairs == 0 ? 0 : jump / pairs);
    }

    /** ColorDemo's count: 10-degree hue buckets holding at least 2% of the coloured surface
     *  pixels; mean saturation of those; the share of the surface that is coloured at all.
     *  Pixels darker than {@code floor} carry no colour to judge (unlit, in the DIFFUSE pass). */
    static Hue hues(float[] rgba, boolean[] surf, double floor) {
        int[] hist = new int[36];
        double sat = 0;
        long n = 0, lit = 0;
        for (int i = 0; i < surf.length; i++) {
            if (!surf[i]) continue;
            float r = rgba[i * 4], gr = rgba[i * 4 + 1], b = rgba[i * 4 + 2];
            float mx = Math.max(r, Math.max(gr, b));
            if (mx <= floor) continue;
            lit++;
            float k = 255f / Math.max(mx, 1f / 255f);
            float[] hsb = java.awt.Color.RGBtoHSB(Math.min(255, Math.round(r * k)), Math.min(255, Math.round(gr * k)),
                    Math.min(255, Math.round(b * k)), null);
            if (hsb[1] < 0.15f) continue;
            hist[Math.min(35, (int) (hsb[0] * 36))]++;
            sat += hsb[1];
            n++;
        }
        if (n == 0) return new Hue(0, 0, 0);
        int spread = 0;
        for (int c : hist) if (c > n * 0.02) spread++;
        return new Hue(spread, sat / n, (double) n / Math.max(lit, 1));
    }

    /** The same count on the image averaged over 8x8 blocks, which is nearer what the eye
     *  reads: hues that alternate from pixel to pixel average to one dull colour there. The
     *  saturation is the mean over every block, the dull ones included. */
    static Hue blockHues(float[] rgba, boolean[] surf, int w, int h, double floor) {
        final int B = 8;
        int[] hist = new int[36];
        double sat = 0;
        long blocks = 0, coloured = 0;
        for (int by = 0; by + B <= h; by += B) {
            for (int bx = 0; bx + B <= w; bx += B) {
                double r = 0, gr = 0, b = 0;
                int n = 0;
                for (int y = by; y < by + B; y++) {
                    for (int x = bx; x < bx + B; x++) {
                        int i = y * w + x;
                        if (!surf[i]) continue;
                        float mx = Math.max(rgba[i * 4], Math.max(rgba[i * 4 + 1], rgba[i * 4 + 2]));
                        if (mx <= floor) continue;
                        r += rgba[i * 4]; gr += rgba[i * 4 + 1]; b += rgba[i * 4 + 2];
                        n++;
                    }
                }
                if (n < B * B / 2) continue;
                double mx = Math.max(r, Math.max(gr, b));
                if (mx <= 0) continue;
                float[] hsb = java.awt.Color.RGBtoHSB((int) Math.round(255 * r / mx), (int) Math.round(255 * gr / mx),
                        (int) Math.round(255 * b / mx), null);
                blocks++;
                sat += hsb[1];
                if (hsb[1] < 0.15f) continue;
                hist[Math.min(35, (int) (hsb[0] * 36))]++;
                coloured++;
            }
        }
        if (blocks == 0) return new Hue(0, 0, 0);
        int spread = 0;
        for (int c : hist) if (coloured > 0 && c > coloured * 0.02) spread++;
        return new Hue(spread, sat / blocks, (double) coloured / blocks);
    }
}
