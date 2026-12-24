package org.fractalizer.graph;

import org.fractalizer.graph.HybridNode.DEMode;
import org.fractalizer.graph.HybridNode.Step;
import org.fractalizer.graph.HybridNode.StepType;

import java.util.ArrayList;
import java.util.List;

/**
 * Named chains, ready to load into a {@link HybridNode}.
 *
 * Several entries on the IDEAS.md formula wish-list need no new shader at all — they are
 * sequences of steps that already exist. BoxBulb is a power map with a box fold, Buffalo a
 * power map with absolute-value folds, MarbleMarcher a Menger IFS with a rotation between
 * iterations. Making them selectable turns that part of the roadmap from shader work into
 * a dropdown.
 *
 * The first entries are the controls from {@code test/HybridLab}: they reproduce the
 * stand-alone Mandelbulb, Mandelbox and Bristorbrot exactly (verified on the depth AOV),
 * which makes them the right starting point when building a chain of your own — begin
 * from a shape you recognise, then add a step.
 */
public final class HybridPresets {

    /** previewDist is the camera distance that frames the chain sensibly — these live in
     *  worlds of very different sizes, a Mandelbox being several times a Mandelbulb.
     *  julia is the seed constant, or null for Mandelbrot mode. */
    public record Preset(String name, String description, List<Step> steps,
                         int iterations, float bailout, DEMode deMode, float previewDist,
                         float[] julia) {
        public Preset(String name, String description, List<Step> steps,
                      int iterations, float bailout, DEMode deMode, float previewDist) {
            this(name, description, steps, iterations, bailout, deMode, previewDist, null);
        }
    }

    private HybridPresets() {}

    private static Step bulb(float power) {
        Step s = new Step(StepType.BULB);
        s.setPower(power);
        return s;
    }

    private static Step powered(StepType t, float power) {
        Step s = new Step(t);
        s.setPower(power);
        return s;
    }

    private static Step boxFold(float scale, float minR, float fixedR, float limit) {
        Step s = new Step(StepType.BOX_FOLD);
        s.setScale(scale); s.setMinRadius(minR); s.setFixedRadius(fixedR); s.setFoldLimit(limit);
        return s;
    }

    private static Step amazingSurf(float scale, float minR, float fixedR, float limit) {
        Step s = new Step(StepType.AMAZING_SURF);
        s.setScale(scale); s.setMinRadius(minR); s.setFixedRadius(fixedR); s.setFoldLimit(limit);
        return s;
    }

    private static Step sphereFold(float minR, float fixedR) {
        Step s = new Step(StepType.SPHERE_FOLD);
        s.setMinRadius(minR); s.setFixedRadius(fixedR);
        return s;
    }

    private static Step folded(StepType t, float scale, float ox, float oy, float oz) {
        Step s = new Step(t);
        s.setScale(scale); s.setOffsetX(ox); s.setOffsetY(oy); s.setOffsetZ(oz);
        return s;
    }

    private static Step rotate(float rx, float ry, float rz) {
        Step s = new Step(StepType.ROTATE);
        s.setRotX(rx); s.setRotY(ry); s.setRotZ(rz);
        return s;
    }

    private static Step rotateIter(float rx, float ry, float rz) {
        Step s = new Step(StepType.ROTATE_ITER);
        s.setRotX(rx); s.setRotY(ry); s.setRotZ(rz);
        return s;
    }

    private static Step twist(int axis, float degPerUnit) {
        Step s = new Step(StepType.TWIST);
        s.setAxis(axis); s.setRotX(degPerUnit);
        return s;
    }

    private static Step kaleido(int axis, int count) {
        Step s = new Step(StepType.ROTATIONAL_FOLD);
        s.setAxis(axis); s.setCount(count);
        return s;
    }

    private static Step planeFold(float nx, float ny, float nz, float dist) {
        Step s = new Step(StepType.PLANE_FOLD);
        s.setOffsetX(nx); s.setOffsetY(ny); s.setOffsetZ(nz); s.setDist(dist);
        return s;
    }

    private static Step kleinian(float cx, float cy, float cz, float size) {
        Step s = new Step(StepType.KLEINIAN_FOLD);
        s.setOffsetX(cx); s.setOffsetY(cy); s.setOffsetZ(cz); s.setRadius(size);
        return s;
    }

