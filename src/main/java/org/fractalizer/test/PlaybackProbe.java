package org.fractalizer.test;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import org.fractalizer.animation.Timeline;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.render.ViewportEvent;
import org.fractalizer.ui.AnimationManager;
import org.fractalizer.ui.GLSLFractalizerController;
import org.fractalizer.ui.panels.EnvironmentPanel;
import org.fractalizer.ui.panels.FractalPanel;
import org.fractalizer.ui.panels.LightingPanel;
import org.fractalizer.ui.panels.MaterialPanel;
import org.fractalizer.ui.panels.PostProcessingPanel;
import org.fractalizer.ui.panels.QualityPanel;
import org.fractalizer.ui.panels.Refreshable;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * An animated preset played in the viewport as the application plays it: the preset's own timeline moved by the
 * clock on the JavaFX thread (AnimationManager.updatePlayback, the application's own step), the application's six
 * panels refreshed from the scene at every frame as it refreshes them, the scene asked of the viewport. Counts the
 * images shown and says how each was made (DLSS, the path-traced preview, the classic one), keeps what was on
 * screen every few seconds, and, given the folder of the film's exported frames, finds for each picture the frame
 * it is closest to: how far the screen is from the film, and how late.
 *
 * <pre>mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.PlaybackProbe" \
 *     -Dexec.args="presets/FILM_RAYS_CATHEDRAL.frac out/playback 1920x1080 seconds=12 frames=out/rays/CATHEDRAL"</pre>
 * (preset outDir WxH [seconds=: how much of the film, all of it by default] [from=: seconds into the film]
 * [every=2: seconds between two pictures kept] ["off": without DLSS while moving] [frames=: the film's frames,
 * frame_%05d.png as PresetFilm writes them]). FAIL when nothing was shown, when a frame threw (a panel that cannot
 * show what the timeline gave the scene, as a colour past 1 once did), on a driver error, or when DLSS was asked
 * for and did not make most of the images.
 */
public class PlaybackProbe {

    private record Kept(double filmTime, ViewportEvent.ViewportImage image) {}

    private static final AtomicReference<ViewportEvent.ViewportImage> last = new AtomicReference<>();
    private static final List<Long> shownAt = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, Integer> kinds = Collections.synchronizedMap(new TreeMap<>());
    private static volatile boolean counting;
    private static volatile String error;
    private static volatile ViewportEvent.Phase phase;
    private static GLSLFractalizerController controller;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        String[] res = args[2].split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        double seconds = 0, from = 0, every = 2;
        boolean dlss = true;
        File framesDir = null;
        for (int i = 3; i < args.length; i++) {
            String a = args[i];
            if (a.equals("off")) dlss = false;
            else if (a.startsWith("seconds=")) seconds = Double.parseDouble(a.substring(8));
            else if (a.startsWith("from=")) from = Double.parseDouble(a.substring(5));
            else if (a.startsWith("every=")) every = Double.parseDouble(a.substring(6));
            else if (a.startsWith("frames=")) framesDir = new File(a.substring(7));
            else throw new IllegalArgumentException("seconds=, from=, every=, off or frames= expected, not " + a);
        }
        File out = new File(args[1]);
        out.mkdirs();
        File preset = new File(args[0]);
        String name = preset.getName().replace(".frac", "") + (dlss ? "_dlss" : "_preview");

        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        started.await();
        controller = new GLSLFractalizerController();
        controller.setViewportSize(w, h);
        FractalConfig cfg = FractalConfigManager.load(preset);
        if (cfg.animation == null) {
            System.out.println(preset + " carries no animation");
            controller.close();
            System.exit(1);
        }
        FocusPickProbe.loadScene(controller, preset.getPath());
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        controller.setFullSamples(64);
        controller.setViewportListener(new ViewportEvent.Listener() {
            @Override public void onImage(ViewportEvent.ViewportImage img) {
                last.set(img);
                if (counting) { shownAt.add(System.nanoTime()); kinds.merge(kind(img), 1, Integer::sum); }
            }
            @Override public void onStatus(ViewportEvent.Status st) {
                phase = st.phase();
                if (st.phase() == ViewportEvent.Phase.ERROR) error = st.message();
            }
        });
        AnimationManager manager = onFx(() -> {
            AnimationManager m = new AnimationManager(() -> params, () -> { }, null, s -> { });
            if (params instanceof NodeGraphParams ngp) m.onNodeGraphChanged(ngp);
            else m.onFractalTypeChanged(params.getType(), params);
            m.importAnimation(cfg.animation);
            return m;
        });
        Timeline timeline = manager.getTimeline();
        if (seconds <= 0 || from + seconds > timeline.getDuration()) seconds = timeline.getDuration() - from;
        // the panels the application refreshes at every frame of a film that plays (GLSLFractalizerApp)
        onFx(() -> {
            List<Refreshable> panels = new ArrayList<>();
            panels.add(new FractalPanel(controller, params, controller::requestRender));
            panels.add(new LightingPanel(() -> params, controller::requestRender));
            panels.add(new MaterialPanel(() -> params, controller::requestRender));
            panels.add(new QualityPanel(() -> params, controller::requestRender, on -> { }));
            panels.add(new PostProcessingPanel(controller.getEngine().getPostProcessParams(), () -> params, controller::requestRender));
            panels.add(new EnvironmentPanel(controller.getEngine(), () -> params, controller::requestRender));
            for (Refreshable p : panels) p.refreshFromParams(true);
            manager.setOnParamsApplied(() -> { for (Refreshable p : panels) p.refreshFromParams(true); });
            return null;
        });

        CountDownLatch answered = new CountDownLatch(1);
        if (dlss) controller.getViewport().setReconstruction(true, e -> { error = e; answered.countDown(); });
        else answered.countDown();
        if (!answered.await(120, TimeUnit.SECONDS)) error = "no answer from DLSS in two minutes";
        System.out.printf(Locale.ROOT, "=== PlaybackProbe: %s, %dx%d, %.1f s from %.1f s, DLSS %s, fast preview shading %s%n",
                preset.getName(), w, h, seconds, from, !dlss ? "off" : error == null ? "on" : "NOT AVAILABLE: " + error,
                params.isPreviewFastShading() ? "on" : "off");
        if (error != null) finish(false);

        // the film's first moment, at rest: the programs are built behind it, as in the app
        double first = from;
        onFx(() -> { timeline.setCurrentTime(first); manager.applyTimelineToParams(); controller.requestRender(); return null; });
        long built = System.nanoTime();
        while ((last.get() == null || phase == ViewportEvent.Phase.COMPILING) && System.nanoTime() - built < 60e9) Thread.sleep(50);
        for (int i = 0; i < 3; i++) { Platform.runLater(controller::requestRender); Thread.sleep(700); }

        // ---- the film plays as in the application: Play, then at every JavaFX frame the manager's own step (the
        //      clock moves the timeline, the scene takes its values, the panels are refreshed) and one request
        List<Kept> kept = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        double length = seconds, step = every, end = Math.min(timeline.getDuration(), from + seconds);
        double[] played = {seconds};
        shownAt.clear(); kinds.clear();
        Platform.runLater(() -> {
            timeline.setLooping(false);
            timeline.setCurrentTime(first);
            timeline.play();
            counting = true;
            long start = System.nanoTime();
            new AnimationTimer() {
                int next = 1;
                @Override public void handle(long now) {
                    try {
                        double el = (System.nanoTime() - start) / 1e9;
                        if (!timeline.isPlaying() || timeline.getCurrentTime() >= end - 1e-9 || el > length + 30) {
                            counting = false; stop(); timeline.pause(); played[0] = el; done.countDown();
                            return;
                        }
                        if (el >= next * step) { kept.add(new Kept(timeline.getCurrentTime(), last.get())); next++; }
                        if (manager.updatePlayback(now)) controller.requestRender();
                    } catch (Throwable t) {     // a frame that throws would throw at every frame: once is the answer
                        t.printStackTrace();
                        error = "a frame threw at " + String.format(Locale.ROOT, "%.2f s", timeline.getCurrentTime()) + ": " + t;
                        counting = false; stop(); done.countDown();
                    }
                }
            }.start();
        });
        if (!done.await((long) length + 120, TimeUnit.SECONDS)) error = "the film did not end";
        if (error != null) finish(false);
        List<Long> at = new ArrayList<>(shownAt);
        double worst = 0;
        for (int i = 1; i < at.size(); i++) worst = Math.max(worst, (at.get(i) - at.get(i - 1)) / 1e6);
        int all = 0, byDlssCount = 0;
        for (Map.Entry<String, Integer> k : new TreeMap<>(kinds).entrySet()) { all += k.getValue(); if (k.getKey().startsWith("DLSS")) byDlssCount += k.getValue(); }
        System.out.printf(Locale.ROOT, "  playing: %.1f s of film in %.1f s, %.1f images/s, longest wait between two %.0f ms; made by: %s%n",
                end - first, played[0], at.size() / Math.max(1e-9, played[0]), worst, kinds.isEmpty() ? "nothing shown" : kinds.toString());
        boolean byDlss = all > 0 && byDlssCount >= 0.8 * all;      // most of what was shown, not one image
        Thread.sleep(1500);
        ViewportEvent.ViewportImage rest = last.get();

        // ---- what was on screen, against the film
        for (Kept k : kept) {
            if (k.image() == null) continue;
            String file = String.format(Locale.ROOT, "%s_%05.1fs.png", name, k.filmTime());
            ImageIO.write(picture(k.image()), "png", new File(out, file));
            System.out.printf(Locale.ROOT, "  at %5.1f s: %s%s%n", k.filmTime(), kind(k.image()), against(k, framesDir, timeline.getFrameRate()));
        }
        if (rest != null) {
            ImageIO.write(picture(rest), "png", new File(out, name + "_end_at_rest.png"));
            System.out.printf(Locale.ROOT, "  at rest after the end: %s, %d samples%s%n", kind(rest), rest.samples(),
                    against(new Kept(first + length, rest), framesDir, timeline.getFrameRate()));
        }
        finish(error == null && !at.isEmpty() && (!dlss || byDlss && controller.getViewport().isReconstructionOn()));
    }

    /** How an image was made, in a few words. */
    private static String kind(ViewportEvent.ViewportImage img) {
        ViewportEvent.Frame f = img.frame();
        if (f == null) return img.width() + "x" + img.height();
        return (f.dlss() == ViewportEvent.Dlss.ACTIVE ? "DLSS" : f.pathTraced() ? "path traced" : "classic shading")
                + " " + f.width() + "x" + f.height();
    }

    /** The film's frame the picture is closest to, among those of the half second before it: how close, how late. */
    private static String against(Kept k, File framesDir, double fps) throws Exception {
        if (framesDir == null) return "";
        BufferedImage shown = small(picture(k.image()));
        int at = (int) Math.round(k.filmTime() * fps), best = -1;
        while (at > 0 && !new File(framesDir, String.format("frame_%05d.png", at)).isFile()
                && at > Math.round(k.filmTime() * fps) - fps) at--;      // past the film's end: its last frame
        double bestDb = -1;
        for (int lag = 0; lag <= (int) (fps / 2); lag += 2) {
            File f = new File(framesDir, String.format("frame_%05d.png", at - lag));
            if (!f.isFile()) continue;
            BufferedImage frame = ImageIO.read(f);
            if (frame == null) continue;
            double db = psnr(shown, small(frame));
            if (db > bestDb) { bestDb = db; best = lag; }
        }
        return best < 0 ? ", no frame of the film for that moment"
                : String.format(Locale.ROOT, ", closest to the film's frame %d (%.2f s before), %.1f dB", at - best, best / fps, bestDb);
    }

    /** Reduced to 640x360, by whole blocks of pixels when the size allows. */
    private static BufferedImage small(BufferedImage a) {
        int W = 640, H = 360;
        BufferedImage b = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        if (a.getWidth() % W == 0 && a.getHeight() % H == 0) {
            int fx = a.getWidth() / W, fy = a.getHeight() / H, n = fx * fy;
            int[] rows = new int[a.getWidth() * fy];
            for (int y = 0; y < H; y++) {
                a.getRGB(0, y * fy, a.getWidth(), fy, rows, 0, a.getWidth());
                for (int x = 0; x < W; x++) {
                    int r = 0, g = 0, bl = 0;
                    for (int j = 0; j < fy; j++) for (int i = 0; i < fx; i++) {
                        int p = rows[j * a.getWidth() + x * fx + i];
                        r += p >> 16 & 255; g += p >> 8 & 255; bl += p & 255;
                    }
                    b.setRGB(x, y, (r / n) << 16 | (g / n) << 8 | bl / n);
                }
            }
        } else {
            Graphics2D g = b.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(a, 0, 0, W, H, null);
            g.dispose();
        }
        return b;
    }

    private static double psnr(BufferedImage a, BufferedImage b) {
        double sum = 0;
        int W = a.getWidth(), H = a.getHeight();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = a.getRGB(x, y), q = b.getRGB(x, y);
            for (int s = 0; s < 24; s += 8) { double d = (p >> s & 255) - (q >> s & 255); sum += d * d; }
        }
        return 10 * Math.log10(255.0 * 255 / Math.max(1e-9, sum / (3.0 * W * H)));
    }

    private static BufferedImage picture(ViewportEvent.ViewportImage v) {
        BufferedImage b = new BufferedImage(v.width(), v.height(), BufferedImage.TYPE_INT_RGB);
        byte[] p = v.bgra();
        int[] row = new int[v.width()];
        for (int y = 0; y < v.height(); y++) {
            for (int x = 0; x < v.width(); x++) {
                int i = 4 * (y * v.width() + x);
                row[x] = (p[i + 2] & 255) << 16 | (p[i + 1] & 255) << 8 | p[i] & 255;
            }
            b.setRGB(0, y, v.width(), 1, row, 0, v.width());
        }
        return b;
    }

    private interface Call<T> { T get() throws Exception; }

    /** The timeline belongs to the JavaFX thread, here as in the application. */
    private static <T> T onFx(Call<T> call) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try { f.complete(call.get()); } catch (Throwable t) { f.completeExceptionally(t); }
        });
        return f.get();
    }

    private static void finish(boolean pass) {
        System.out.println(pass ? "PASS" : "FAIL " + (error == null ? "" : error));
        System.out.flush();
        controller.close();
        System.exit(pass ? 0 : 1);
    }
}
