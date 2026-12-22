package org.fractalizer.render;

import org.fractalizer.engine.GLSLEngine;
import org.fractalizer.engine.RayReconstruction;
import org.fractalizer.engine.ShaderSwitches;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The viewport's frames made by {@link RayReconstruction}: which scenes it takes, at what
 * size their one sample is drawn, and what ties a frame to the one before (the camera, the
 * jitter, whether the scene is still the same). GL thread only.
 */
final class Reconstruction {

    /** Sizes a sample is drawn at, as fractions of the viewport: a third, half, two thirds. */
    static final float[] SCALES = {1f / 3f, 0.5f, 2f / 3f};
    /** A frame takes the next size up when its sample would cost less than this there... */
    static final double UP_NS = 24e6;
    /** ...and the next one down when it costs more than this. */
    static final double DOWN_NS = 45e6;
    /** Past this at the smallest size, moving is no longer moving: the ordinary preview does it. */
    static final double TOO_HEAVY_NS = 150e6;
    /** A sample whose cost is not known is drawn in this many strips, each waited for, and
     *  given up past this time: the driver resets on a long piece of work. */
    static final int FIRST_STRIPS = 16;
    static final long FIRST_LIMIT_NS = 600_000_000L;
    private static final int JITTERS = 64;

    /** What may change from a frame to the next without the picture being another: the camera,
     *  and what follows from it or is not used here. */
    private static final Set<String> CAMERA = Set.of("camPos", "camPosD", "camQuat", "fov", "tanHalfFov",
            "focalDistance", "aperture", "dofEnabled", "dofSamples", "pixelRadius", "fullResolution");

    private final GLSLEngine engine;
    private final RayReconstruction rr;
    private GLSLEngine.GuidedBuffers buffers;
    private int scale = 0;
    private int frame;
    private long lastFrameNs;
    private boolean fresh = true;                // the history is empty
    private String triedInStrips;                // the scene whose cost only has a bound so far
    // the frame before
    private SceneSnapshot scene;
    private int texturesRevision;
    private double[] camPos;
    private float[] camQuat;
    private float tanHalfFov;

    Reconstruction(GLSLEngine engine, RayReconstruction rr) { this.engine = engine; this.rr = rr; }

    /** Whether this kind of scene can be shown this way: a perspective view of the final
     *  render, not deep precision (its scales are not what the denoiser knows). */
    static boolean takes(SceneSnapshot s) {
        Map<String, Object> u = s.uniforms();
        return is(u, "renderMode", 0) && is(u, "projectionMode", 0) && !is(u, "deepPrecision", 1)
                && u.get("camPosD") instanceof double[] && u.get("camQuat") instanceof float[] && u.get("tanHalfFov") instanceof Float;
    }
    private static boolean is(Map<String, Object> u, String name, int value) {
        Object v = u.get(name);
        return v == null ? value == 0 : v instanceof Integer i && i == value;
    }

    static String costKey(SceneSnapshot s) { return CostModel.keyFor(s) + "#guided"; }

    /** The size for the next frame, -1 when the scene is too heavy to be moved in this way.
     *  @param nsPerPixel what a pixel of it costs, 0 when unknown: the smallest size then */
    static int chooseScale(double nsPerPixel, int viewportW, int viewportH, int current) {
        if (nsPerPixel <= 0) return 0;
        double full = nsPerPixel * viewportW * viewportH;
        int s = Math.max(0, Math.min(SCALES.length - 1, current));
        while (s > 0 && full * SCALES[s] * SCALES[s] > DOWN_NS) s--;
        while (s + 1 < SCALES.length && full * SCALES[s + 1] * SCALES[s + 1] < UP_NS) s++;
        return s == 0 && full * SCALES[0] * SCALES[0] > TOO_HEAVY_NS ? -1 : s;
    }

    /** The uniforms of a guided sample of {@code s}: the full render's, less what must not
     *  come before the denoiser (depth of field) and what counts samples per pixel. */
    static Map<String, Object> uniforms(SceneSnapshot s, int w, int h) {
        Map<String, Object> u = new HashMap<>(s.uniformsFor(h, false));
        u.put("fullResolution", new float[]{w, h});
        u.put("dofEnabled", 0);
        u.put("tiltShiftEnabled", 0);
        u.put("adaptiveSampling", 0);
        u.put(ShaderSwitches.GUIDE_JITTER, new float[]{0f, 0f});
        return u;
    }

    static GLSLEngine.Build prepare(GLSLEngine engine, SceneSnapshot s) {
        return engine.prepareGuided(s.programKey(), s.programSource(), s.programDefines(),
                uniforms(s, s.viewportWidth(), s.viewportHeight()), s.causticPhotonsFor(false, 1f) > 0);
    }

    /** The refinement measured what a pixel of the scene costs now: forget that it was too
     *  heavy when it no longer looks it (the camera went elsewhere). */
    static void reconsider(CostModel costs, SceneSnapshot s) {
        double third = SCALES[0] * SCALES[0] * (double) s.viewportWidth() * s.viewportHeight();
        double full = costs.nsPerPixel(CostModel.keyFor(s), false) * third;
        if (full > 0 && full < 0.7 * TOO_HEAVY_NS && costs.nsPerPixel(costKey(s), true) * third > TOO_HEAVY_NS) costs.forget(costKey(s));
    }