    private static Step kali(float cx, float cy, float cz, float radius) {
        Step s = new Step(StepType.KALI_FOLD);
        s.setOffsetX(cx); s.setOffsetY(cy); s.setOffsetZ(cz); s.setRadius(radius);
        return s;
    }

    private static Step invert(float radius) {
        Step s = new Step(StepType.SPHERE_INVERT);
        s.setRadius(radius);
        return s;
    }

    private static Step plain(StepType t) { return new Step(t); }

    /** A step that is a ball somewhere: a mirror, an inversion, a solid. */
    private static Step ballAt(StepType t, float x, float y, float z, float radius) {
        Step s = new Step(t);
        s.setOffsetX(x); s.setOffsetY(y); s.setOffsetZ(z); s.setRadius(radius);
        return s;
    }

    /** symmetry 3 to 6; joints 0, 1, 2 = 4, 6, 12 beams at a joint. */
    private static Step honeycomb(float symmetry, int joints, float beam, float joint) {
        Step s = new Step(StepType.HONEYCOMB);
        s.setPower(symmetry); s.setAxis(joints); s.setMinRadius(beam); s.setFixedRadius(joint);
        return s;
    }

    private static Step kleinGroup(float a, float lean, float x, float z) {
        Step s = new Step(StepType.KLEIN_GROUP);
        s.setScale(a); s.setDist(lean); s.setOffsetX(x); s.setOffsetZ(z);
        return s;
    }

    private static Step pipe(float x, float y, float z, float radius) {
        Step s = new Step(StepType.SHAPE_PIPE);
        s.setOffsetX(x); s.setOffsetY(y); s.setOffsetZ(z); s.setMinRadius(radius);
        return s;
    }

    private static Step box(float x, float y, float z, float rounding) {
        Step s = new Step(StepType.SHAPE_BOX);
        s.setOffsetX(x); s.setOffsetY(y); s.setOffsetZ(z); s.setMinRadius(rounding);
        return s;
    }

    private static Step shells(float radius, float ratio) {
        Step s = new Step(StepType.SHELL_FOLD);
        s.setRadius(radius); s.setScale(ratio);
        return s;
    }

    private static Step tiles(float x, float y, float z) {
        Step s = new Step(StepType.TILE_FOLD);
        s.setOffsetX(x); s.setOffsetY(y); s.setOffsetZ(z);
        return s;
    }

    private static Step smoothFold(float limit) {
        Step s = new Step(StepType.SMOOTH_FOLD);
        s.setFoldLimit(limit);
        return s;
    }

    /** Whorls of branches, each the whole shape: how many, their size, the ratio from a whorl to
     *  the next, their lean; then the twist and the curl of the stem, and its thickness. */
    private static Step branches(int count, float size, float spacing, float lean, float twist, float curl, float thickness) {
        Step s = new Step(StepType.BRANCHES);
        s.setCount(count); s.setScale(size); s.setFoldLimit(spacing); s.setRotZ(lean);
        s.setRotY(twist); s.setRotX(curl); s.setMinRadius(thickness);
        return s;
    }

    /** On the first pass only. */
    private static Step once(Step s) { return gated(s, 0, 1, 1); }

    /** On every pass, for a step that comes gated. */
    private static Step always(Step s) { return gated(s, 0, HybridNode.ITER_ALL, 1); }

    /** Restrict a step to iterations [from, to) taking every n-th. */
    private static Step gated(Step s, int from, int to, int every) {
        s.setIterStart(from); s.setIterEnd(to); s.setIterEvery(every);
        return s;
    }

    private static float[] julia(float x, float y, float z) { return new float[]{x, y, z}; }

