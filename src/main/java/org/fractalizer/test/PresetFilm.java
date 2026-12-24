package org.fractalizer.test;

import javafx.application.Platform;
import org.fractalizer.animation.Timeline;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.config.FractalConfigManager;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.render.FFmpegExporter;
import org.fractalizer.ui.AnimationManager;
import org.fractalizer.ui.GLSLFractalizerController;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * The film a preset carries: its own timeline, played by the application's
 * {@link AnimationManager} and exported frame by frame the way the Export panel does it. What
 * comes out is what anyone gets by loading the preset and exporting its animation; nothing of
 * the film lives in this class.
 *
 * <pre>
 * mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.PresetFilm" \
 *     -Dexec.args="presets/FILM_NAUTILUS.frac out/film_nautilus 1280x720 48"
 * </pre>
 * A fifth argument "every=12" renders one frame in twelve and no MP4: the draft to judge the
 * movement on. "from=120" goes on from a frame, after an interruption. "clean" cleans the frames
 * with DLSS (RTX), a few samples each being enough then ("clean=0.5" draws them at half the size and
 * has DLSS bring them to the whole); "shutter=180" gives them motion blur.
 *
 * <p>To stop it, put a file named STOP in the output folder: it ends after the frame it is on and
 * lets go of the GPU. Never kill it: a process killed while the GPU works for it (OpenGL, CUDA)
 * can bring the display driver down, and Windows with it.
 */
public class PresetFilm {

    public static void main(String[] args) {
        int code = 1;
        try {
            code = run(args);
        } catch (Throwable t) {   // JavaFX keeps the JVM alive: a failure must end the harness
            t.printStackTrace();
        }
        System.exit(code);
    }

    static int run(String[] args) throws Exception {
        File preset = new File(args[0]);
        File outDir = new File(args.length > 1 ? args[1] : "out/preset_film");
        String[] res = (args.length > 2 ? args[2] : "1280x720").split("x");
        int w = Integer.parseInt(res[0]), h = Integer.parseInt(res[1]);
        int samples = args.length > 3 ? Integer.parseInt(args[3]) : 48;
        int every = 1, from = 0, to = Integer.MAX_VALUE;
        float shutter = 0;
        float clean = 0;
        for (int k = 4; k < args.length; k++) {
            if (args[k].startsWith("every=")) every = Integer.parseInt(args[k].substring(6));
            else if (args[k].startsWith("from=")) from = Integer.parseInt(args[k].substring(5));
            else if (args[k].startsWith("to=")) to = Integer.parseInt(args[k].substring(3));
            else if (args[k].startsWith("shutter=")) shutter = Float.parseFloat(args[k].substring(8));
            else if (args[k].equals("clean")) clean = 1;
            else if (args[k].startsWith("clean=")) clean = Float.parseFloat(args[k].substring(6));
            else throw new IllegalArgumentException("every=N, from=N, to=N, shutter=DEGREES, clean or clean=SCALE expected, not " + args[k]);
        }
        GLSLFractalizerController controller = PrecisionLab.start(w, h);
        int code = render(controller, preset, outDir, w, h, samples, every, from, to, shutter, clean);
        controller.close();
        return code;
    }

    /** The preset's animation, frame by frame, then its MP4; 0 when there is one. */
    static int render(GLSLFractalizerController controller, File preset, File outDir, int w, int h, int samples,
                      int every, int from) throws Exception {
        return render(controller, preset, outDir, w, h, samples, every, from, Integer.MAX_VALUE, 0, 0);
    }

    static int render(GLSLFractalizerController controller, File preset, File outDir, int w, int h, int samples,
                      int every, int from, int to, float shutter, float clean) throws Exception {
        FractalConfig config = FractalConfigManager.load(preset);
        if (config.animation == null) {
            System.out.println(preset + " carries no animation");
            return 1;
        }
        if (samples <= 0) return 0;      // the preset alone was wanted
        outDir.mkdirs();
        FocusPickProbe.loadScene(controller, preset.getPath());
        AbstractFractalParams params = (AbstractFractalParams) controller.getParams();
        AnimationManager manager = onFx(() -> {
            AnimationManager m = new AnimationManager(() -> params, () -> { }, null, s -> { });
            if (params instanceof NodeGraphParams ngp) m.onNodeGraphChanged(ngp);
            else m.onFractalTypeChanged(params.getType(), params);
            m.importAnimation(config.animation);
            return m;
        });
        Timeline timeline = manager.getTimeline();
        int all = timeline.getTotalFrames(), frames = Math.min(to, all), fps = (int) timeline.getFrameRate();
        controller.setFilmCleaning(clean > 0, clean);
        java.util.function.Consumer<Double> apply = t -> {
            try {
                onFx(() -> { timeline.setCurrentTime(t); manager.applyTimelineToParams(); return null; });
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        System.out.printf(Locale.ROOT, "=== PresetFilm: %s, %dx%d, %d spp, %d frames at %d fps%s ===%n",
                preset.getName(), w, h, samples, frames, fps, every > 1 ? ", one in " + every : "");
        long t0 = System.nanoTime();
        int done = 0, todo = (frames - from + every - 1) / every;
        File stop = new File(outDir, "STOP");
        for (int k = from; k < frames; k += every) {
            if (stop.exists()) {
                System.out.println("  stopped before frame " + (k + 1) + ", go on with from=" + k);
                controller.setFilmCleaning(false);
                return 2;
            }
            double time = k / timeline.getFrameRate();
            apply.accept(time);
            File frame = new File(outDir, String.format("frame_%05d.png", k));
            if (shutter > 0) controller.exportAnimationFrameWithMotionBlur(frame, w, h, samples, time, timeline.getFrameRate(), shutter, apply);
            else controller.exportAnimationFrame(frame, w, h, samples);
            if (++done % 10 == 1 || done == todo) {
                double el = (System.nanoTime() - t0) / 1e9;
                System.out.printf(Locale.ROOT, "  frame %4d / %d  %5.0f s, %.0f s left%n", k + 1, frames, el, el / done * (todo - done));
            }
        }
        controller.setFilmCleaning(false);
        if (every == 1 && fps > 1 && frames == all) {
            File mp4 = new File(outDir, "film.mp4");
            FFmpegExporter.ExportResult r = FFmpegExporter.createMP4(outDir, mp4, fps);
            System.out.println(r.success ? "video: " + mp4.getAbsolutePath() : "ffmpeg: " + r.message);
            return r.success ? 0 : 1;
        }
        return 0;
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
}
