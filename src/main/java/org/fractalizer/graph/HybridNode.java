package org.fractalizer.graph;

import org.fractalizer.fractals.AnimatableParameter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Leaf node that chains several formulas <em>inside</em> one iteration loop.
 *
 * This is a different operation from anything {@link CSGNode} can express. A CSG node
 * combines two distance fields that were each produced by a complete, independent DE
 * evaluation: union, intersection, subtraction and morph are all pointwise functions
 * of the two finished distances. A hybrid instead composes the <em>maps</em>: the
 * orbit of a point is taken under g(f(z)) rather than under f and g separately, so
 * the escape set it produces is generally not any pointwise function of the two
 * original shapes. Folding a box inside a spherical power map at every scale is not
 * something a union of a Mandelbox and a Mandelbulb can reach, because in the union
 * each shape keeps its own self-similarity all the way down.
 *
 * Steps are applied in order, once per iteration, and the sequence repeats. Every step
 * carries its own derivative update so the result stays a usable distance estimator.
 * A step can also be restricted to a range of iterations, or to every n-th one, which
 * is how the classic "formula A for three iterations, then formula B" hybrids of
 * Mandelbulber and Mandelbulb3D are written here.
 */
public class HybridNode extends GraphNode {

    /** Which kind of map a step is. Used to group the step menu and the documentation. */
    public enum Family {
        POWER("Power maps"),       // escape-time maps: z -> z^p and relatives
        FOLD("Folds"),             // piecewise isometries and IFS contractions
        TRANSFORM("Transforms"),   // rigid or near-rigid motions between steps
        SHAPE("Shapes in the loop"), // a solid added at every pass, seen through the maps before it
        SEED("Seed");              // z += c

        private final String displayName;
        Family(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
    }

    /** One map in the chain. Each knows how it scales the running derivative. */
    public enum StepType {
        // --- Power maps (escape-time; pair them with Add Seed and the log estimator) ---
        BULB(Family.POWER, "Bulb Power",
                "Spherical power map z -> z^p, the Mandelbulb step (sine convention)."),
        BULB_COSINE(Family.POWER, "Bulb (cosine)",
                "Nylander's cosine convention of the power map; a different bulb from the same power."),
        QUAT_SQUARE(Family.POWER, "Quaternion Square",
                "z^2 on the w = 0 slice of the quaternions; also the 3D slice of the Tetrabrot."),
        BRISTOR(Family.POWER, "Bristorbrot",
                "The Bristorbrot square: (x^2-y^2-z^2, 2xy, -2xz)."),
        BENESI_MAG(Family.POWER, "Benesi Mag",
                "Benesi's quadratic 'mag transform', the square behind the Pine Tree."),
        RIEMANN(Family.POWER, "Riemann Sphere",
                "Stereographic projection, a sine tiling in the plane, back to the sphere; radial power."),
        COMPLEX_POWER(Family.POWER, "Complex Power",
                "z^p in the plane perpendicular to the axis; the axis passes through. Stack it with a twist for JuliaMorph."),

