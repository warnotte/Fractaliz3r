package org.fractalizer.render;

import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.engine.RayReconstruction;
import org.fractalizer.engine.ShaderSwitches;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.IntFunction;

/**
 * The frames of a film, each cleaned by DLSS Ray Reconstruction with what the frames before it
 * saw: a few samples per pixel give what would take hundreds.
 *
 * <p>A frame is drawn in passes spread over its time: each pass averages a few samples of the
 * scene as it is at that instant, all through the same point of the pixel so that they share
 * their guides, and is cleaned with the passes before it. The passes the shutter is open for are
 * averaged: that is the motion blur, made of clean images. The lens comes after the cleaning
 * (lens.glsl), as in the viewport.
 *
 * <p>Every piece of work sent to the GPU stays near {@link ExportSampler#STEP_NS}, as in any
 * export. Call from any thread but the GL thread.
 */
public final class CleanFilm implements AutoCloseable {

    private static final int JITTERS = 64;
    /** Passes drawn before the first frame, which has none before it to learn from. */
    private static final int WARM_UP = 12;

    private final GLSLEngine engine;
    private final RayReconstruction rr;
    private final float scale;
    private GLSLEngine.GuidedBuffers buffers;
    private boolean fresh = true;            // nothing is known of the frames before
    private int pass;                        // since the film began
    private int sample;
    private String program;
    // the pass before
    private double[] camPos;
    private float[] camQuat;
    private float tanHalfFov;
    // what the rows of a sample cost, from the last one
    private double[] rowNs;
    private double worstRowNs;

    /** @param scale the size the samples are drawn at, as a part of the frame's: 1, or down to a half, DLSS making
     *               up for the rest from the passes' different points of the pixels
     *  @throws RuntimeException saying why DLSS is not available */
    public CleanFilm(GLSLEngine engine, float scale) {
        this.engine = engine;
        this.scale = Math.max(0.5f, Math.min(1f, scale));
        RayReconstruction[] r = new RayReconstruction[1];
        engine.postAndWait(() -> r[0] = engine.openRayReconstruction());
        rr = r[0];
    }

    /** Into how many passes a frame of so many samples is best cut: the more, the finer the
     *  motion blur and the better the denoiser follows, but one sample is hard on it. */
    public static int passesFor(int samples) { return Math.max(1, Math.min(8, samples / 2)); }

    /**
     * Draw one frame and leave it in the engine's accumulation, ready to be read. The engine has
     * the scene's program active and the frame's size.
     *
     * @param at       the scene's uniforms at a pass of the frame, asked for just before it is drawn
     * @param passes   how many there are
     * @param open     how many of them, the last ones, the shutter is open for
     * @param samples  averaged in each
     * @param passMs   time between two passes
     * @return false when it was cancelled: there is no frame then
     */
    public boolean draw(IntFunction<Map<String, Object>> at, int passes, int open, int samples, int w, int h, float passMs,
                        DoubleConsumer onProgress, BooleanSupplier cancel) {
        if (buffers == null || buffers.outWidth != w || buffers.outHeight != h) resize(w, h);
        int rowsAll = buffers.height;
        int warm = fresh ? WARM_UP : 0;
        boolean shown = false;
        for (int p = -warm; p < passes; p++) {
            Map<String, Object> scene = at.apply(Math.max(0, p));
            float jx = (float) (Reconstruction.halton(pass % JITTERS + 1, 2) - 0.5), jy = (float) (Reconstruction.halton(pass % JITTERS + 1, 3) - 0.5);
            Map<String, Object> u = guided(scene, jx, jy);
            u.put("fullResolution", new float[]{buffers.width, buffers.height});
            boolean reset = fresh;
            for (int s = 0; s < samples; s++, sample++) {
                for (int y = 0; y < rowsAll; ) {
                    if (cancel != null && cancel.getAsBoolean()) return false;
                    int rows = ExportSampler.rowsFrom(y, rowsAll, rowNs, worstRowNs, y == 0 ? 0 : rowsAll / 16), from = y;
                    boolean first = s == 0 && y == 0;
                    long ns = step(() -> engine.drawGuidedRows(buffers, u, sample, from, rows, 1f / samples, first));
                    double perRow = (double) ns / rows;
                    Arrays.fill(rowNs, y, y + rows, perRow);
                    worstRowNs = Math.max(worstRowNs, perRow);
                    y += rows;
                }
                if (onProgress != null) onProgress.accept(((p + warm) * samples + s + 1.0) / ((passes + warm) * samples));
            }
            boolean kept = p >= passes - open, firstKept = kept && !shown;
            engine.postAndWait(() -> {
                rr.evaluate(jx, jy, reset, passMs);
                if (!kept) return;
                if (firstKept) engine.beginGuidedImage();
                if (lens(scene)) engine.addGuidedThroughLens(buffers, scene, jx, jy, 1f / open);
                else engine.addGuided(buffers, 1f / open);
            });
            shown |= kept;
            fresh = false; pass++;
        }
        return true;
    }

    /** The uniforms of a guided sample: the scene's, less the lens and what counts samples per
     *  pixel, with where the camera was at the pass before. */
    private Map<String, Object> guided(Map<String, Object> scene, float jx, float jy) {
        Map<String, Object> u = new HashMap<>(scene);
        double[] pos = (double[]) u.get("camPosD");
        float[] quat = (float[]) u.get("camQuat");
        float tan = (Float) u.get("tanHalfFov");
        String now = engine.activeProgramKey();
        if (fresh || !now.equals(program)) { fresh = true; camPos = pos; camQuat = quat; tanHalfFov = tan; program = now; }
        u.put("dofEnabled", 0);
        u.put("tiltShiftEnabled", 0);
        u.put("adaptiveSampling", 0);
        u.put(ShaderSwitches.GUIDE_JITTER, new float[]{jx, jy});
        u.put("prevCamQuat", camQuat);
        u.put("prevCamShift", new float[]{(float) (pos[0] - camPos[0]), (float) (pos[1] - camPos[1]), (float) (pos[2] - camPos[2])});
        u.put("prevTanHalfFov", tanHalfFov);
        camPos = pos.clone(); camQuat = quat.clone(); tanHalfFov = tan;
        return u;
    }

    private static boolean lens(Map<String, Object> u) {
        return u.get("dofEnabled") instanceof Integer i && i == 1 && u.get("aperture") instanceof Float a && a > 0f;
    }

    private long step(Runnable draw) {
        long[] ns = new long[1];
        engine.postAndWait(() -> {
            GLSLEngine.GpuTimer timer = engine.timer();
            timer.begin();
            draw.run();
            timer.end();
            engine.fence().await();
            ns[0] = Math.max(1, timer.elapsedNs());
        });
        return ns[0];
    }

    private void resize(int w, int h) {
        int inW = Math.round(w * scale), inH = Math.round(h * scale);
        engine.postAndWait(() -> {
            if (buffers != null) engine.releaseGuidedBuffers(rr, buffers);
            buffers = engine.createGuidedBuffers(inW, inH, w, h);
            engine.useGuidedBuffers(rr, buffers);
        });
        rowNs = new double[inH];
        Arrays.fill(rowNs, -1);
        worstRowNs = 0;
        fresh = true;
    }

    @Override public void close() {
        if (buffers == null) return;
        engine.postAndWait(() -> engine.releaseGuidedBuffers(rr, buffers));
        buffers = null;
    }
}
