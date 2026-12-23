package org.fractalizer.test;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.render.ViewportEvent;
import org.fractalizer.ui.GLSLFractalizerController;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * DLSS in the viewport, driven as the app drives it: one request per JavaFX frame while the
 * camera swings around the scene, then a rest, then a slider (roughness and light) dragged.
 * Counts the images shown, writes what was on screen at each point, and compares it with a
 * still of the same camera, which is the truth.
 *
 * <pre>mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.ReconstructionProbe" \
 *     -Dexec.args="presets/HYBRID_BOXBULB.frac out/dlss 1920x1080 3 128"</pre>
 * (scene outDir WxH seconds samplesOfTheTruth ["off": the ordinary preview, to compare]
 * [at=1e-6: the camera that far before the surface under the centre, deep precision on;
 * at=1e-2..1e-8: a dive from one to the other instead of a swing]
 * ["brief": neither the refinement nor the slider] ["jump": from one distance to
 * the other at once: no step may then come near the driver's 2 s]). Needs
 * NVIDIA's library (native/dlss/fetch.ps1) and an RTX GPU. FAIL when DLSS stopped or never showed.
 */
public class ReconstructionProbe {

    private static final AtomicReference<ViewportEvent.ViewportImage> last = new AtomicReference<>();
    private static final List<Long> shownAt = Collections.synchronizedList(new ArrayList<>());
    private static final List<Double> latency = Collections.synchronizedList(new ArrayList<>());
    private static final AtomicLong asked = new AtomicLong();
    private static volatile String error;
    private static volatile ViewportEvent.Phase phase;
    private static GLSLFractalizerController controller;
    private static AbstractFractalParams params;

    public static void main(String[] args) throws Exception {
        String[] res = args[2].split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        double seconds = Double.parseDouble(args[3]);
        int truthSamples = Integer.parseInt(args[4]);
        boolean off = false, brief = false, jump = false;
        double[] at = null;
        for (int i = 5; i < args.length; i++) {
            if (args[i].equals("off")) off = true;
            else if (args[i].equals("brief")) brief = true;
            else if (args[i].equals("jump")) jump = true;
            else if (args[i].startsWith("at=")) {
                String[] v = args[i].substring(3).split("\\.\\.");
                at = new double[]{Double.parseDouble(v[0]), Double.parseDouble(v[v.length - 1])};
            }
        }
        boolean dlss = !off;
        File out = new File(args[1]);
        out.mkdirs();
        String name = new File(args[0]).getName().replace(".frac", "") + (at == null ? "" : "_" + at[0] + (at[0] == at[1] ? "" : "_to_" + at[1])) + (dlss ? "" : "_preview");

        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        started.await();
        controller = new GLSLFractalizerController();
        controller.setViewportSize(w, h);
        FractalConfig cfg = FractalConfigManager.load(new File(args[0]));
        controller.setFractalType(cfg.getFractalTypeEnum());
        params = (AbstractFractalParams) controller.getParams();
        cfg.applyTo(params);
        controller.updatePaletteTexture(params.getCustomGradient());
        if (cfg.postProcess != null) controller.getEngine().getPostProcessParams().copyFrom(cfg.postProcess);
        controller.applyEnvironmentMap(cfg.effects.envMap);
        controller.setFullSamples(64);
        controller.setViewportListener(new ViewportEvent.Listener() {
            @Override public void onImage(ViewportEvent.ViewportImage img) {
                last.set(img); shownAt.add(System.nanoTime());
                if (asked.get() > 0) latency.add((System.nanoTime() - asked.get()) / 1e6);
            }
            @Override public void onStatus(ViewportEvent.Status st) {
                phase = st.phase();
                if (st.phase() == ViewportEvent.Phase.ERROR) error = st.message();
            }
        });
        CountDownLatch answered = new CountDownLatch(1);
        long t0 = System.nanoTime();
        if (dlss) controller.getViewport().setReconstruction(true, e -> { error = e; answered.countDown(); });
        else answered.countDown();
        answered.await();
        System.out.printf(Locale.ROOT, "=== %s %dx%d, DLSS %s (%.0f ms to start)%n", name, w, h,
                !dlss ? "off" : error == null ? "on" : "NOT AVAILABLE: " + error, (System.nanoTime() - t0) / 1e6);
        if (error != null) finish(false);

        double[] eye = params.getCamera().getPositionD();
        float[] f = params.getCamera().getForwardVector();
        double r = Math.sqrt(eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2]);
        double[] target = {eye[0] + f[0] * r, eye[1] + f[1] * r, eye[2] + f[2] * r};
        double[] deepAt = at;
        boolean leap = jump;
        double[] surface = at == null ? null : descend(at[0]);
        // the programs, built as they are in the app: behind the first views of the scene
        Platform.runLater(controller::requestRender);
        long built = System.nanoTime();
        while (dlss && (last.get() == null || last.get().width() != w || phase == ViewportEvent.Phase.COMPILING) && System.nanoTime() - built < 8e9) Thread.sleep(50);
        for (int i = 0; i < 3; i++) { Platform.runLater(controller::requestRender); Thread.sleep(700); }

        // ---- the camera swings
        shownAt.clear(); latency.clear();
        ViewportEvent.ViewportImage moving = drive(seconds, t -> {
            if (deepAt == null) orbit(eye, target, 12 * seconds / 3 * t);
            else if (leap) before(surface, t < 0.5 ? deepAt[0] : deepAt[1], 4 * t);
            else before(surface, deepAt[0] * Math.pow(deepAt[1] / deepAt[0], t), deepAt[0] == deepAt[1] ? 8 * t : 0);
        });
        report("moving", seconds);
        write(moving, new File(out, name + "_moving.png"));
        boolean fullSize = moving != null && moving.width() == w;
        if (dlss && !fullSize) System.out.println("  shown by the ordinary preview (too heavy)");
        // ---- at rest: DLSS settles, and holds the screen until the refinement is cleaner
        Thread.sleep(350);
        ViewportEvent.ViewportImage settled = last.get();
        write(settled, new File(out, name + "_settled.png"));
        long wait = System.nanoTime();
        while (!brief && phase != ViewportEvent.Phase.DONE && System.nanoTime() - wait < 40e9) Thread.sleep(50);
        ViewportEvent.ViewportImage refined = last.get();        // before the still, after which the viewport starts again
        write(refined, new File(out, name + "_refined.png"));
        BufferedImage truth = controller.renderStill(w, h, truthSamples, () -> false);
        ImageIO.write(truth, "png", new File(out, name + "_truth.png"));
        System.out.printf(Locale.ROOT, "  against %d samples: moving %.1f dB, settled %.1f dB, refined (%d samples) %.1f dB%n", truthSamples,
                psnr(moving, truth), psnr(settled, truth), refined.samples(), psnr(refined, truth));

        if (brief) finish(error == null && (!dlss || controller.getViewport().isReconstructionOn() && fullSize));

        // ---- a slider is dragged: the scene changes at every frame
        float light = params.getLightIntensity();
        shownAt.clear(); latency.clear();
        ViewportEvent.ViewportImage slid = drive(Math.min(2, seconds), t -> params.setLightIntensity(light * (float) (1 - 0.5 * t)));
        report("slider", Math.min(2, seconds));
        write(slid, new File(out, name + "_slider.png"));
        BufferedImage truth2 = controller.renderStill(w, h, Math.max(32, truthSamples / 4), () -> false);
        System.out.printf(Locale.ROOT, "  slider image against its own truth: %.1f dB%n", psnr(slid, truth2));
        finish(error == null && (!dlss || controller.getViewport().isReconstructionOn() && fullSize));
    }

    private interface Move { void at(double t); }

    /** One change and one request per JavaFX frame; the image on screen at the end. */
    private static ViewportEvent.ViewportImage drive(double seconds, Move move) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        long start = System.nanoTime();
        AtomicReference<ViewportEvent.ViewportImage> end = new AtomicReference<>();
        Platform.runLater(() -> new AnimationTimer() {
            @Override public void handle(long now) {
                double t = (System.nanoTime() - start) / 1e9 / seconds;
                if (t >= 1) { end.set(last.get()); asked.set(0); stop(); done.countDown(); return; }
                move.at(t);
                asked.set(System.nanoTime());
                controller.requestRender();
            }
        }.start());
        done.await();
        return end.get();
    }

    private static void orbit(double[] eye, double[] c, double degrees) {
        double a = Math.toRadians(degrees), x = eye[0] - c[0], z = eye[2] - c[2];
        double[] e = {c[0] + x * Math.cos(a) + z * Math.sin(a), eye[1], c[2] + z * Math.cos(a) - x * Math.sin(a)};
        float[] q = CameraUtils.lookAt(new float[]{(float) e[0], (float) e[1], (float) e[2]}, new float[]{(float) c[0], (float) c[1], (float) c[2]});
        params.getCamera().setPosition(e[0], e[1], e[2]);
        params.getCamera().setQuaternion(q[0], q[1], q[2], q[3]);
    }

    private static float[] forward;

    /** Deep precision on, the camera {@code c} before the surface under the centre; that point. */
    private static double[] descend(double c) throws Exception {
        params.setDeepPrecision(true);
        float[] f = params.getCamera().getForwardVector();
        double l = Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]);
        forward = new float[]{(float) (f[0] / l), (float) (f[1] / l), (float) (f[2] / l)};
        double[] s = null;
        for (int i = 0; i < 4; i++) {            // the point is as exact as the place it is seen from
            controller.renderStill(32, 18, 1, () -> false);
            controller.restoreViewportSize();
            double[] e = params.getCamera().getPositionD();
            double t = PrecisionLab.centreDistance(controller);
            if (!(t > 0)) throw new IllegalStateException("the centre ray misses the scene");
            s = new double[]{e[0] + forward[0] * t, e[1] + forward[1] * t, e[2] + forward[2] * t};
            before(s, Math.max(c, t * 1e-3), 0);
        }
        before(s, c, 0);
        return s;
    }

    /** The camera at distance {@code c} from {@code s}, turned around it by {@code degrees}. */
    private static void before(double[] s, double c, double degrees) {
        double a = Math.toRadians(degrees), x = forward[0] * Math.cos(a) + forward[2] * Math.sin(a), z = forward[2] * Math.cos(a) - forward[0] * Math.sin(a);
        params.getCamera().setPosition(s[0] - x * c, s[1] - forward[1] * c, s[2] - z * c);
        float[] q = CameraUtils.lookAt(new float[3], new float[]{(float) x, forward[1], (float) z});
        params.getCamera().setQuaternion(q[0], q[1], q[2], q[3]);
    }

    private static void report(String what, double seconds) {
        List<Long> at = new ArrayList<>(shownAt);
        List<Double> l = new ArrayList<>(latency);
        Collections.sort(l);
        double worst = 0;
        for (int i = 1; i < at.size(); i++) worst = Math.max(worst, (at.get(i) - at.get(i - 1)) / 1e6);
        System.out.printf(Locale.ROOT, "  %s: %.1f images/s, longest wait between two %.0f ms, image %s after its request (median), %s%n", what,
                at.size() / seconds, worst, l.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f ms", l.get(l.size() / 2)),
                last.get() == null ? "nothing shown" : last.get().width() + "x" + last.get().height());
    }

    private static BufferedImage picture(ViewportEvent.ViewportImage v) {
        BufferedImage b = new BufferedImage(v.width(), v.height(), BufferedImage.TYPE_INT_RGB);
        byte[] p = v.bgra();
        for (int i = 0; i < v.width() * v.height(); i++)
            b.setRGB(i % v.width(), i / v.width(), (p[4 * i + 2] & 255) << 16 | (p[4 * i + 1] & 255) << 8 | p[4 * i] & 255);
        return b;
    }
    private static void write(ViewportEvent.ViewportImage v, File f) throws Exception { if (v != null) ImageIO.write(picture(v), "png", f); }

    private static double psnr(ViewportEvent.ViewportImage v, BufferedImage truth) {
        if (v == null) return 0;
        BufferedImage a = picture(v);
        double sum = 0; int W = truth.getWidth(), H = truth.getHeight();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = a.getRGB(x * a.getWidth() / W, y * a.getHeight() / H), q = truth.getRGB(x, y);
            for (int s = 0; s < 24; s += 8) { double d = (p >> s & 255) - (q >> s & 255); sum += d * d; }
        }
        return 10 * Math.log10(255.0 * 255 / Math.max(1e-9, sum / (3.0 * W * H)));
    }

    private static void finish(boolean pass) {
        System.out.println(pass ? "PASS" : "FAIL " + (error == null ? "" : error));
        System.out.flush();
        controller.close();
        System.exit(pass ? 0 : 1);
    }
}