        // --- Folds ---
        BOX_FOLD(Family.FOLD, "Box Fold",
                "The full Mandelbox step: box fold, sphere fold, then scale."),
        BOX_FOLD_ONLY(Family.FOLD, "Box Fold only",
                "Just the box fold, clamp(z)*2 - z, with no sphere fold or scale."),
        SPHERE_FOLD(Family.FOLD, "Sphere Fold",
                "Just the Mandelbox sphere fold between a minimum and a fixed radius."),
        AMAZING_SURF(Family.FOLD, "Amazing Surf",
                "Kali's Amazing Surf: box fold on X and Y only, sphere fold, scale. Sheets and shelves."),
        ABOX_MOD(Family.FOLD, "ABox Mod",
                "Mandelbox with a different fold limit per axis (the offset vector), sphere fold, scale."),
        KLEINIAN_FOLD(Family.FOLD, "Pseudo-Kleinian Fold",
                "Box fold with per-axis limits, then the interior inversion k = max(size / r^2, 1)."),
        MENGER_FOLD(Family.FOLD, "Menger Fold",
                "abs, sort the axes, scale and offset: the Menger sponge step."),
        SIERPINSKI_FOLD(Family.FOLD, "Tetra Fold",
                "Tetrahedral fold across three planes, then scale and offset."),
        OCTA_FOLD(Family.FOLD, "Octa Fold",
                "Octahedral fold across four planes, then scale and offset."),
        ICOSA_FOLD(Family.FOLD, "Icosa Fold",
                "Icosahedral fold (golden-ratio planes), then scale and offset."),
        ABS_FOLD(Family.FOLD, "Abs Fold",
                "Mirror into the positive octant around an offset: abs(z + o) - o."),
        PLANE_FOLD(Family.FOLD, "Plane Fold",
                "Reflect what lies below one plane (normal = offset vector, at a distance) to above it."),
        ROTATIONAL_FOLD(Family.FOLD, "Kaleido Fold",
                "N-fold kaleidoscope around one axis: the angle is folded into a wedge."),
        BENESI_FOLD(Family.FOLD, "Benesi Fold",
                "Benesi T1: abs in the frame whose axis is the body diagonal, scale, offset."),
        KALI_FOLD(Family.FOLD, "Kaliset",
                "abs(z) / r^2 - c: the Kaliset step, an inversion of the positive octant."),
        SPHERE_INVERT(Family.FOLD, "Sphere Invert",
                "Inversion in a sphere of the given radius."),
        HONEYCOMB(Family.FOLD, "Honeycomb",
                "Mirrors of a regular honeycomb of curved space: a 4D polytope (120-cell...) or an endless hyperbolic lattice, by the symmetry. Draws its own beams and joints."),
        KLEIN_GROUP(Family.FOLD, "Klein Group",
                "Limit set of a two-generator Kleinian group (Grandma's recipe): beads on beads, spirals. Draws its own solid."),
        MIRROR_BALL(Family.FOLD, "Mirror Ball",
                "A spherical mirror placed anywhere: what lies behind it is reflected in front. With a Tetra, Octa or Icosa Fold it packs spheres."),
        SHELL_FOLD(Family.FOLD, "Shell Fold",
                "Concentric spherical mirrors, each a ratio larger than the last: the shape repeats inwards and outwards without end."),
        TILE_FOLD(Family.FOLD, "Tile Fold",
                "An endless lattice of plane mirrors, one spacing per axis (0 = that axis is left alone)."),
        SMOOTH_FOLD(Family.FOLD, "Smooth Fold",
                "A box fold with a rounded corner: straight in the middle, folded back outside, no edge between."),

        BRANCHES(Family.FOLD, "Branches",
                "A stem that shrinks towards its tip, with whorls of branches, each one the whole shape again: firs, corals; with a curl, ferns, horns, spirals. Draws its own stem; what the other steps make hangs on every branch."),

        // --- Transforms ---
        ROTATE(Family.TRANSFORM, "Rotate",
                "Rigid rotation between steps."),
        ROTATE_ITER(Family.TRANSFORM, "Rotate per Iteration",
                "Rotation whose angle grows with the iteration index: the n-th pass turns n times as far."),
        TWIST(Family.TRANSFORM, "Twist",
                "Rotate around an axis by an angle proportional to the height along it."),
        SCALE(Family.TRANSFORM, "Scale + Offset",
                "Similarity: z * s + offset."),
        INVERT_AT(Family.TRANSFORM, "Invert Around",
                "Inversion in a sphere placed anywhere. On the first pass only, it wraps an endless world into a ball."),

        // --- Shapes: a solid added to the set at every pass, distance divided by the stretch so far ---
        SHAPE_BALL(Family.SHAPE, "Ball",
                "A ball at the offset, repeated by every map before it."),
        SHAPE_PIPE(Family.SHAPE, "Pipe",
                "A pipe through the origin along the direction vector, repeated by every map before it."),
        SHAPE_BOX(Family.SHAPE, "Box",
                "A rounded box of the given half sizes, repeated by every map before it."),

        // --- Seed ---
        ADD_C(Family.SEED, "Add Seed",
                "z += c, the term that makes it Mandelbrot or Julia.");

