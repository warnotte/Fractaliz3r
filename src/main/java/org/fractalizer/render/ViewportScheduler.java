package org.fractalizer.render;

import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.render.ViewportEvent.Listener;
import org.fractalizer.render.ViewportEvent.Status;
import org.fractalizer.render.ViewportEvent.ViewportImage;

import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * The one owner of the interactive viewport: it turns requests into bounded steps of GPU
 * work on the GL thread and decides, in one place, what preempts what.
 *
 * <p>Entry points ({@link #request}, {@link #refineNow}, {@link #pause}, {@link #resume})
 * may be called from any thread and never block. Everything else runs on the GL thread as
 * short tasks posted to the engine, so other GL work (an export, a resize) interleaves
 * between steps and waits at most one step. See docs/INTERACTIVE_RENDER.md.
 *
 * <p>Policy:
 * <ol>
 * <li>the latest request wins; a request not yet started is dropped by the next;</li>
 * <li>a newer request preempts a refinement at any step, a preview only once it has shown
 *     its first image, a compile at any step (the driver goes on with it and the program
 *     is there when the scene comes back);</li>
 * <li>a completed preview is followed, after {@link #REFINE_DELAY_MS} without a request,
 *     by a refinement of the same scene; {@link #refineNow} skips the wait, and asked during
 *     a compile or a preview it follows that preview at once;</li>
 * <li>with {@link #setReconstruction} on, a scene it takes is moved in through
 *     {@link Reconstruction} frames (path tracing, denoised) instead of previews, one per
 *     request, going on for a moment after the last; the refinement then replaces their
 *     image only once it is cleaner than theirs;</li>
 * <li>while paused nothing runs and requests are kept; {@link #resume} replays the last.</li>
 * </ol>
 */
public final class ViewportScheduler {

    public static final long REFINE_DELAY_MS = 400;
    static final long IMAGE_INTERVAL_NS = 200_000_000L;   // refinement frames to the UI
    static final long STATUS_INTERVAL_NS = 100_000_000L;
    private static final boolean DEBUG = Boolean.getBoolean("fractalizer.debugRender");

    private final GLSLEngine engine;
    private final CostModel costs = new CostModel();
    private final Consumer<Runnable> ui;                    // how events reach the listener
    private volatile Listener listener;

    // Cross-thread mailbox
    private final AtomicReference<SceneSnapshot> pending = new AtomicReference<>();
    private final AtomicInteger pauseDepth = new AtomicInteger();
    private volatile boolean refineRequested;

    // GL-thread state
    private Job current;
    private SceneSnapshot lastShown;          // the scene on screen, for refine and resume
    private ScheduledFuture<?> refineTimer;
    // At most one step waits in the GL queue, whoever asked for it (a request from the
    // JavaFX thread, the step before, the refine timer): two would run two chains of steps.
    private final AtomicBoolean stepQueued = new AtomicBoolean();
    private float previewScaleNow;            // the scale of the last preview, for the dead band
    private Reconstruction reconstruction;    // null: off, or not available
    private boolean reconstructedShown;       // the image on screen is one of its frames
    private volatile boolean reconstructionWanted;

    /** A step of GPU work, for the probes: which job, what it cost, what it was planned to. */
    public record StepRecord(String job, long gpuNs, long planNs) {}
    private volatile StepRecord longest;

    private void noteStep(String job, long gpuNs, long planNs) {
        StepRecord l = longest;
        if (l == null || gpuNs > l.gpuNs()) longest = new StepRecord(job, gpuNs, planNs);
    }

    /** The longest step since the last call, null when none ran (ViewportDiveProbe). */
    public StepRecord takeLongestStep() {
        StepRecord l = longest;
        longest = null;
        return l;
    }

    public ViewportScheduler(GLSLEngine engine, Consumer<Runnable> uiExecutor) {
        this.engine = engine;
        this.ui = uiExecutor;
    }

    public void setListener(Listener listener) { this.listener = listener; }

    public CostModel costs() { return costs; }

    // ---- entry points, any thread ----------------------------------------------------

    /** The scene is now {@code scene}: show it. Replaces any request not yet started. */
    public void request(SceneSnapshot scene) {
        pending.set(scene);
        queueStep();
    }

    /** Refine the scene on screen now, without waiting for the idle delay. Asked while a
     *  compile or a preview runs, it follows that preview at once instead of being lost. */
    public void refineNow() {
        refineRequested = true;
        queueStep();
    }

    /** Stop rendering the viewport until {@link #resume}; nestable. Returns after the
     *  current step: the GL thread is then free for whoever paused. Called from the
     *  thread that will use the engine, never from the GL thread itself. */
    public void pause() {
        pauseDepth.incrementAndGet();
        engine.postAndWait(() -> { dropCurrent(); emit(Status.paused()); });
    }

    public void resume() {
        if (pauseDepth.decrementAndGet() > 0) return;
        engine.post(() -> {
            if (pending.get() == null && lastShown != null) pending.compareAndSet(null, lastShown);
            queueStep();
        });
    }

    public boolean isPaused() { return pauseDepth.get() > 0; }

    /** Whether a completed preview is followed by a refinement after the idle delay
     *  (the Quality panel's "auto full quality"); {@link #refineNow} always works. */
    public void setAutoRefine(boolean on) { autoRefine = on; }
    private volatile boolean autoRefine = true;

    /**
     * Show moves through DLSS Ray Reconstruction, or stop. Never blocks: {@code answer} comes
     * on the UI's thread, null when done, else why it is not available.
     */
    public void setReconstruction(boolean on, Consumer<String> answer) {
        reconstructionWanted = on;
        engine.enqueue(() -> {
            String error = null;
            try {
                if (!on) closeReconstruction();
                else if (reconstruction == null) reconstruction = new Reconstruction(engine, engine.openRayReconstruction());
            } catch (RuntimeException e) {
                error = String.valueOf(e.getMessage());
                reconstructionWanted = false;
            }
            String said = error;
            if (answer != null) ui.accept(() -> answer.accept(said));
        });
    }
    public boolean isReconstructionOn() { return reconstructionWanted; }

    private void closeReconstruction() {
        if (current instanceof ReconstructJob) dropCurrent();
        if (reconstruction != null) { reconstruction.close(); reconstruction = null; }
        reconstructedShown = false;
    }

    /** Whether a job is running (for status displays; a snapshot in time). */
    public boolean isBusy() { return current != null || pending.get() != null; }

    public void close() {
        pauseDepth.incrementAndGet();
        engine.postAndWait(() -> { dropCurrent(); cancelRefineTimer(); closeReconstruction(); });   // no refine may fire after the engine is gone
    }

    // ---- the loop, GL thread ---------------------------------------------------------

    /** Queue the next step behind any GL work already waiting. Never inline, even from the
     *  GL thread: a step that ran the next one inside itself held the GL thread for the whole
     *  job, so a focus read or a pause posted meanwhile waited for the end of the refinement
     *  (FocusPickProbe) while requests, checked at every step, still preempted. */
    private void queueStep() {
        if (stepQueued.compareAndSet(false, true)) engine.enqueue(this::step);
    }

    private void step() {
        stepQueued.set(false);
        if (pauseDepth.get() > 0) { dropCurrent(); return; }

        SceneSnapshot req = pending.get();
        if (req != null && (current == null || current.preemptible())) {
            pending.compareAndSet(req, null);
            dropCurrent();
            cancelRefineTimer();
            current = startJob(req);
        }
        if (refineRequested) {
            if (current instanceof RefineJob) refineRequested = false;                        // already under way
            else if (current == null && lastShown != null) { refineRequested = false; current = new RefineJob(lastShown); }
            else if (current == null && pending.get() == null) refineRequested = false;       // nothing to refine
            // else a compile or a preview is running, or about to: the preview's end starts the refinement
        }
        if (current == null) return;

        boolean done;
        long t0 = DEBUG ? System.nanoTime() : 0;
        try {
            done = current.step();
            if (DEBUG) System.out.printf("[viewport] %s step %d ms%s%n", current, (System.nanoTime() - t0) / 1_000_000, done ? " done" : "");
        } catch (RuntimeException e) {
            e.printStackTrace();
            emit(Status.error(e.getMessage() == null ? e.toString() : e.getMessage()));
            current = null;
            return;
        }
        if (done) {
            Job finished = current;
            current = null;
            finished.finished();
        }
        if (current != null || pending.get() != null) queueStep();
    }

    private String previewNote;               // why DLSS, though on, does not show this move

    private Job startJob(SceneSnapshot scene) {
        // Deep precision whose program is known not to compile: the next one (double, then float).
        while (scene.hasFallback() && engine.knownToFail(scene.programKey(), scene.programSource(), scene.programDefines())) {
            scene = scene.next();
        }
        boolean taken = reconstruction != null && Reconstruction.takes(scene);
        boolean light = taken && Reconstruction.chooseScale(costs.nsPerPixel(Reconstruction.costKey(scene), true), scene.viewportWidth(), scene.viewportHeight(), 0) >= 0;
        previewNote = reconstruction == null || light ? null : taken ? "view too heavy" : "not for this kind of view";
        if (light) {
            GLSLEngine.Build g = Reconstruction.prepare(engine, scene);
            if (g == GLSLEngine.Build.READY) {
                warm(scene);
                return new ReconstructJob(scene);
            }
            previewNote = g == GLSLEngine.Build.FAILED ? "its shader does not compile" : "compiling its shader";
        }                                      // else the ordinary preview, while its program is built
        GLSLEngine.Build b = prepare(scene, true);
        if (b != GLSLEngine.Build.FAILED && engine.compilesInBackground()) warm(scene);
        return b == GLSLEngine.Build.READY ? new PreviewJob(scene) : new CompileJob(scene);
    }

    /** Start, or look at, the build of what draws the scene's preview or its refinement. */
    private GLSLEngine.Build prepare(SceneSnapshot s, boolean preview) {
        return engine.prepare(s.programKey(), s.programSource(), s.programDefines(),
                s.uniformsFor(s.viewportHeight(), preview), s.causticPhotonsFor(preview, 1f) > 0);
    }

    /** The other programs this scene is about to need, built while the preview is looked at:
     *  the refinement's, and the probe's (focus pick, auto speed). */
    private void warm(SceneSnapshot s) {
        prepare(s, false);
        engine.prepareProbe(s.programKey(), s.programSource(), s.programDefines(), s.uniformsFor(s.viewportHeight(), false));
    }

    /** How long a step that finds a build unfinished waits before the next one looks again. */
    private static final long BUILD_POLL_NS = 2_000_000L;

    private void dropCurrent() {
        if (current != null) { current.cancel(); current = null; }
    }

    private void cancelRefineTimer() {
        if (refineTimer != null) { refineTimer.cancel(false); refineTimer = null; }
    }

    private void scheduleRefine(SceneSnapshot scene) {
        cancelRefineTimer();
        if (!autoRefine) return;
        refineTimer = engine.postDelayed(() -> {
            refineTimer = null;
            if (pauseDepth.get() > 0 || current != null || pending.get() != null) return;
            current = new RefineJob(scene);
            queueStep();
        }, REFINE_DELAY_MS);
    }

    private void emit(Status s) {
        Listener l = listener;
        if (l != null) ui.accept(() -> l.onStatus(s));
    }

    private long lastReadbackNs;              // what the last frame cost to read back and convert

    /** What the image about to be emitted is: drawn at w x h with these uniforms. */
    private ViewportEvent.Frame frame(SceneSnapshot s, Map<String, Object> uniforms, int w, int h, ViewportEvent.Dlss dlss) {
        ViewportEvent.Precision p = !on(s.uniforms(), "deepPrecision") ? ViewportEvent.Precision.FLOAT
                : !SceneSnapshot.isDeep(s.programSource()) ? ViewportEvent.Precision.DEEP_UNAVAILABLE
                : s.programSource().contains(org.fractalizer.engine.DeepSource.BOTH_DEFINE) ? ViewportEvent.Precision.DEEP : ViewportEvent.Precision.DEEP_DOUBLE;
        return new ViewportEvent.Frame(w, h, s.viewportWidth(), s.viewportHeight(),
                on(uniforms, "pathTracingEnabled"), on(s.uniforms(), "pathTracingEnabled"),
                dlss, dlss == ViewportEvent.Dlss.PAUSED ? previewNote : null, p);
    }
    private static boolean on(Map<String, Object> uniforms, String name) { return Integer.valueOf(1).equals(uniforms.get(name)); }

    private void emitImage(ViewportEvent.Frame made) {
        Listener l = listener;
        if (l == null) return;
        long t0 = System.nanoTime();
        GLSLEngine.ViewportFrame f = engine.readViewportFrame();
        ViewportImage img = new ViewportImage(f.width(), f.height(), f.bgra(), f.samples(), made);
        lastReadbackNs = System.nanoTime() - t0;
        if (DEBUG) System.out.printf("[viewport] readback %dx%d %d ms%n", f.width(), f.height(), lastReadbackNs / 1_000_000);
        ui.accept(() -> l.onImage(img));
    }

    /** Bind the engine to a scene at a size: program, SSBO, photons per sample, framebuffers,
     *  fresh accumulation. */
    private void bind(SceneSnapshot scene, int w, int h, int causticPhotons) {
        engine.resize(w, h);
        engine.setActiveProgram(scene.programKey());
        engine.updateMaterialSSBO(scene.materialSSBO());
        engine.updateLightSSBO(scene.lightSSBO());
        engine.setCausticPhotons(causticPhotons);
        engine.resetAccumulation();
    }

    // ---- jobs ------------------------------------------------------------------------

    private interface Job {
        /** One bounded step. @return true when the job is complete. */
        boolean step();
        /** Whether a newer request may replace this job now. */
        boolean preemptible();
        /** The job is dropped before completion. */
        void cancel();
        /** The job completed. */
        void finished();
    }

    /** Waits for the preview's program (and its photon program when the preview has caustics)
     *  in short steps, so the GL thread stays available and a newer scene takes over at once.
     *  On success the preview of the same scene follows. */
    private final class CompileJob implements Job {
        private SceneSnapshot s;
        CompileJob(SceneSnapshot scene) { this.s = scene; emit(Status.compiling()); }

        @Override public boolean step() {
            GLSLEngine.Build b = prepare(s, true);
            if (b == GLSLEngine.Build.PENDING) { java.util.concurrent.locks.LockSupport.parkNanos(BUILD_POLL_NS); return false; }
            if (b == GLSLEngine.Build.READY) {
                pending.compareAndSet(null, s);   // the preview of what was just compiled
                return true;
            }
            String err = engine.buildError(s.programKey());
            if (!s.hasFallback()) {
                System.err.println("Scene shader error: " + err);
                emit(Status.error(err));
                return true;
            }
            s = s.next();
            if (SceneSnapshot.isDeep(s.programSource())) {
                // the deep entry in float-float refused: the same in double, nothing to show
                System.err.println("Deep precision in double for this scene (its float-float program does not compile): " + err);
            } else {
                // Deep precision: the scene's estimator does not compile with a deep entry.
                // Say so, and show the scene in float rather than nothing.
                System.err.println("Deep precision is not available for this scene, rendering in float: " + err);
                emit(Status.error("Deep precision is not available for this scene (its estimator does not compile in double); "
                        + "rendering it in float. " + err.lines().findFirst().orElse("")));
            }
            return false;
        }

        @Override public boolean preemptible() { return true; }
        @Override public void cancel() {}
        @Override public void finished() {}
        @Override public String toString() { return "compile"; }
    }

    /**
     * Path-traced frames of the scene through the denoiser: one per step, each shown, the
     * first for the move that asked and the rest while nothing moves, until the image has
     * settled. The history is the {@link Reconstruction}'s and goes on across jobs.
     */
    private final class ReconstructJob implements Job {
        /** After the last move: at least this many frames and the refinement's delay, at most this long. */
        private static final int SETTLE_FRAMES = 16;
        private static final long SETTLE_NS = 1_500_000_000L;
        private final SceneSnapshot scene;
        private final long started = System.nanoTime();
        private int frames;
        private boolean tooHeavy;

        ReconstructJob(SceneSnapshot scene) { this.scene = scene; emit(Status.preview()); }

        @Override public boolean step() {
            bind(scene, scene.viewportWidth(), scene.viewportHeight(), scene.causticPhotons() == 0 ? 0 : Math.max(64, scene.causticPhotons() / 2));
            try {
                if (!reconstruction.draw(scene, costs)) {
                    tooHeavy = true;                          // startJob takes the preview from now on
                    pending.compareAndSet(null, scene);
                    return true;
                }
            } catch (RuntimeException e) {
                reconstructionWanted = false;
                Reconstruction broken = reconstruction;
                reconstruction = null; tooHeavy = true;
                pending.compareAndSet(null, scene);
                emit(Status.error("DLSS stopped: " + e.getMessage()));
                try { broken.close(); } catch (RuntimeException ignored) { }
                return true;
            }
            emitImage(frame(scene, scene.uniforms(), reconstruction.width(), reconstruction.height(), ViewportEvent.Dlss.ACTIVE));
            reconstructedShown = true;
            frames++;
            long t = System.nanoTime() - started;
            return refineRequested || (frames >= SETTLE_FRAMES && t >= REFINE_DELAY_MS * 1_000_000L) || t >= SETTLE_NS;
        }
        @Override public boolean preemptible() { return true; }
        @Override public void cancel() {}
        @Override public void finished() {
            if (tooHeavy) return;
            lastShown = scene;
            if (refineRequested || autoRefine) { refineRequested = false; current = new RefineJob(scene); }
        }
        @Override public String toString() { return "reconstruct " + (reconstruction == null ? "" : reconstruction.size()) + " frame " + frames; }
    }

    /** Samples before a refinement takes the screen from a reconstructed image: fewer are noisier than it. */
    static final int CLEANER_THAN_RECONSTRUCTED = 32;

    /** A few samples at the size the cost model picks; the first image goes out after the
     *  first step, whatever happens next. */
    private final class PreviewJob implements Job {
        private final SceneSnapshot scene;
        private final String costKey;
        private final int w, h;
        private final Map<String, Object> uniforms;
        private int samples;
        private boolean shown;

        PreviewJob(SceneSnapshot scene) {
            this.scene = scene;
            this.costKey = CostModel.keyFor(scene);
            float scale = costs.previewScale(costKey, scene.viewportWidth(), scene.viewportHeight(),
                    scene.previewScale(), previewScaleNow);
            previewScaleNow = scale;
            w = Math.max(160, Math.round(scene.viewportWidth() * scale));
            h = Math.max(90, Math.round(scene.viewportHeight() * scale));
            uniforms = scene.uniformsFor(h, true);
            bind(scene, w, h, scene.causticPhotonsFor(true, scale));
            emit(Status.preview());
        }

        @Override public boolean step() {
            int n = Math.min(costs.samplesPerStep(costKey, true, w, h, CostModel.STEP_BUDGET_NS), scene.previewSamples() - samples);
            GLSLEngine.GpuTimer timer = engine.timer();
            timer.begin();
            engine.renderSamples(uniforms, n);
            timer.end();
            engine.fence().await();
            long ns = timer.elapsedNs();
            costs.record(costKey, true, (long) w * h * n, ns);
            noteStep(this.toString(), ns, CostModel.STEP_BUDGET_NS);
            samples += n;
            boolean done = samples >= scene.previewSamples();
            if (!shown || done) { emitImage(frame(scene, uniforms, w, h, previewNote == null ? ViewportEvent.Dlss.OFF : ViewportEvent.Dlss.PAUSED)); shown = true; reconstructedShown = false; }
            return done;
        }
        @Override public String toString() { return "preview " + w + "x" + h + " " + samples + "/" + scene.previewSamples(); }
        @Override public boolean preemptible() { return shown; }
        @Override public void cancel() {}
        @Override public void finished() {
            lastShown = scene;
            if (refineRequested) { refineRequested = false; current = new RefineJob(scene); }   // asked for during this preview
            else scheduleRefine(scene);
        }
    }

    /**
     * Full size, full quality, many samples. A step is whole samples when they fit the
     * refinement slice, else one strip of a sample, waited for before the next: every
     * sync between two draws costs the tail of the draw before it, and keeping a strip
     * in flight did not hide it (StripCostProbe), so the slice is what bounds the price
     * and the resume latency alike. Frames go out between samples only, every
     * {@link #IMAGE_INTERVAL_NS} or five readbacks' worth, whichever is longer.
     */
    private final class RefineJob implements Job {
        private final SceneSnapshot scene;
        private final String costKey;
        private final int w, h;
        private final Map<String, Object> uniforms;
        private long started = System.nanoTime();
        private boolean programReady;
        private long lastImage = 0, lastStatus = 0;
        private int samples;
        private int stripY = -1;         // >= 0 while a sliced sample is open
        private int lastRows = 0;
        // The first sample is drawn in strips, the first of 1/64 of the frame, whatever the
        // estimate says: the full-quality estimate dates from the last refinement, which may
        // have been far less deep (a dive goes from float-float to double, rays stop
        // converging). Each strip's cost resets the estimate when it jumped
        // (CostModel.record), and no strip is planned past what the dearest row seen in this
        // job allows in STRIP_CEILING_NS: rows differ (sky, surface, rays that never
        // converge), and strips planned on the frame's average ran 7 times their slice
        // (ViewportDiveProbe, Mandelbulb down to 1e-15). Whole samples once one was measured.
        private boolean begun, measured;
        private double worstRowNs;

        RefineJob(SceneSnapshot scene) {
            this.scene = scene;
            this.costKey = CostModel.keyFor(scene);
            w = scene.viewportWidth();
            h = scene.viewportHeight();
            uniforms = scene.uniformsFor(h, false);
            bind(scene, w, h, scene.causticPhotonsFor(false, 1f));
            emit(Status.refining(0, scene.fullSamples()));
        }

        @Override public boolean step() {
            if (!programReady) {
                // The preview is on screen meanwhile, and a move takes over at the next step.
                GLSLEngine.Build b = prepare(scene, false);
                if (b == GLSLEngine.Build.PENDING) { java.util.concurrent.locks.LockSupport.parkNanos(BUILD_POLL_NS); return false; }
                if (b == GLSLEngine.Build.FAILED) {
                    if (scene.hasFallback()) pending.compareAndSet(null, scene);   // startJob takes the next program
                    else emit(Status.error(engine.buildError(scene.programKey())));
                    return true;
                }
                programReady = true;
                started = System.nanoTime();
            }
            long slice = CostModel.REFINE_SLICE_NS;
            GLSLEngine.GpuTimer timer = engine.timer();
            long pixels;
            int stripRows = 0;
            timer.begin();
            if (measured && stripY < 0 && !costs.sampleExceedsStep(costKey, false, w, h, slice)) {
                int n = Math.min(costs.samplesPerStep(costKey, false, w, h, slice), scene.fullSamples() - samples);
                engine.renderSamples(uniforms, n);
                pixels = (long) w * h * n;
                samples += n;
                lastRows = 0;
            } else {
                if (stripY < 0) { engine.beginSample(uniforms); stripY = 0; }
                int planned = begun ? costs.rowsPerStrip(costKey, false, w, h, lastRows, slice)
                                      : Math.max(1, h / CostModel.FIRST_STRIP_FRACTION);
                if (worstRowNs > 0) planned = (int) Math.max(1, Math.min(planned, CostModel.STRIP_CEILING_NS / worstRowNs));
                begun = true;
                stripRows = Math.min(planned, h - stripY);
                engine.drawRows(stripY, stripRows);
                pixels = (long) w * stripRows;
                stripY += stripRows;
                lastRows = stripRows;
                if (stripY >= h) { engine.commitSample(); stripY = -1; samples++; measured = true; }
            }
            timer.end();
            engine.fence().await();
            long ns = timer.elapsedNs();
            if (reconstruction != null && measured) Reconstruction.reconsider(costs, scene);
            if (stripRows > 0) worstRowNs = Math.max(worstRowNs, (double) ns / stripRows);
            costs.record(costKey, false, pixels, ns);
            noteStep(this.toString(), ns, slice);

            boolean done = samples >= scene.fullSamples();
            long now = System.nanoTime();
            long interval = Math.max(IMAGE_INTERVAL_NS, 5 * lastReadbackNs);
            boolean worthShowing = !reconstructedShown || samples >= CLEANER_THAN_RECONSTRUCTED;
            if (stripY < 0 && (done || (worthShowing && now - lastImage >= interval))) {
                emitImage(frame(scene, scene.uniforms(), scene.viewportWidth(), scene.viewportHeight(),
                        reconstruction == null ? ViewportEvent.Dlss.OFF : ViewportEvent.Dlss.STANDBY));
                lastImage = System.nanoTime(); reconstructedShown = false;
            }
            if (done) emit(Status.done(samples, (System.nanoTime() - started) / 1_000_000));
            else if (now - lastStatus >= STATUS_INTERVAL_NS) { emit(Status.refining(samples, scene.fullSamples())); lastStatus = now; }
            return done;
        }

        @Override public String toString() { return "refine " + w + "x" + h + " " + samples + "/" + scene.fullSamples() + (stripY >= 0 ? " row " + stripY : ""); }
        @Override public boolean preemptible() { return true; }
        @Override public void cancel() {
            if (stripY >= 0) { engine.discardSample(); stripY = -1; }
        }
        @Override public void finished() { lastShown = scene; }
    }
}