    /** Every preset here has been rendered and checked; none is theoretical. */
    public static List<Preset> all() {
        List<Preset> p = new ArrayList<>();

        // --- Controls: chains that reproduce a stand-alone formula exactly ---

        p.add(new Preset("Mandelbulb (control)",
                "Reproduces the stand-alone Mandelbulb exactly. A known starting point.",
                List.of(bulb(8f), plain(StepType.ADD_C)), 15, 2f, DEMode.LOG, 3f));

        p.add(new Preset("Mandelbox (control)",
                "Reproduces the stand-alone Mandelbox exactly.",
                List.of(boxFold(2f, 0.25f, 1f, 1f), plain(StepType.ADD_C)), 15, 1000f, DEMode.LINEAR, 12f));

        p.add(new Preset("Bristorbrot (control)",
                "Reproduces the stand-alone Bristorbrot exactly.",
                List.of(plain(StepType.BRISTOR), plain(StepType.ADD_C)), 15, 4f, DEMode.LOG, 3f));

        // --- Classic hybrids from the IDEAS.md wish-list ---

        p.add(new Preset("BoxBulb",
                "IDEAS #14. A box fold nested inside a power map at every scale.",
                List.of(bulb(8f), boxFold(1.2f, 0.5f, 1f, 1f), plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Buffalo",
                "IDEAS #14. Power map with absolute-value folds; plate-like surfaces.",
                List.of(bulb(8f), plain(StepType.ABS_FOLD), plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("MarbleMarcher",
                "IDEAS #14. Menger IFS with a rotation between iterations.",
                List.of(folded(StepType.MENGER_FOLD, 2f, 1f, 1f, 1f), rotate(18f, 27f, 0f)),
                14, 1000f, DEMode.LINEAR, 4f));

        p.add(new Preset("BoxBulb, rotated",
                "A rotation between the two maps breaks the symmetry the pair would keep.",
                List.of(bulb(6f), rotate(24f, 37f, 0f), boxFold(1.3f, 0.5f, 1f, 1f),
                        plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Bulb + inversion",
                "Sphere inversion folded into the orbit; broad sweeping shells.",
                List.of(bulb(8f), invert(1.1f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Bulb + Menger",
                "Cubic sorting fold inside a power map; cut-outs on a rounded body.",
                List.of(bulb(4f), folded(StepType.MENGER_FOLD, 2f, 1f, 1f, 1f), plain(StepType.ADD_C)),
                10, 8f, DEMode.LOG, 3.5f));

        p.add(new Preset("Tetra, rotated",
                "Rotated tetrahedral fold — a KIFS the graph cannot build from CSG.",
                List.of(folded(StepType.SIERPINSKI_FOLD, 2f, 1f, 1f, 1f), rotate(12f, 0f, 18f)),
                14, 1000f, DEMode.LINEAR, 4f));

        // --- The Mandelbulb3D / Mandelbulber catalogue, as chains ---

        p.add(new Preset("Amazing Surf",
                "Kali's Amazing Surf: the Mandelbox step with no fold on Z, negative scale. A plate of shelves.",
                List.of(amazingSurf(-1.5f, 0.5f, 1f, 1f), plain(StepType.ADD_C)),
                15, 1000f, DEMode.LINEAR, 7f));

        Step aboxFlat = new Step(StepType.ABOX_MOD);
        aboxFlat.setScale(2f); aboxFlat.setMinRadius(0.25f); aboxFlat.setFixedRadius(1f);
        aboxFlat.setOffsetX(1f); aboxFlat.setOffsetY(1f); aboxFlat.setOffsetZ(0.5f);
        p.add(new Preset("ABox Mod, flattened",
                "Mandelbox with a shorter fold limit on Z: the box squashed along one axis.",
                List.of(aboxFlat, plain(StepType.ADD_C)), 15, 1000f, DEMode.LINEAR, 18f));

        p.add(new Preset("Drifting bulb",
                "A slight contraction and shift after every power map pulls the bulb off centre.",
                List.of(bulb(8f), folded(StepType.SCALE, 0.9f, 0.15f, 0f, 0f), plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Benesi Pine Tree",
                "Benesi's T1 fold followed by his quadratic mag transform.",
                List.of(folded(StepType.BENESI_FOLD, 2f, 2f, 0f, 0f), plain(StepType.BENESI_MAG),
                        plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 4f));

        p.add(new Preset("Benesi Mag bulb",
                "The mag transform alone: a power-2 bulb in Benesi's convention.",
                List.of(plain(StepType.BENESI_MAG), plain(StepType.ADD_C)), 15, 4f, DEMode.LOG, 3f));

        p.add(new Preset("Cosine bulb",
                "The power map in Nylander's cosine convention — same power, another bulb.",
                List.of(powered(StepType.BULB_COSINE, 8f), plain(StepType.ADD_C)), 15, 2f, DEMode.LOG, 3f));

        p.add(new Preset("Quaternion Julia",
                "z^2 + c on the quaternion slice; the Tetrabrot's 3D section in Julia mode.",
                List.of(plain(StepType.QUAT_SQUARE), plain(StepType.ADD_C)),
                15, 4f, DEMode.LOG, 3f, julia(-0.2f, 0.6f, 0.2f)));

        p.add(new Preset("Riemann Sphere",
                "msltoe's Riemann sphere: a sine tiling seen through stereographic projection.",
                List.of(powered(StepType.RIEMANN, 2f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 4.5f));

        p.add(new Preset("Kali bulb",
                "The Kaliset step (abs, invert, subtract c) inside a power map: a coral ball.",
                List.of(bulb(8f), kali(0.5f, 0.5f, 0.5f, 1f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Kali shell",
                "The Kaliset step with a seed, escape-time: a smooth ribbed shell.",
                List.of(kali(0.5f, 0.5f, 0.5f, 1f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Pseudo-Kleinian",
                "Knighty's pseudo-Kleinian: per-axis box fold, interior inversion, plane-trap estimator.",
                List.of(kleinian(1f, 1f, 1.3f, 1f), plain(StepType.ADD_C)),
                7, 1000f, DEMode.PLANE, 1.2f, julia(-0.62f, -0.015f, -0.025f)));

        p.add(new Preset("Octa KIFS",
                "Octahedral fold IFS.",
                List.of(folded(StepType.OCTA_FOLD, 2f, 1f, 0f, 0f)), 14, 1000f, DEMode.LINEAR, 2.5f));

        p.add(new Preset("Icosa KIFS",
                "Icosahedral fold IFS, golden-ratio planes; the offset points at a vertex.",
                List.of(folded(StepType.ICOSA_FOLD, 2f, 0f, 0.5257f, 0.8507f)), 14, 1000f, DEMode.LINEAR, 2.5f));

        // --- Steps that only exist inside a loop ---

        p.add(new Preset("Kaleido bulb",
                "A 6-fold kaleidoscope around Z before every power map.",
                List.of(kaleido(2, 6), bulb(4f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Spiral bulb",
                "The n-th iteration is turned n times further: a rotation that grows with depth.",
                List.of(bulb(8f), rotateIter(0f, 0f, 20f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        Step morphPower = powered(StepType.COMPLEX_POWER, 2f);
        morphPower.setAxis(1);
        p.add(new Preset("JuliaMorph",
                "IDEAS #14. A 2D Julia set in the ZX plane, twisted along Y inside the loop, so every slice differs.",
                List.of(morphPower, twist(1, 60f), plain(StepType.ADD_C)),
                15, 3f, DEMode.LOG, 7f, julia(-0.4f, 0.6f, 0f)));

        p.add(new Preset("Plane-folded bulb",
                "One reflection plane inside the power map.",
                List.of(bulb(8f), planeFold(1f, 1f, 0f, 0.3f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Sphere-folded bulb",
                "The Mandelbox sphere fold alone, inside a power map.",
                List.of(bulb(8f), sphereFold(0.5f, 1f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        p.add(new Preset("Bristor box",
                "Bristorbrot square with a plain box fold.",
                List.of(plain(StepType.BRISTOR), plain(StepType.BOX_FOLD_ONLY), plain(StepType.ADD_C)),
                12, 4f, DEMode.LOG, 6f));

        // --- Iteration-gated chains: formula A on some passes, formula B on the others ---

        p.add(new Preset("Box / bulb, alternating",
                "Box fold on even iterations, power map on odd ones — the Mandelbulber-style interleave.",
                List.of(gated(plain(StepType.BOX_FOLD_ONLY), 0, HybridNode.ITER_ALL, 2),
                        gated(bulb(8f), 1, HybridNode.ITER_ALL, 2), plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 1.6f));

        p.add(new Preset("Bulb, boxed early",
                "Power map on every pass, box fold only on the first three: coarse box, fine bulb.",
                List.of(bulb(8f), gated(plain(StepType.BOX_FOLD_ONLY), 0, 3, 1), plain(StepType.ADD_C)),
                12, 8f, DEMode.LOG, 3f));

        // --- Solids added inside the loop: mirrors do the repeating, the solids are the shape ---

        // A turn of the fourth dimension, seen after projection, is an inversion of radius
        // sqrt(1 + |c|^2) around c: this one brings a cell of the polytope to the centre.
        p.add(new Preset("120-cell",
                "The solid of four dimensions made of 120 dodecahedra, projected into ours.",
                List.of(ballAt(StepType.INVERT_AT, -0.11345f, -0.11345f, -0.11345f, 1.01912f), honeycomb(5f, 0, 0.11f, 0.2f)),
                34, 1000f, DEMode.SHAPES, 14.5f));

        p.add(new Preset("600-cell",
                "Its dual: 600 tetrahedra, twelve edges at every corner, all of them circles.",
                List.of(ballAt(StepType.INVERT_AT, 0.12f, 0.07f, 0.1f, 1.0145f), honeycomb(3f, 2, 0.05f, 0.14f)),
                30, 1000f, DEMode.SHAPES, 19f));

        p.add(new Preset("Hyperbolic honeycomb",
                "Dodecahedra that fill hyperbolic space, the first shells of an endless lattice.",
                List.of(honeycomb(5f, 1, 0.2f, 0.42f)), 4, 1000f, DEMode.SHAPES, 2.7f));

        p.add(new Preset("Twisted molecule",
                "Three shells of the hyperbolic honeycomb, twisted before they are built.",
                List.of(once(twist(1, 60f)), honeycomb(5f, 1, 0.26f, 0.5f)), 3, 1000f, DEMode.SHAPES, 2.7f));

        p.add(new Preset("Kleinian spirals",
                "Limit set of a two-generator Kleinian group, wrapped into a ball by an inversion.",
                List.of(once(folded(StepType.SCALE, 1f, 0f, 0.95f, 0f)), ballAt(StepType.INVERT_AT, 0f, 0.95f, 0f, 1f),
                        kleinGroup(1.87f, 0.19f, 1f, 0.7f)),
                24, 1000f, DEMode.SHAPES, 10f));

        p.add(new Preset("Spore",
                "Four spherical mirrors around a ball, reflected in each other without end.",
                List.of(folded(StepType.SIERPINSKI_FOLD, 1f, 0f, 0f, 0f), ballAt(StepType.MIRROR_BALL, 1f, 1f, 1f, 1.633f),
                        ballAt(StepType.SHAPE_BALL, 0f, 0f, 0f, 0.3f)),
                12, 1000f, DEMode.SHAPES, 2.1f));

        p.add(new Preset("Sphere packing",
                "Twelve mirrors on the corners of an icosahedron: balls that fill the space between balls.",
                List.of(folded(StepType.ICOSA_FOLD, 1f, 0f, 0f, 0f), ballAt(StepType.MIRROR_BALL, 0f, 0.8507f, 0.5257f, 0.5257f),
                        ballAt(StepType.MIRROR_BALL, 0.5257f, 0f, 0.8507f, 0.5257f), ballAt(StepType.SHAPE_BALL, 0f, 0f, 0f, 0.4743f)),
                8, 1000f, DEMode.SHAPES, 2.4f));

        p.add(new Preset("Carved Menger",
                "Menger folds that carry a ball, with a spherical mirror on the corner: a sponge someone sculpted.",
                List.of(folded(StepType.MENGER_FOLD, 3f, 1f, 1f, 1f), ballAt(StepType.SHAPE_BALL, 0f, 0f, 0f, 0.62f),
                        ballAt(StepType.MIRROR_BALL, 1.4f, 1.4f, 1.4f, 1.1f)),
                7, 1000f, DEMode.SHAPES, 3.6f));

        p.add(new Preset("Endless vault",
                "A lattice of mirrors and an inversion, repeated, and the whole of it wrapped into a ball.",
                List.of(ballAt(StepType.INVERT_AT, 0f, 1f, 0f, 1f), tiles(1f, 1f, 1f),
                        always(ballAt(StepType.INVERT_AT, 0f, 0f, 0f, 1.15f)), pipe(0f, 1f, 0f, 0.05f)),
                9, 1000f, DEMode.SHAPES, 3.6f));

        p.add(new Preset("Nested shells",
                "Shells within shells, each holding the same honeycomb a size larger.",
                List.of(once(shells(0.3f, 2.2f)), honeycomb(5f, 1, 0.14f, 0.3f)), 6, 1000f, DEMode.SHAPES, 3f));

        p.add(new Preset("Cube crystals",
                "Six mirrors around a cube: every reflection bends it a little more.",
                List.of(folded(StepType.OCTA_FOLD, 1f, 0f, 0f, 0f), ballAt(StepType.MIRROR_BALL, 1f, 0f, 0f, 0.7071f),
                        box(0.2f, 0.2f, 0.2f, 0.02f)),
                9, 1000f, DEMode.SHAPES, 2.1f));

        p.add(new Preset("Cubes on cubes",
                "A cube with eight smaller ones around it, turned a little, and so on: four passes, a heap of blocks.",
                List.of(plain(StepType.ABS_FOLD), folded(StepType.SCALE, 2f, -1f, -1f, -1f), rotate(10f, 15f, 0f),
                        box(0.5f, 0.5f, 0.5f, 0.03f)),
                4, 1000f, DEMode.SHAPES, 7f));

        p.add(new Preset("Mandelbox pipes",
                "The Mandelbox loop with a pipe laid at every pass, instead of its own surface.",
                List.of(boxFold(2f, 0.5f, 1f, 1f), pipe(1f, 1f, 0f, 0.12f), plain(StepType.ADD_C)),
                9, 1000f, DEMode.SHAPES, 23f));

        p.add(new Preset("Smooth Mandelbox",
                "The Mandelbox with its corner rounded: the box fold has no edge any more.",
                List.of(smoothFold(1f), sphereFold(0.5f, 1f), folded(StepType.SCALE, 2f, 0f, 0f, 0f), plain(StepType.ADD_C)),
                14, 1000f, DEMode.LINEAR, 20f));

        p.add(new Preset("Smooth-folded bulb",
                "BoxBulb without the cuts: a rounded box fold inside a power map.",
                List.of(bulb(8f), smoothFold(1f), plain(StepType.ADD_C)), 12, 8f, DEMode.LOG, 3f));

        // --- Branches: one step, from a fir to an ammonite, by its curl ---

        p.add(new Preset("Fir of firs",
                "Whorls of six branches, every branch a whole fir. The Branches step as it comes.",
                List.of(branches(6, 0.4f, 0.78f, 75f, 30f, 0f, 0.05f)), 5, 1000f, DEMode.SHAPES, 3.2f));

        p.add(new Preset("Fern",
                "Branches in pairs on a stem that curls a little: a frond made of fronds.",
                List.of(branches(2, 0.42f, 0.84f, 62f, 0f, 9f, 0.03f)), 5, 1000f, DEMode.SHAPES, 3.4f));

        p.add(new Preset("Ammonite",
                "The stem wound into a spiral, each branch another ammonite.",
                List.of(once(rotate(0f, 90f, 0f)), once(folded(StepType.SCALE, 1f, 0f, 0f, -0.7f)),
                        branches(2, 0.3f, 0.94f, 90f, 0f, 17f, 0.3f)), 4, 1000f, DEMode.SHAPES, 6.4f));

        p.add(new Preset("Spiral garland",
                "One branch to a whorl on a wound stem: spirals that carry spirals.",
                List.of(once(rotate(0f, 90f, 0f)), once(folded(StepType.SCALE, 1f, 0f, 0f, -0.7f)),
                        branches(1, 0.5f, 0.88f, 100f, 0f, 26f, 0.1f)), 4, 1000f, DEMode.SHAPES, 6.8f));

        p.add(new Preset("Snow crystal",
                "Six arms of branches in pairs, by a kaleidoscope on the first pass.",
                List.of(once(kaleido(2, 6)), once(rotate(0f, 0f, -90f)), once(folded(StepType.SCALE, 1f, 0f, -1f, 0f)),
                        branches(2, 0.45f, 0.72f, 60f, 0f, 0f, 0.06f)), 5, 1000f, DEMode.SHAPES, 6.4f));

        p.add(new Preset("Coral star",
                "Twelve firs from one centre, by the mirrors of an icosahedron on the first pass.",
                List.of(once(folded(StepType.ICOSA_FOLD, 1f, 0f, 0f, 0f)), once(planeFold(-0.5f, 0.809017f, -0.309017f, 0f)),
                        once(rotate(31.717f, 0f, 0f)), once(folded(StepType.SCALE, 1f, 0f, -1.1f, 0f)),
                        branches(5, 0.42f, 0.72f, 60f, 36f, 0f, 0.05f)), 5, 1000f, DEMode.SHAPES, 5.6f));

        return p;
    }

    /** File-safe identifier of a preset: "Bulb + inversion" -> "Bulb_inversion". Names the
     *  thumbnail in the resources and the HybridLab output. */
    public static String key(Preset p) {
        return p.name().replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** Camera that frames a chain the way its thumbnail was rendered: previewDist along one
     *  fixed direction, looking at the origin. */
    public static float[] previewEye(Preset p) {
        float d = p.previewDist();
        return new float[]{d * 0.42f, d * 0.30f, -d * 0.85f};
    }

    /** A fresh scene whose node graph is this chain, camera at {@link #previewEye}, in the
     *  showcase look: what the browser loads and what its thumbnail was rendered from. */
    public static org.fractalizer.fractals.NodeGraphParams toFreshParams(Preset p) {
        org.fractalizer.fractals.NodeGraphParams ngp = new org.fractalizer.fractals.NodeGraphParams();
        HybridNode node = new HybridNode();
        apply(node, p);
        GraphNodeNamer.ensureAllNamed(node);
        ngp.setGraphRoot(node);
        ngp.markDirty();
        showcaseLook(ngp);
        float[] eye = previewEye(p);
        ngp.getCamera().setPosition(eye[0], eye[1], eye[2]);
        float[] q = org.fractalizer.test.CameraUtils.lookAt(eye, new float[]{0, 0, 0});
        ngp.getCamera().setQuaternion(q[0], q[1], q[2], q[3]);
        ngp.setFovDegrees(50f);
        return ngp;
    }

    /** The five-stop gradient the shipped HYBRID_*.frac presets use. */
    private static final float[][] SPECTRUM = {
        {0.00f, 0.08f, 0.12f, 0.47f}, {0.25f, 0.08f, 0.67f, 0.75f},
        {0.50f, 0.94f, 0.78f, 0.24f}, {0.75f, 0.86f, 0.24f, 0.24f}, {1.00f, 0.59f, 0.16f, 0.67f}};

    /**
     * Colour and light for a chain that has none of its own. On the default parameters
     * a chain is near-monochrome: coloring mode 0 walks one hue, and a chain carries no
     * formula-specific orbit traps to spread it (see docs/NODE_GRAPH.md, "Colouring is
     * weaker than a stand-alone formula"). This is the look PresetForge gives the shipped
     * HYBRID_*.frac presets — a scale-invariant coloring mode, a five-stop gradient, a
     * soft rim, a space sky with its own nebula tint — minus path tracing, so it stays
     * interactive and the thumbnails render in milliseconds.
     */
    public static void showcaseLook(org.fractalizer.fractals.AbstractFractalParams params) {
        java.util.List<org.fractalizer.fractals.GradientPalette.ColorStop> stops = new java.util.ArrayList<>();
        for (float[] s : SPECTRUM) {
            stops.add(new org.fractalizer.fractals.GradientPalette.ColorStop(s[0], javafx.scene.paint.Color.color(s[1], s[2], s[3])));
        }
        params.setCustomGradient(new org.fractalizer.fractals.GradientPalette(stops));
        params.setColoringMode(10);
        params.setColorStrength(1.0f);
        params.setPaletteOffset(0.05f);
        params.setRimIntensity(0.03f);
        params.setSkyType(1);
        params.setNebulaColor(0.16f, 0.20f, 0.72f);
        params.setNebulaTint(1.0f);
        params.setLightDirection(2f, 3f, -2f);
        params.setLightIntensity(1.3f);
        params.setAmbientColor(0.10f, 0.13f, 0.20f);
        params.setAmbientIntensity(0.33f);
        params.setMetalness(0.35f);
        params.setRoughness(0.35f);
        params.setPathTracingEnabled(false);
    }

    /** Overwrite a node's chain in place, so the node keeps its identity in the graph. */
    public static void apply(HybridNode node, Preset preset) {
        node.getSteps().clear();
        for (Step s : preset.steps()) node.getSteps().add(s.copy());
        node.setMaxIterations(preset.iterations());
        node.setBailout(preset.bailout());
        node.setDeMode(preset.deMode());
        float[] j = preset.julia();
        node.setJuliaCx(j == null ? 0f : j[0]);
        node.setJuliaCy(j == null ? 0f : j[1]);
        node.setJuliaCz(j == null ? 0f : j[2]);
    }
}