        private final Family family;
        private final String displayName;
        private final String hint;

        StepType(Family family, String displayName, String hint) {
            this.family = family;
            this.displayName = displayName;
            this.hint = hint;
        }

        public Family getFamily() { return family; }
        /** True when the step adds a solid of its own to the set, whatever the estimator. */
        public boolean addsShape() { return family == Family.SHAPE || this == HONEYCOMB || this == KLEIN_GROUP || this == BRANCHES; }
        public String getDisplayName() { return displayName; }
        /** One line on what the step does and which of its parameters matter. */
        public String getHint() { return hint; }
    }

    /** Distance estimator used once the orbit escapes. */
    public enum DEMode {
        LOG("Escape-time (log)"),   // 0.5 * log(r) * r / dr — power maps
        LINEAR("Linear (IFS)"),     // r / |dr| — folds and similarities
        PLANE("Plane trap (Kleinian)"), // 0.5 * |z.z + 0.1| / |dr| — Knighty's pseudo-Kleinian estimator
        SHAPES("Shapes in the loop");   // the nearest of the solids the steps themselves add

        private final String displayName;
        DEMode(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
    }

    /** Iterations are 0-based; a step runs when {@code start <= i < end} and
     *  {@code (i - start) % every == 0}. These are the defaults: every iteration. */
    public static final int ITER_ALL = 64;

    /** A single step and its parameters. Unused fields are simply ignored per type. */
    public static class Step {
        private StepType type;
        private float power = 8f;          // BULB, BULB_COSINE, RIEMANN, COMPLEX_POWER
        private float scale = 2f;          // BOX_FOLD family, MENGER/TETRA/OCTA/ICOSA/BENESI, SCALE, RIEMANN (plane frequency)
        private float minRadius = 0.25f;   // sphere fold inner radius
        private float fixedRadius = 1f;    // sphere fold outer radius
        private float foldLimit = 1f;      // box fold limit (scalar)
        private float offsetX = 1f, offsetY = 1f, offsetZ = 1f;   // fold / scale offset, per-axis limits, plane normal, Kali c
        private float rotX = 0f, rotY = 0f, rotZ = 0f;            // ROTATE, ROTATE_ITER (per iteration), TWIST (rotX per unit), degrees
        private float radius = 1f;         // SPHERE_INVERT, KALI_FOLD, KLEINIAN_FOLD (size)
        private float dist = 0f;           // PLANE_FOLD distance of the plane from the origin
        private int axis = 2;              // ROTATIONAL_FOLD, TWIST: 0 = X, 1 = Y, 2 = Z
        private int count = 5;             // ROTATIONAL_FOLD symmetry order
        private int iterStart = 0;         // gating: first iteration the step runs on
        private int iterEnd = ITER_ALL;    // gating: exclusive end
        private int iterEvery = 1;         // gating: run every n-th iteration from iterStart