    private static int even(float v) { return Math.max(64, Math.round(v / 2) * 2); }

    /** Draw the next frame of {@code s} and leave it in the engine's accumulation, ready to be
     *  read back. The engine is bound to the scene, at the viewport's size.
     *  @return false when the scene turned out too heavy */
    boolean draw(SceneSnapshot s, CostModel costs) {
        String key = costKey(s);
        int W = s.viewportWidth(), H = s.viewportHeight();
        double perPixel = costs.nsPerPixel(key, true);
        int wanted = chooseScale(perPixel, W, H, scale);
        if (wanted < 0) return false;
        if (buffers == null || wanted != scale || buffers.outWidth != W || buffers.outHeight != H) resize(wanted, W, H);
        int w = buffers.width, h = buffers.height;

        Map<String, Object> u = uniforms(s, w, h);
        double[] pos = (double[]) u.get("camPosD");
        float[] quat = (float[]) u.get("camQuat");
        float tan = (Float) u.get("tanHalfFov");
        int revision = engine.sceneTexturesRevision();
        boolean reset = fresh || revision != texturesRevision || !sameScene(scene, s);
        if (reset) { camPos = pos; camQuat = quat; tanHalfFov = tan; }
        int j = frame % JITTERS + 1;
        float jx = (float) (halton(j, 2) - 0.5), jy = (float) (halton(j, 3) - 0.5);
        u.put(ShaderSwitches.GUIDE_JITTER, new float[]{jx, jy});
        u.put("prevCamQuat", camQuat);
        u.put("prevCamShift", new float[]{(float) (pos[0] - camPos[0]), (float) (pos[1] - camPos[1]), (float) (pos[2] - camPos[2])});
        u.put("prevTanHalfFov", tanHalfFov);

        // The first sample in strips, to know it is safe to draw whole, and no more: a wait
        // after each strip pays the tail of its dearest pixel, and the sum said nothing of a
        // whole sample's cost (352 ms for one of 33 in the Cathedral, taken for too heavy).
        boolean first = perPixel <= 0 && !key.equals(triedInStrips);
        GLSLEngine.GpuTimer timer = engine.timer();
        timer.begin();
        boolean whole = engine.drawGuided(buffers, u, frame, first ? FIRST_STRIPS : 1, FIRST_LIMIT_NS);
        timer.end();
        engine.fence().await();
        if (!whole) { costs.record(key, true, (long) w * h, FIRST_LIMIT_NS); return false; }
        if (first) triedInStrips = key;
        else costs.record(key, true, (long) w * h, timer.elapsedNs());

        long now = System.nanoTime();
        rr.evaluate(jx, jy, reset, reset ? 16.7f : Math.max(1f, Math.min(200f, (now - lastFrameNs) / 1e6f)));
        engine.showGuided(buffers);

        lastFrameNs = now;
        fresh = false; frame++;
        scene = s; texturesRevision = revision;
        camPos = pos; camQuat = quat; tanHalfFov = tan;
        return true;
    }

    private void resize(int wanted, int W, int H) {
        dropBuffers();
        buffers = engine.createGuidedBuffers(even(W * SCALES[wanted]), even(H * SCALES[wanted]), W, H);
        engine.useGuidedBuffers(rr, buffers);
        scale = wanted;
        fresh = true;
    }

    private void dropBuffers() {
        if (buffers == null) return;
        engine.releaseGuidedBuffers(rr, buffers);
        buffers = null;
    }

    void close() { dropBuffers(); }

    String size() { return buffers == null ? "-" : buffers.width + "x" + buffers.height; }

    /** Whether {@code b} is {@code a} seen from elsewhere. */
    static boolean sameScene(SceneSnapshot a, SceneSnapshot b) {
        if (a == b) return true;
        if (a == null || !a.programKey().equals(b.programKey()) || !a.programSource().equals(b.programSource())
                || !a.programDefines().equals(b.programDefines()) || !Arrays.equals(a.materialSSBO(), b.materialSSBO())) return false;
        // the lamp carried by the camera moves with it: its light on the scene is followed frame by frame
        boolean lamp = is(b.uniforms(), "extraLightAttachToCamera", 1);
        if (!lamp && !Arrays.equals(a.lightSSBO(), b.lightSSBO())) return false;
        Set<String> names = new HashSet<>(a.uniforms().keySet());
        names.addAll(b.uniforms().keySet());
        for (String n : names) {
            if (CAMERA.contains(n) || (lamp && LAMP.contains(n))) continue;
            if (!same(a.uniforms().get(n), b.uniforms().get(n))) return false;
        }
        return true;
    }
    private static final List<String> LAMP = List.of("extraLightPos", "extraLightDir");

    private static boolean same(Object a, Object b) {
        if (a instanceof float[] x && b instanceof float[] y) return Arrays.equals(x, y);
        if (a instanceof double[] x && b instanceof double[] y) return Arrays.equals(x, y);
        if (a instanceof int[] x && b instanceof int[] y) return Arrays.equals(x, y);
        return java.util.Objects.equals(a, b);
    }

    static double halton(int i, int base) {
        double f = 1, r = 0;
        while (i > 0) { f /= base; r += f * (i % base); i /= base; }
        return r;
    }
}