        public Step(StepType type) {
            this.type = type;
            // Type-specific starting values, so a freshly added step does something
            // sensible instead of sitting at the generic defaults. The original nine
            // types keep the generic defaults: the two control chains and every saved
            // .frac depend on them.
            switch (type) {
                case BENESI_FOLD -> { scale = 2f; offsetX = 2f; offsetY = 0f; offsetZ = 0f; }
                case KALI_FOLD -> { offsetX = 0.5f; offsetY = 0.5f; offsetZ = 0.5f; radius = 1f; }
                case KLEINIAN_FOLD -> { offsetX = 0.92f; offsetY = 0.92f; offsetZ = 0.92f; radius = 1f; }
                case AMAZING_SURF -> { scale = 1.5f; minRadius = 0.5f; fixedRadius = 1f; foldLimit = 1f; }
                case PLANE_FOLD -> { offsetX = 1f; offsetY = 1f; offsetZ = 0f; dist = 0f; }
                case ROTATE_ITER -> { rotZ = 12f; }
                case TWIST -> { rotX = 30f; axis = 2; }
                case RIEMANN -> { power = 2f; scale = 1f; }
                case COMPLEX_POWER -> { power = 2f; }
                case ICOSA_FOLD -> { offsetX = 1f; offsetY = 0f; offsetZ = 0f; }
                case HONEYCOMB -> { power = 5f; axis = 1; minRadius = 0.14f; fixedRadius = 0.3f; }
                case KLEIN_GROUP -> { scale = 1.93f; dist = 0.05f; offsetX = 1f; offsetY = 0f; offsetZ = 1f; }
                case MIRROR_BALL -> { offsetX = 1f; offsetY = 1f; offsetZ = 1f; radius = 1.2f; }
                case SHELL_FOLD -> { radius = 1f; scale = 2f; }
                case TILE_FOLD -> { offsetX = 1f; offsetY = 0f; offsetZ = 1f; }
                case SMOOTH_FOLD -> { foldLimit = 1f; }
                case BRANCHES -> { count = 6; scale = 0.4f; foldLimit = 0.78f; minRadius = 0.05f; rotX = 0f; rotY = 30f; rotZ = 75f; }
                case INVERT_AT -> { offsetX = 0f; offsetY = 0f; offsetZ = 1f; radius = 1f; iterStart = 0; iterEnd = 1; }
                case SHAPE_BALL -> { offsetX = 0f; offsetY = 0f; offsetZ = 0f; radius = 0.3f; }
                case SHAPE_PIPE -> { offsetX = 1f; offsetY = 1f; offsetZ = 0f; minRadius = 0.1f; }
                case SHAPE_BOX -> { offsetX = 0.5f; offsetY = 0.5f; offsetZ = 0.5f; minRadius = 0.05f; }
                default -> { }
            }
        }

        public StepType getType() { return type; }
        public void setType(StepType type) { this.type = type; }

        public float getPower() { return power; }
        public void setPower(float v) { this.power = clamp(v, 1f, 24f); }

        public float getScale() { return scale; }
        public void setScale(float v) { this.scale = clamp(v, -5f, 5f); }

        public float getMinRadius() { return minRadius; }
        public void setMinRadius(float v) { this.minRadius = clamp(v, 0.01f, 2f); }

        public float getFixedRadius() { return fixedRadius; }
        public void setFixedRadius(float v) { this.fixedRadius = clamp(v, 0.05f, 4f); }

        public float getFoldLimit() { return foldLimit; }
        public void setFoldLimit(float v) { this.foldLimit = clamp(v, 0.1f, 4f); }

        public float getOffsetX() { return offsetX; }
        public void setOffsetX(float v) { this.offsetX = clamp(v, -4f, 4f); }
        public float getOffsetY() { return offsetY; }
        public void setOffsetY(float v) { this.offsetY = clamp(v, -4f, 4f); }
        public float getOffsetZ() { return offsetZ; }
        public void setOffsetZ(float v) { this.offsetZ = clamp(v, -4f, 4f); }

        public float getRotX() { return rotX; }
        public void setRotX(float v) { this.rotX = clamp(v, -180f, 180f); }
        public float getRotY() { return rotY; }
        public void setRotY(float v) { this.rotY = clamp(v, -180f, 180f); }
        public float getRotZ() { return rotZ; }
        public void setRotZ(float v) { this.rotZ = clamp(v, -180f, 180f); }

        public float getRadius() { return radius; }
        public void setRadius(float v) { this.radius = clamp(v, 0.05f, 4f); }

        public float getDist() { return dist; }
        public void setDist(float v) { this.dist = clamp(v, -4f, 4f); }

        public int getAxis() { return axis; }
        public void setAxis(int v) { this.axis = Math.max(0, Math.min(2, v)); }

        public int getCount() { return count; }
        public void setCount(int v) { this.count = Math.max(1, Math.min(24, v)); }

        public int getIterStart() { return iterStart; }
        public void setIterStart(int v) { this.iterStart = Math.max(0, Math.min(ITER_ALL - 1, v)); }

        public int getIterEnd() { return iterEnd; }
        public void setIterEnd(int v) { this.iterEnd = Math.max(1, Math.min(ITER_ALL, v)); }

        public int getIterEvery() { return iterEvery; }
        public void setIterEvery(int v) { this.iterEvery = Math.max(1, Math.min(8, v)); }

        /** True when the step does not run on every iteration. Gating is baked into the
         *  emitted GLSL (it decides which code runs, not a value), so changing it is a
         *  structural edit. */
        public boolean isGated() {
            return iterStart != 0 || iterEnd != ITER_ALL || iterEvery != 1;
        }

        /** "3-6", "every 2nd", "from 4", or "" when the step runs on every iteration. */
        public String describeGate() {
            if (!isGated()) return "";
            StringBuilder sb = new StringBuilder();
            if (iterStart != 0 || iterEnd != ITER_ALL) {
                sb.append(iterEnd == ITER_ALL ? "from " + iterStart : iterStart + "-" + (iterEnd - 1));
            }
            if (iterEvery != 1) {
                if (sb.length() > 0) sb.append(", ");
                sb.append("every ").append(iterEvery).append(iterEvery == 2 ? "nd" : iterEvery == 3 ? "rd" : "th");
            }
            return sb.toString();
        }

        private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

        public Step copy() {
            Step s = new Step(type);
            s.power = power; s.scale = scale; s.minRadius = minRadius; s.fixedRadius = fixedRadius;
            s.foldLimit = foldLimit;
            s.offsetX = offsetX; s.offsetY = offsetY; s.offsetZ = offsetZ;
            s.rotX = rotX; s.rotY = rotY; s.rotZ = rotZ; s.radius = radius;
            s.dist = dist; s.axis = axis; s.count = count;
            s.iterStart = iterStart; s.iterEnd = iterEnd; s.iterEvery = iterEvery;
            return s;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private int maxIterations = 12;
    private float bailout = 8f;
    private DEMode deMode = DEMode.LOG;

    // Julia mode, same convention as the stand-alone formulas: (0,0,0) = Mandelbrot.
    private float juliaCx = 0f, juliaCy = 0f, juliaCz = 0f;

    public HybridNode() {
        // A chain that is already a hybrid rather than a plain formula: a box fold
        // nested inside a spherical power map, which neither node alone can produce.
        steps.add(new Step(StepType.BULB));
        steps.add(new Step(StepType.BOX_FOLD));
        steps.add(new Step(StepType.ADD_C));
    }

    public HybridNode(List<Step> steps, int maxIterations, float bailout, DEMode deMode) {
        this.steps.addAll(steps);
        this.maxIterations = maxIterations;
        this.bailout = bailout;
        this.deMode = deMode;
    }

    public List<Step> getSteps() { return steps; }

    /**
     * The numbers of the chain that can move without a new shader: the Julia constant and
     * the parameters each step actually reads, named "step1.scale", "step2.rotX"... The
     * timeline makes a track of each, the Variations tab a knob.
     */
    public List<AnimatableParameter> getAnimatableParameters() {
        List<AnimatableParameter> out = new ArrayList<>();
        out.add(number("juliaCx", "Julia Cx", this::getJuliaCx, this::setJuliaCx));
        out.add(number("juliaCy", "Julia Cy", this::getJuliaCy, this::setJuliaCy));
        out.add(number("juliaCz", "Julia Cz", this::getJuliaCz, this::setJuliaCz));
        for (int i = 0; i < steps.size(); i++) {
            Step st = steps.get(i);
            String n = "step" + (i + 1) + ".", d = "step " + (i + 1) + " " + st.getType().getDisplayName() + ": ";
            for (String decl : GraphCompiler.stepUniforms(st.getType())) {
                switch (decl.substring(decl.indexOf('$') + 1)) {
                    case "ball" -> out.add(number(n + "power", d + "symmetry", st::getPower, st::setPower));
                    case "spaceX" -> out.add(number(n + "offsetX", d + "spacing X", st::getOffsetX, st::setOffsetX));
                    case "spaceZ" -> out.add(number(n + "offsetZ", d + "spacing Z", st::getOffsetZ, st::setOffsetZ));
                    case "beam" -> out.add(number(n + "minRadius", d + "beams", st::getMinRadius, st::setMinRadius));
                    case "joint" -> out.add(number(n + "fixedRadius", d + "joints", st::getFixedRadius, st::setFixedRadius));
                    case "power" -> out.add(number(n + "power", d + "power", st::getPower, st::setPower));
                    case "scale" -> out.add(number(n + "scale", d + "scale", st::getScale, st::setScale));
                    case "foldLimit" -> out.add(number(n + "foldLimit", d + "fold limit", st::getFoldLimit, st::setFoldLimit));
                    case "minRadius" -> out.add(number(n + "minRadius", d + "min radius", st::getMinRadius, st::setMinRadius));
                    case "fixedRadius" -> out.add(number(n + "fixedRadius", d + "fixed radius", st::getFixedRadius, st::setFixedRadius));
                    case "radius" -> out.add(number(n + "radius", d + "radius", st::getRadius, st::setRadius));
                    case "dist" -> out.add(number(n + "dist", d + "distance", st::getDist, st::setDist));
                    case "offset", "normal" -> {
                        out.add(number(n + "offsetX", d + "offset X", st::getOffsetX, st::setOffsetX));
                        out.add(number(n + "offsetY", d + "offset Y", st::getOffsetY, st::setOffsetY));
                        out.add(number(n + "offsetZ", d + "offset Z", st::getOffsetZ, st::setOffsetZ));
                    }
                    case "rot", "rotIter" -> {
                        out.add(number(n + "rotX", d + "rotate X", st::getRotX, st::setRotX));
                        out.add(number(n + "rotY", d + "rotate Y", st::getRotY, st::setRotY));
                        out.add(number(n + "rotZ", d + "rotate Z", st::getRotZ, st::setRotZ));
                    }
                    case "twist" -> out.add(number(n + "rotX", d + "twist", st::getRotX, st::setRotX));
                    case "limb" -> {
                        out.add(number(n + "scale", d + "branch size", st::getScale, st::setScale));
                        out.add(number(n + "foldLimit", d + "spacing", st::getFoldLimit, st::setFoldLimit));
                        out.add(number(n + "minRadius", d + "thickness", st::getMinRadius, st::setMinRadius));
                        out.add(number(n + "rotZ", d + "lean", st::getRotZ, st::setRotZ));
                        out.add(number(n + "rotY", d + "twist", st::getRotY, st::setRotY));
                        out.add(number(n + "rotX", d + "curl", st::getRotX, st::setRotX));
                        out.add(number(n + "dist", d + "bare stem", st::getDist, st::setDist));
                    }
                    default -> { }   // count: an integer symmetry order, it does not move smoothly
                }
            }
        }
        return out;
    }

    private interface FloatSetter { void set(float v); }

    private static AnimatableParameter number(String name, String display, java.util.function.Supplier<Float> get, FloatSetter set) {
        return new AnimatableParameter(name, display, Float.class, get::get, v -> set.set(((Number) v).floatValue()));
    }

    public int getMaxIterations() { return maxIterations; }
    public void setMaxIterations(int v) { this.maxIterations = Math.max(1, Math.min(64, v)); }

    public float getBailout() { return bailout; }
    public void setBailout(float v) { this.bailout = Math.max(1f, Math.min(1000f, v)); }

    public DEMode getDeMode() { return deMode; }
    public void setDeMode(DEMode m) { this.deMode = m; }

    public float getJuliaCx() { return juliaCx; }
    public void setJuliaCx(float v) { this.juliaCx = v; }
    public float getJuliaCy() { return juliaCy; }
    public void setJuliaCy(float v) { this.juliaCy = v; }
    public float getJuliaCz() { return juliaCz; }
    public void setJuliaCz(float v) { this.juliaCz = v; }

    /** Short signature of the chain, e.g. "Bulb -> Box Fold -> Add Seed". A gated step
     *  carries its range in brackets: "Box Fold [0-2]". */
    public String describeChain() {
        if (steps.isEmpty()) return "(empty)";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            if (i > 0) sb.append(" -> ");
            Step s = steps.get(i);
            sb.append(s.getType().getDisplayName());
            if (s.isGated()) sb.append(" [").append(s.describeGate()).append("]");
        }
        return sb.toString();
    }

    @Override
    public List<GraphNode> getChildren() {
        return Collections.emptyList();
    }
}
