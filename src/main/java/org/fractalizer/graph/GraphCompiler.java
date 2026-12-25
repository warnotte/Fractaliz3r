package org.fractalizer.graph;

import org.fractalizer.engine.ShaderPreprocessor;
import org.fractalizer.fractals.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Compiles a tree of {@link GraphNode}s into a single composite GLSL shader.
 * The output replaces the [fractal.glsl] slot in the standard assembly:
 * {@code #version 430 + common.glsl + [COMPOSITE] + raytracer.glsl}.
 *
 * <p>Uses {@link ShaderPreprocessor} to rename symbols in each fractal shader
 * with a unique prefix (n0_, n1_, ...) so they coexist without conflicts.</p>
 */
public class GraphCompiler {

    private int fractalCounter;
    private int primitiveCounter;
    private int hybridCounter;
    private int transformCounter;
    private int csgCounter;
    private int effectCounter;
    private int materialCounter;
    private final List<LeafInfo> leaves = new ArrayList<>();
    private final List<TransformInfo> transforms = new ArrayList<>();
    private final List<CSGInfo> csgNodes = new ArrayList<>();
    private final List<EffectInfo> effects = new ArrayList<>();
    private final List<MaterialInfo> materials = new ArrayList<>();

    private record LeafInfo(GraphNode node, String prefix) {}
    private record TransformInfo(TransformNode node, String id) {}
    private record CSGInfo(CSGNode node, String id) {}
    private record EffectInfo(EffectNode node, String id) {}
    private record MaterialInfo(MaterialNode node, String id, int index) {}

    /**
     * Compile a node graph into composite GLSL source code.
     * Assigns IDs to all nodes (accessible via {@link GraphNode#getId()}).
     *
     * @param root the root of the graph tree
     * @return GLSL source to be placed between common.glsl and raytracer.glsl
     */
    public String compile(GraphNode root) {
        fractalCounter = 0;
        primitiveCounter = 0;
        hybridCounter = 0;
        transformCounter = 0;
        csgCounter = 0;
        effectCounter = 0;
        materialCounter = 0;
        leaves.clear();
        transforms.clear();
        csgNodes.clear();
        effects.clear();
        materials.clear();

        // Phase 1: DFS to assign IDs and collect metadata
        assignIds(root);

        StringBuilder sb = new StringBuilder();

        // Emit material define + SSBO declaration if any MaterialNode present
        if (hasMaterialNodes()) {
            sb.append("#define HAS_MATERIALS\n\n");
            sb.append(generateMaterialSSBODeclaration());
        }

        if (asks("gRayKind") || hidesFromCamera()) {
            sb.append("""
                    #define RAY_KINDS
                    // what kind of ray the point asked about is on; one to the sun starts at gRayFrom
                    const int RAY_OF_EYE = 0;
                    const int RAY_BOUNCED = 1;
                    const int RAY_TO_SUN = 2;
                    int gRayKind = RAY_OF_EYE;
                    vec3 gRayFrom = vec3(0.0);

                    """);
        }
        // a material hidden from the camera: the raytracer then says which rays are the eye's in
        // every march (the legacy path tracer, the depth after the path) and lets the ray drawn
        // toward an emitter find it
        if (hidesFromCamera()) sb.append("#define HIDES_FROM_EYE\n\n");

        // Phase 2: Load, strip, and preprocess each leaf shader
        for (LeafInfo leaf : leaves) {
            if (leaf.node instanceof PrimitiveNode pn) {
                // Inline GLSL generation for primitives (no .glsl file)
                sb.append("// === ").append(pn.getPrimitiveType().getDisplayName())
                  .append(" Primitive (").append(leaf.prefix).append(") ===\n");
                sb.append(generatePrimitiveGLSL(pn, leaf.prefix)).append("\n\n");
            } else if (leaf.node instanceof HybridNode hn) {
                sb.append("// === Hybrid chain (").append(leaf.prefix).append("): ")
                  .append(hn.describeChain()).append(" ===\n");
                sb.append(generateHybridGLSL(hn, leaf.prefix)).append("\n\n");
            } else if (leaf.node instanceof FractalNode fn) {
                String source;
                if (fn.getFractalType() == FractalType.CUSTOM_SHADER
                        && fn.getFractalParams() instanceof CustomShaderParams csp) {
                    source = csp.getShaderSource();
                } else {
                    source = loadFractalShader(fn.getFractalType().getKernelName());
                }
                String stripped = source.replaceAll("#version\\s+\\d+\\s*\\w*", "").trim();
                String preprocessed = ShaderPreprocessor.renameLocalSymbols(stripped, leaf.prefix + "_");
                sb.append("// === ").append(fn.getFractalType().getDisplayName())
                  .append(" (").append(leaf.prefix).append(") ===\n");
                sb.append(preprocessed).append("\n\n");
            }
        }

        // Phase 3: smin/smax helpers + CSG blend uniforms (only if CSG nodes exist)
        if (csgCounter > 0) {
            sb.append(generateHelpers());
            for (CSGInfo ci : csgNodes) {
                sb.append("uniform float ").append(ci.id).append("_blend;\n");
            }
            sb.append("\n");
        }

        // Phase 3.5: Effect uniforms
        if (!effects.isEmpty()) {
            sb.append(generateEffectUniforms());
        }

        // Phase 4: Transform functions
        sb.append(generateTransformFunctions());

        if (hasSurface()) sb.append("#define HAS_SURFACE\n\n");

        // Phase 5: Composite OrbitTrap struct
        sb.append(generateOrbitTrap());

        // Phase 6: Composite DE()
        sb.append(generateDE(root));

        // Phase 7: Composite DE_simple()
        sb.append(generateDESimple(root));

        // Phase 8: Composite getFactors()
        sb.append(generateGetFactors());

        // Phase 9: Composite surface(), when a custom formula says what it is made of
        if (hasSurface()) sb.append(generateSurface());
        sb.append(finest());

        return sb.toString();
    }

    /**
     * Returns uniform name->value map for the compiled graph.
     * Must be called after {@link #compile(GraphNode)} (uses assigned IDs).
     */
    public Map<String, Object> getUniforms(GraphNode root) {
        Map<String, Object> uniforms = new LinkedHashMap<>();
        collectUniformsFromNode(root, uniforms);
        return uniforms;
    }

    /**
     * Emit fractal-specific uniforms for a given type with a prefix.
     * Uses default parameter values. For per-node params, use the overload with AbstractFractalParams.
     */
    public static void emitFractalUniforms(Map<String, Object> uniforms, FractalType type, String prefix) {
        AbstractFractalParams defaults = FractalNode.createDefaultParams(type);
        if (defaults != null) emitFractalUniforms(uniforms, prefix, defaults);
    }

    /**
     * Emit fractal-specific uniforms from a concrete params instance.
     * Reads actual values from the provided params object (no defaults created).
     */
    public static void emitFractalUniforms(Map<String, Object> uniforms, String prefix, AbstractFractalParams params) {
        if (params instanceof MandelbulbParams p) {
            uniforms.put(prefix + "power", p.getPower());
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "bailout", p.getBailout());
            uniforms.put(prefix + "radiolaria", p.getRadiolaria());
            uniforms.put(prefix + "radiolariaFactor", p.getRadiolariaFactor());
            uniforms.put(prefix + "juliaC", new float[]{p.getJuliaCx(), p.getJuliaCy(), p.getJuliaCz()});
        } else if (params instanceof MandelboxParams p) {
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "minRadius", p.getMinRadius());
            uniforms.put(prefix + "fixedRadius", p.getFixedRadius());
            uniforms.put(prefix + "foldingLimit", p.getFoldingLimit());
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
        } else if (params instanceof MengerSpongeParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "offset", new float[]{p.getOffsetX(), p.getOffsetY(), p.getOffsetZ()});
            uniforms.put(prefix + "rotAngle", p.getRotAngle());
        } else if (params instanceof KaleidoscopicIFSParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "foldAngleX", (float) Math.toRadians(p.getFoldAngleX()));
            uniforms.put(prefix + "foldAngleY", (float) Math.toRadians(p.getFoldAngleY()));
            uniforms.put(prefix + "ifsOffset", p.getOffsetX());
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof PolyhedralIFSParams p) {
            uniforms.put(prefix + "polyType", p.getPolyType().ordinal());
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "offset", new float[]{p.getOffsetX(), p.getOffsetY(), p.getOffsetZ()});
            uniforms.put(prefix + "shift", new float[]{p.getShiftX(), p.getShiftY(), p.getShiftZ()});
            uniforms.put(prefix + "fractalRotation1", createRotationMatrix(p.getRot1X(), p.getRot1Y(), p.getRot1Z()));
            uniforms.put(prefix + "fractalRotation2", createRotationMatrix(p.getRot2X(), p.getRot2Y(), p.getRot2Z()));
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof SierpinskiParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof SphereflakeParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "childScale", p.getChildScale());
            uniforms.put(prefix + "spacing", p.getSpacing());
            uniforms.put(prefix + "rotAngleX", p.getRotAngleX());
            uniforms.put(prefix + "rotAngleY", p.getRotAngleY());
            uniforms.put(prefix + "rotAngleZ", p.getRotAngleZ());
            uniforms.put(prefix + "offsetY", p.getOffsetY());
            uniforms.put(prefix + "offsetZ", p.getOffsetZ());
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof KochSurfaceParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof PseudoKleinianParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "CSize", new float[]{p.getCSizeX(), p.getCSizeY(), p.getCSizeZ()});
            uniforms.put(prefix + "Size", p.getSize());
            uniforms.put(prefix + "DEoffset", p.getDEOffset());
            uniforms.put(prefix + "foldC", new float[]{p.getFoldCx(), p.getFoldCy(), p.getFoldCz()});
        } else if (params instanceof ApollonianParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "foldRadius", p.getFoldRadius());
            uniforms.put(prefix + "basePrimitive", p.getBasePrimitive().ordinal());
        } else if (params instanceof BristorbrotParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "bailout", p.getBailout());
            uniforms.put(prefix + "juliaC", new float[]{p.getJuliaCx(), p.getJuliaCy(), p.getJuliaCz()});
        } else if (params instanceof MandelorusParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "bailout", p.getBailout());
            uniforms.put(prefix + "ringRadius", p.getRingRadius());
            uniforms.put(prefix + "torusTwist", p.getTorusTwist());
            uniforms.put(prefix + "power", p.getPower());
            uniforms.put(prefix + "ringPhase", (float) Math.toRadians(p.getRingPhase()));
            uniforms.put(prefix + "crossPhase", (float) Math.toRadians(p.getCrossPhase()));
            uniforms.put(prefix + "vertScale", p.getVertScale());
        } else if (params instanceof QuaternionJulia4DParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "bailout", p.getBailout());
            uniforms.put(prefix + "juliaC", new float[]{p.getJuliaCx(), p.getJuliaCy(), p.getJuliaCz(), p.getJuliaCw()});
            uniforms.put(prefix + "sliceW", p.getSliceW());
            uniforms.put(prefix + "rotXW", (float) Math.toRadians(p.getRotXW()));
            uniforms.put(prefix + "rotYW", (float) Math.toRadians(p.getRotYW()));
            uniforms.put(prefix + "rotZW", (float) Math.toRadians(p.getRotZW()));
        } else if (params instanceof MengerAdvancedParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "offset", p.getOffset());
            uniforms.put(prefix + "rotX", p.getRotX());
            uniforms.put(prefix + "rotZ", p.getRotZ());
            uniforms.put(prefix + "innerFold", p.getInnerFold());
            uniforms.put(prefix + "zScale", p.getZScale());
        } else if (params instanceof MengerSpongeTestParams p) {
            uniforms.put(prefix + "maxIterations", p.getMaxIterations());
            uniforms.put(prefix + "scale", p.getScale());
            uniforms.put(prefix + "offset", p.getOffset());
            uniforms.put(prefix + "rotX", p.getRotX());
            uniforms.put(prefix + "rotZ", p.getRotZ());
            uniforms.put(prefix + "zShift", p.getZShift());
            uniforms.put(prefix + "centerZ", p.getCenterZ());
        } else if (params instanceof CustomShaderParams csp) {
            for (Map.Entry<String, Object> entry : csp.getUniformValues().entrySet()) {
                Object val = entry.getValue();
                if (val instanceof Number n) {
                    uniforms.put(prefix + entry.getKey(), n.floatValue());
                } else if (val instanceof float[] arr) {
                    uniforms.put(prefix + entry.getKey(), arr.clone());
                }
            }
        }
    }

    // ========================================================================
    // ID assignment
    // ========================================================================

    private void assignIds(GraphNode node) {
        if (node instanceof PrimitiveNode pn) {
            String prefix = "p" + primitiveCounter++;
            pn.id = prefix;
            leaves.add(new LeafInfo(pn, prefix));
        } else if (node instanceof HybridNode hn) {
            String prefix = "h" + hybridCounter++;
            hn.id = prefix;
            leaves.add(new LeafInfo(hn, prefix));
        } else if (node instanceof FractalNode fn) {
            String prefix = "n" + fractalCounter++;
            fn.id = prefix;
            leaves.add(new LeafInfo(fn, prefix));
        } else if (node instanceof TransformNode tn) {
            String tid = "t" + transformCounter++;
            tn.id = tid;
            transforms.add(new TransformInfo(tn, tid));
            assignIds(tn.getChild());
        } else if (node instanceof EffectNode en) {
            String eid = "e" + effectCounter++;
            en.id = eid;
            effects.add(new EffectInfo(en, eid));
            assignIds(en.getChild());
        } else if (node instanceof MaterialNode mn) {
            String mid = "m" + materialCounter++;
            mn.id = mid;
            materials.add(new MaterialInfo(mn, mid, materials.size()));
            assignIds(mn.getChild());
        } else if (node instanceof CSGNode csn) {
            String cid = "c" + csgCounter++;
            csn.id = cid;
            csgNodes.add(new CSGInfo(csn, cid));
            assignIds(csn.getLeft());
            assignIds(csn.getRight());
        }
    }

    // ========================================================================
    // GLSL generation
    // ========================================================================

    private String generateHelpers() {
        return """
            // === Graph smin/smax (self-contained) ===
            float smin_graph(float a, float b, float k) {
                if (k <= 0.0) return min(a, b);
                float h = max(k - abs(a - b), 0.0) / k;
                return min(a, b) - h * h * k * 0.25;
            }
            float smax_graph(float a, float b, float k) {
                return -smin_graph(-a, -b, k);
            }

            """;
    }

    private String generateTransformFunctions() {
        if (transforms.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("// === Transform functions ===\n");
        for (TransformInfo ti : transforms) {
            switch (ti.node.getMode()) {
                case STANDARD -> emitStandardTransform(sb, ti.id);
                case MIRROR   -> emitMirrorTransform(sb, ti.id);
                case TWIST    -> emitTwistTransform(sb, ti.id);
                case BEND     -> emitBendTransform(sb, ti.id);
                case TAPER    -> emitTaperTransform(sb, ti.id);
                case REPETITION -> emitRepetitionTransform(sb, ti.id);
                case REPETITION_1D -> emitRepetition1DTransform(sb, ti.id);
            }
        }
        return sb.toString();
    }

    private void emitStandardTransform(StringBuilder sb, String id) {
        sb.append("uniform vec3 ").append(id).append("_offset;\n");
        sb.append("uniform float ").append(id).append("_rotX;\n");
        sb.append("uniform float ").append(id).append("_rotY;\n");
        sb.append("uniform float ").append(id).append("_rotZ;\n");
        sb.append("uniform float ").append(id).append("_scale;\n");
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    vec3 p = pos - ").append(id).append("_offset;\n");
        sb.append("    float cx = cos(").append(id).append("_rotX), sx = sin(").append(id).append("_rotX);\n");
        sb.append("    p = vec3(p.x, cx * p.y - sx * p.z, sx * p.y + cx * p.z);\n");
        sb.append("    float cy = cos(").append(id).append("_rotY), sy = sin(").append(id).append("_rotY);\n");
        sb.append("    p = vec3(cy * p.x + sy * p.z, p.y, -sy * p.x + cy * p.z);\n");
        sb.append("    float cz = cos(").append(id).append("_rotZ), sz = sin(").append(id).append("_rotZ);\n");
        sb.append("    p = vec3(cz * p.x - sz * p.y, sz * p.x + cz * p.y, p.z);\n");
        sb.append("    return p / ").append(id).append("_scale;\n");
        sb.append("}\n\n");
    }

    private void emitMirrorTransform(StringBuilder sb, String id) {
        sb.append("uniform vec3 ").append(id).append("_mirrorAxis;\n");
        sb.append("uniform float ").append(id).append("_mirrorOffset;\n");
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    float comp = dot(pos, ").append(id).append("_mirrorAxis);\n");
        sb.append("    float mirrored = abs(comp - ").append(id).append("_mirrorOffset) + ").append(id).append("_mirrorOffset;\n");
        sb.append("    return pos + ").append(id).append("_mirrorAxis * (mirrored - comp);\n");
        sb.append("}\n\n");
    }

    private void emitTwistTransform(StringBuilder sb, String id) {
        sb.append("uniform int ").append(id).append("_axis;\n");
        sb.append("uniform float ").append(id).append("_strength;\n");
        sb.append("uniform float ").append(id).append("_frequency;\n");
        sb.append("uniform float ").append(id).append("_offset;\n");
        // DE correction function
        sb.append("float deCorr_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    float perpA, perpB;\n");
        sb.append("    if (").append(id).append("_axis == 0) { axisVal = pos.x; perpA = pos.y; perpB = pos.z; }\n");
        sb.append("    else if (").append(id).append("_axis == 1) { axisVal = pos.y; perpA = pos.x; perpB = pos.z; }\n");
        sb.append("    else { axisVal = pos.z; perpA = pos.x; perpB = pos.y; }\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    return 1.0 / max(1.0, abs(sf) * length(vec2(perpA, perpB)));\n");
        sb.append("}\n");
        // Transform function
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    float perpA, perpB;\n");
        sb.append("    if (").append(id).append("_axis == 0) { axisVal = pos.x; perpA = pos.y; perpB = pos.z; }\n");
        sb.append("    else if (").append(id).append("_axis == 1) { axisVal = pos.y; perpA = pos.x; perpB = pos.z; }\n");
        sb.append("    else { axisVal = pos.z; perpA = pos.x; perpB = pos.y; }\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    float angle = (axisVal + ").append(id).append("_offset) * sf;\n");
        sb.append("    float c = cos(angle), s = sin(angle);\n");
        sb.append("    float newA = c * perpA - s * perpB;\n");
        sb.append("    float newB = s * perpA + c * perpB;\n");
        sb.append("    if (").append(id).append("_axis == 0) return vec3(axisVal, newA, newB);\n");
        sb.append("    else if (").append(id).append("_axis == 1) return vec3(newA, axisVal, newB);\n");
        sb.append("    else return vec3(newA, newB, axisVal);\n");
        sb.append("}\n\n");
    }

    private void emitBendTransform(StringBuilder sb, String id) {
        sb.append("uniform int ").append(id).append("_axis;\n");
        sb.append("uniform float ").append(id).append("_strength;\n");
        sb.append("uniform float ").append(id).append("_frequency;\n");
        sb.append("uniform float ").append(id).append("_offset;\n");
        // DE correction function
        sb.append("float deCorr_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    if (").append(id).append("_axis == 0) axisVal = pos.x;\n");
        sb.append("    else if (").append(id).append("_axis == 1) axisVal = pos.y;\n");
        sb.append("    else axisVal = pos.z;\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    return 1.0 / max(1.0, abs(sf) * abs(axisVal));\n");
        sb.append("}\n");
        // Transform function: rotate in axis-perpA plane
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    float perpA, perpB;\n");
        sb.append("    if (").append(id).append("_axis == 0) { axisVal = pos.x; perpA = pos.y; perpB = pos.z; }\n");
        sb.append("    else if (").append(id).append("_axis == 1) { axisVal = pos.y; perpA = pos.x; perpB = pos.z; }\n");
        sb.append("    else { axisVal = pos.z; perpA = pos.x; perpB = pos.y; }\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    float angle = (axisVal + ").append(id).append("_offset) * sf;\n");
        sb.append("    float c = cos(angle), s = sin(angle);\n");
        sb.append("    float newAxis = c * axisVal - s * perpA;\n");
        sb.append("    float newPerp = s * axisVal + c * perpA;\n");
        sb.append("    if (").append(id).append("_axis == 0) return vec3(newAxis, newPerp, perpB);\n");
        sb.append("    else if (").append(id).append("_axis == 1) return vec3(newPerp, newAxis, perpB);\n");
        sb.append("    else return vec3(newPerp, perpB, newAxis);\n");
        sb.append("}\n\n");
    }

    private void emitTaperTransform(StringBuilder sb, String id) {
        sb.append("uniform int ").append(id).append("_axis;\n");
        sb.append("uniform float ").append(id).append("_strength;\n");
        sb.append("uniform float ").append(id).append("_frequency;\n");
        sb.append("uniform float ").append(id).append("_offset;\n");
        // DE correction function
        sb.append("float deCorr_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    if (").append(id).append("_axis == 0) axisVal = pos.x;\n");
        sb.append("    else if (").append(id).append("_axis == 1) axisVal = pos.y;\n");
        sb.append("    else axisVal = pos.z;\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    float scale = 1.0 + (axisVal + ").append(id).append("_offset) * sf;\n");
        sb.append("    return 1.0 / max(abs(scale), 0.01);\n");
        sb.append("}\n");
        // Transform function: scale perpendicular plane
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    float axisVal;\n");
        sb.append("    float perpA, perpB;\n");
        sb.append("    if (").append(id).append("_axis == 0) { axisVal = pos.x; perpA = pos.y; perpB = pos.z; }\n");
        sb.append("    else if (").append(id).append("_axis == 1) { axisVal = pos.y; perpA = pos.x; perpB = pos.z; }\n");
        sb.append("    else { axisVal = pos.z; perpA = pos.x; perpB = pos.y; }\n");
        sb.append("    float sf = ").append(id).append("_strength * ").append(id).append("_frequency;\n");
        sb.append("    float scale = 1.0 + (axisVal + ").append(id).append("_offset) * sf;\n");
        sb.append("    float invScale = 1.0 / max(abs(scale), 0.01);\n");
        sb.append("    perpA = perpA * invScale;\n");
        sb.append("    perpB = perpB * invScale;\n");
        sb.append("    if (").append(id).append("_axis == 0) return vec3(axisVal, perpA, perpB);\n");
        sb.append("    else if (").append(id).append("_axis == 1) return vec3(perpA, axisVal, perpB);\n");
        sb.append("    else return vec3(perpA, perpB, axisVal);\n");
        sb.append("}\n\n");
    }

    private void emitRepetition1DTransform(StringBuilder sb, String id) {
        sb.append("uniform int ").append(id).append("_axis;\n");
        sb.append("uniform float ").append(id).append("_period;\n");
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    float p = max(").append(id).append("_period, 0.001);\n");
        sb.append("    if (").append(id).append("_axis == 0) pos.x = mod(pos.x + p * 0.5, p) - p * 0.5;\n");
        sb.append("    else if (").append(id).append("_axis == 1) pos.y = mod(pos.y + p * 0.5, p) - p * 0.5;\n");
        sb.append("    else pos.z = mod(pos.z + p * 0.5, p) - p * 0.5;\n");
        sb.append("    return pos;\n");
        sb.append("}\n\n");
    }

    private void emitRepetitionTransform(StringBuilder sb, String id) {
        sb.append("uniform vec3 ").append(id).append("_period;\n");
        sb.append("vec3 applyTransform_").append(id).append("(vec3 pos) {\n");
        sb.append("    vec3 p = max(").append(id).append("_period, vec3(0.001));\n");
        sb.append("    return mod(pos + p * 0.5, p) - p * 0.5;\n");
        sb.append("}\n\n");
    }

    private boolean hasMaterialNodes() {
        return !materials.isEmpty();
    }

    private static final java.util.regex.Pattern SURFACE = java.util.regex.Pattern.compile("(?m)^\\s*void\\s+surface\\s*\\(");

    /** Does this leaf say itself what its surface is made of? A custom formula does by defining
     *  {@code void surface(vec3 pos, vec3 normal, inout vec3 color, inout vec3 glow, inout float
     *  roughness, inout float metallic)}: colours in RGB, the glow being light given off, the
     *  position in the leaf's own space, the normal in the world's. */
    private static boolean hasSurface(LeafInfo leaf) {
        return leaf.node instanceof FractalNode fn && fn.getFractalType() == FractalType.CUSTOM_SHADER
                && fn.getFractalParams() instanceof CustomShaderParams csp && csp.getShaderSource() != null
                && SURFACE.matcher(csp.getShaderSource()).find();
    }

    private boolean hasSurface() {
        return leaves.stream().anyMatch(GraphCompiler::hasSurface);
    }

    /** Does a custom formula read this name? One that reads {@code gRayKind} is told what kind of ray the
     *  point it is asked about is on: the eye's ({@code RAY_OF_EYE}), one that has bounced ({@code
     *  RAY_BOUNCED}: less detail will do) or one from {@code gRayFrom}, in the world's space like
     *  {@code camPos}, to the sun ({@code RAY_TO_SUN}: it may let the light through what it shows). */
    /** Whether a material node of the graph is hidden from the camera. */
    private boolean hidesFromCamera() {
        return materials.stream().anyMatch(mi -> mi.node().isHideFromCamera());
    }

    private boolean asks(String name) {
        return customSources().anyMatch(s -> s.contains(name));
    }

    private java.util.stream.Stream<String> customSources() {
        return leaves.stream().map(l -> l.node instanceof FractalNode fn && fn.getFractalType() == FractalType.CUSTOM_SHADER
                && fn.getFractalParams() instanceof CustomShaderParams csp ? csp.getShaderSource() : null).filter(java.util.Objects::nonNull);
    }

    private static final java.util.regex.Pattern FINEST = java.util.regex.Pattern.compile("(?m)^\\s*//\\s*@finest\\s+([0-9.eE+-]+)\\s*$");

    /** The least distance a march stops at, when a custom formula names a finer one than the engine's in
     *  a line {@code // @finest 1e-10}. The engine's is what a float leaves of positions near 1; a formula
     *  whose numbers stay as small as the point itself, a world held in another, goes further. */
    private String finest() {
        return customSources().map(FINEST::matcher).filter(java.util.regex.Matcher::find)
                .mapToDouble(m -> Double.parseDouble(m.group(1))).filter(v -> v > 0).min().stream()
                .mapToObj(v -> "#define MIN_EPSILON float(" + v + ")\n").findFirst().orElse("");
    }

    private String generateSurface() {
        StringBuilder sb = new StringBuilder("// === Composite surface ===\n");
        sb.append("void surface(OrbitTrap trap, vec3 pos, vec3 normal, inout vec3 color, inout vec3 glow, inout float roughness, inout float metallic) {\n");
        for (int i = 0; i < leaves.size(); i++) {
            if (hasSurface(leaves.get(i))) {
                sb.append("    if (trap.leaf == ").append(i).append(") ").append(leaves.get(i).prefix)
                  .append("_surface(trap.leafPos, normal, color, glow, roughness, metallic);\n");
            }
        }
        return sb.append("}\n\n").toString();
    }

    private String generateOrbitTrap() {
        if (hasSurface()) {
            return """
                // === Composite OrbitTrap ===
                struct OrbitTrap {
                    float factorX;
                    float factorY;
                    float factorZ;
                    float reserved;
                    int iterations;
                    int matId;     // -1 = use global, >= 0 = SSBO index
                    int leaf;      // the leaf this point belongs to
                    vec3 leafPos;  // the point in that leaf's own space
                };

                """;
        }
        if (hasMaterialNodes()) {
            return """
                // === Composite OrbitTrap ===
                struct OrbitTrap {
                    float factorX;
                    float factorY;
                    float factorZ;
                    float reserved;
                    int iterations;
                    int matId;  // -1 = use global, >= 0 = SSBO index
                };

                """;
        }
        return """
            // === Composite OrbitTrap ===
            struct OrbitTrap {
                float factorX;
                float factorY;
                float factorZ;
                float reserved;
                int iterations;
            };

            """;
    }

    private String generateDE(GraphNode root) {
        StringBuilder sb = new StringBuilder("// === Composite DE ===\n");
        sb.append("float DE(vec3 pos, out OrbitTrap trap) {\n");

        // Declare material ID local (used by MaterialNode overrides, indexes into SSBO)
        if (hasMaterialNodes()) {
            sb.append("    int _matId = -1;\n");
        }

        DEResult result = emitDEBody(root, "pos", sb, true);

        // Compute coloring factors from the winning leaf (or blended for morph)
        sb.append("    vec3 _gf;\n");
        if (result.factorsExpr() != null) {
            // Morph at root: use pre-computed blended factors
            sb.append("    _gf = ").append(result.factorsExpr()).append(";\n");
        } else if (leaves.size() == 1) {
            LeafInfo leaf = leaves.get(0);
            sb.append("    _gf = ").append(leaf.prefix).append("_getFactors(").append(leaf.prefix).append("_t);\n");
        } else {
            for (int i = 0; i < leaves.size(); i++) {
                LeafInfo leaf = leaves.get(i);
                String cond = (i == 0) ? "if" : "else if";
                if (i == leaves.size() - 1) {
                    sb.append("    else { _gf = ").append(leaf.prefix)
                      .append("_getFactors(").append(leaf.prefix).append("_t); }\n");
                } else {
                    sb.append("    ").append(cond).append(" (").append(result.winnerExpr)
                      .append(" == ").append(i).append(") { _gf = ").append(leaf.prefix)
                      .append("_getFactors(").append(leaf.prefix).append("_t); }\n");
                }
            }
        }

        if (hasSurface()) {
            String winner = result.winnerExpr() != null ? result.winnerExpr() : "0";
            sb.append("    int _leaf = ").append(winner).append(";\n    vec3 _leafPos = pos;\n");
            for (int i = 0; i < leaves.size(); i++) {
                if (hasSurface(leaves.get(i))) {
                    sb.append("    if (_leaf == ").append(i).append(") _leafPos = ").append(leaves.get(i).prefix).append("_at;\n");
                }
            }
            sb.append("    trap = OrbitTrap(_gf.x, _gf.y, _gf.z, ").append(result.distVar).append(", 0, ")
              .append(hasMaterialNodes() ? "_matId" : "-1").append(", _leaf, _leafPos);\n");
        } else if (hasMaterialNodes()) {
            sb.append("    trap = OrbitTrap(_gf.x, _gf.y, _gf.z, ").append(result.distVar)
              .append(", 0, _matId);\n");
        } else {
            sb.append("    trap = OrbitTrap(_gf.x, _gf.y, _gf.z, ").append(result.distVar).append(", 0);\n");
        }
        sb.append("    return ").append(result.distVar).append(";\n");
        sb.append("}\n\n");
        return sb.toString();
    }

    private String generateDESimple(GraphNode root) {
        StringBuilder sb = new StringBuilder("// === Composite DE_simple ===\n");
        sb.append("float DE_simple(vec3 pos) {\n");

        DEResult result = emitDEBody(root, "pos", sb, false);

        sb.append("    return ").append(result.distVar).append(";\n");
        sb.append("}\n\n");
        return sb.toString();
    }

    private String generateGetFactors() {
        return """
            // === Composite getFactors ===
            vec3 getFactors(OrbitTrap trap) {
                return vec3(trap.factorX, trap.factorY, trap.factorZ);
            }

            """;
    }

    // ========================================================================
    // Recursive DE code emission
    // ========================================================================

    /**
     * @param distVar     GLSL variable holding the distance
     * @param winnerExpr  GLSL int expression selecting winning leaf (null in DE_simple)
     * @param factorsExpr Optional GLSL vec3 expression for blended factors (morph). Null = use winner.
     */
    private record DEResult(String distVar, String winnerExpr, String factorsExpr) {
        DEResult(String distVar, String winnerExpr) {
            this(distVar, winnerExpr, null);
        }
    }

    private DEResult emitDEBody(GraphNode node, String posVar, StringBuilder sb, boolean full) {
        if (node instanceof PrimitiveNode pn) {
            return emitPrimitiveDE(pn, posVar, sb, full);
        } else if (node instanceof HybridNode hn) {
            return emitLeafDE(hn.getId(), leafIndex(hn), posVar, sb, full);
        } else if (node instanceof FractalNode fn) {
            return emitFractalDE(fn, posVar, sb, full);
        } else if (node instanceof MaterialNode mn) {
            return emitMaterialDE(mn, posVar, sb, full);
        } else if (node instanceof EffectNode en) {
            return emitEffectDE(en, posVar, sb, full);
        } else if (node instanceof TransformNode tn) {
            return emitTransformDE(tn, posVar, sb, full);
        } else if (node instanceof CSGNode csn) {
            return emitCSGDE(csn, posVar, sb, full);
        }
        throw new IllegalArgumentException("Unknown node type: " + node.getClass().getSimpleName());
    }

    /** Every leaf kind exposes the same contract — {prefix}_DE / _DE_simple / _OrbitTrap —
     *  so the call site is identical whatever produced it. */
    private DEResult emitLeafDE(String prefix, int leafIdx, String posVar, StringBuilder sb, boolean full) {
        String dVar = prefix + "_d";
        if (full) {
            String tVar = prefix + "_t";
            sb.append("    ").append(prefix).append("_OrbitTrap ").append(tVar).append(";\n");
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE(").append(posVar).append(", ").append(tVar).append(");\n");
        } else {
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE_simple(").append(posVar).append(");\n");
        }
        return new DEResult(dVar, String.valueOf(leafIdx));
    }

    private DEResult emitFractalDE(FractalNode fn, String posVar, StringBuilder sb, boolean full) {
        String prefix = fn.id;
        int leafIdx = leafIndex(fn);
        String dVar = prefix + "_d";

        if (full) {
            String tVar = prefix + "_t";
            sb.append("    ").append(prefix).append("_OrbitTrap ").append(tVar).append(";\n");
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE(").append(posVar).append(", ").append(tVar).append(");\n");
            if (hasSurface(leaves.get(leafIdx))) {
                sb.append("    vec3 ").append(prefix).append("_at = ").append(posVar).append(";\n");
            }
        } else {
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE_simple(").append(posVar).append(");\n");
        }
        return new DEResult(dVar, String.valueOf(leafIdx));
    }

    private DEResult emitTransformDE(TransformNode tn, String posVar, StringBuilder sb, boolean full) {
        String tid = tn.id;
        String newPos = "pos_" + tid;
        sb.append("    vec3 ").append(newPos).append(" = applyTransform_").append(tid)
          .append("(").append(posVar).append(");\n");

        DEResult child = emitDEBody(tn.getChild(), newPos, sb, full);

        String scaledVar = "d_" + tid;
        switch (tn.getMode()) {
            case STANDARD -> {
                // Scale correction: DE(scaled_pos) * scale
                sb.append("    float ").append(scaledVar).append(" = ").append(child.distVar)
                  .append(" * ").append(tid).append("_scale;\n");
            }
            case TWIST, BEND, TAPER -> {
                // Non-isometric: apply DE correction factor
                String corrVar = "corr_" + tid;
                sb.append("    float ").append(corrVar).append(" = deCorr_").append(tid)
                  .append("(").append(posVar).append(");\n");
                sb.append("    float ").append(scaledVar).append(" = ").append(child.distVar)
                  .append(" * ").append(corrVar).append(";\n");
            }
            default -> {
                // Mirror, Repetition, Repetition 1D: isometric — no correction
                sb.append("    float ").append(scaledVar).append(" = ").append(child.distVar).append(";\n");
            }
        }
        return new DEResult(scaledVar, child.winnerExpr);
    }

    private DEResult emitCSGDE(CSGNode csn, String posVar, StringBuilder sb, boolean full) {
        String cid = csn.id;
        boolean matNodes = full && hasMaterialNodes();

        DEResult left = emitDEBody(csn.getLeft(), posVar, sb, full);

        // Save left-side material ID before right subtree overwrites it
        if (matNodes) {
            sb.append("    int _matId_L_").append(cid).append(" = _matId;\n");
            sb.append("    _matId = -1;\n");
        }

        DEResult right = emitDEBody(csn.getRight(), posVar, sb, full);

        String dVar = "d_" + cid;
        String blendUniform = cid + "_blend";

        String leftD = left.distVar;
        String rightD = right.distVar;

        switch (csn.getOp()) {
            case UNION -> {
                sb.append("    float ").append(dVar).append(" = smin_graph(")
                  .append(leftD).append(", ").append(rightD).append(", ").append(blendUniform).append(");\n");
                if (full) {
                    String wVar = "w_" + cid;
                    sb.append("    int ").append(wVar).append(" = (").append(leftD)
                      .append(" <= ").append(rightD).append(") ? ")
                      .append(left.winnerExpr).append(" : ").append(right.winnerExpr).append(";\n");
                    if (matNodes) emitCSGMaterialPick(sb, cid, leftD + " <= " + rightD);
                    return new DEResult(dVar, wVar);
                }
                return new DEResult(dVar, null);
            }
            case INTERSECT -> {
                sb.append("    float ").append(dVar).append(" = smax_graph(")
                  .append(leftD).append(", ").append(rightD).append(", ").append(blendUniform).append(");\n");
                if (full) {
                    String wVar = "w_" + cid;
                    sb.append("    int ").append(wVar).append(" = (").append(leftD)
                      .append(" >= ").append(rightD).append(") ? ")
                      .append(left.winnerExpr).append(" : ").append(right.winnerExpr).append(";\n");
                    if (matNodes) emitCSGMaterialPick(sb, cid, leftD + " >= " + rightD);
                    return new DEResult(dVar, wVar);
                }
                return new DEResult(dVar, null);
            }
            case SUBTRACT -> {
                sb.append("    float ").append(dVar).append(" = smax_graph(")
                  .append(leftD).append(", -").append(rightD).append(", ").append(blendUniform).append(");\n");
                if (full) {
                    String wVar = "w_" + cid;
                    sb.append("    int ").append(wVar).append(" = (").append(leftD)
                      .append(" >= -").append(rightD).append(") ? ")
                      .append(left.winnerExpr).append(" : ").append(right.winnerExpr).append(";\n");
                    if (matNodes) emitCSGMaterialPick(sb, cid, leftD + " >= -" + rightD);
                    return new DEResult(dVar, wVar);
                }
                return new DEResult(dVar, null);
            }
            case MORPH -> {
                // mix(d1, d2, blend) — blend 0 = left, 1 = right
                sb.append("    float ").append(dVar).append(" = mix(")
                  .append(leftD).append(", ").append(rightD).append(", clamp(").append(blendUniform).append(", 0.0, 1.0));\n");
                if (full) {
                    // Blend coloring factors from both children proportionally
                    String leftFactors = resolveFactorsExpr(left);
                    String rightFactors = resolveFactorsExpr(right);
                    String morphGF = "gf_" + cid;
                    sb.append("    vec3 ").append(morphGF).append(" = mix(")
                      .append(leftFactors).append(", ").append(rightFactors)
                      .append(", clamp(").append(blendUniform).append(", 0.0, 1.0));\n");
                    // Winner still needed for non-morph ancestor CSG nodes
                    String wVar = "w_" + cid;
                    sb.append("    int ").append(wVar).append(" = (").append(blendUniform)
                      .append(" < 0.5) ? ").append(left.winnerExpr).append(" : ").append(right.winnerExpr).append(";\n");
                    // Blend material properties for morph (smooth interpolation)
                    if (matNodes) emitCSGMaterialMorph(sb, cid, blendUniform);
                    return new DEResult(dVar, wVar, morphGF);
                }
                return new DEResult(dVar, null);
            }
        }
        throw new IllegalStateException("Unknown CSG op: " + csn.getOp());
    }

    // ========================================================================
    // Uniform collection
    // ========================================================================

    private static void collectUniformsFromNode(GraphNode node, Map<String, Object> uniforms) {
        if (node instanceof PrimitiveNode pn) {
            String id = pn.getId();
            uniforms.put(id + "_sizeX", pn.getSizeX());
            uniforms.put(id + "_sizeY", pn.getSizeY());
            uniforms.put(id + "_sizeZ", pn.getSizeZ());
            uniforms.put(id + "_rounding", pn.getRounding());
            uniforms.put(id + "_shell", pn.getShell());
        } else if (node instanceof HybridNode hn) {
            collectHybridUniforms(hn, uniforms);
        } else if (node instanceof FractalNode fn) {
            AbstractFractalParams stored = fn.getFractalParams();
            if (stored != null) {
                emitFractalUniforms(uniforms, fn.id + "_", stored);
            } else {
                emitFractalUniforms(uniforms, fn.getFractalType(), fn.id + "_");
            }
        } else if (node instanceof EffectNode en) {
            String id = en.getId();
            uniforms.put(id + "_strength", en.getStrength());
            uniforms.put(id + "_time", en.getTime());
            uniforms.put(id + "_scale", en.getScale());
            // erosionType is baked into the GLSL (see emitEffectDE): a literal lets the
            // compiler drop the two noise families the node does not use, which is what
            // keeps a graph with twenty erosion nodes inside the driver's compile budget.
            if (en.getEffectType() == EffectNode.EffectType.CRYSTAL) uniforms.put(id + "_sharpness", en.getSharpness());
            collectUniformsFromNode(en.getChild(), uniforms);
        } else if (node instanceof TransformNode tn) {
            String id = tn.id;
            switch (tn.getMode()) {
                case STANDARD -> {
                    uniforms.put(id + "_offset", tn.getOffset().clone());
                    uniforms.put(id + "_rotX", (float) Math.toRadians(tn.getRotation()[0]));
                    uniforms.put(id + "_rotY", (float) Math.toRadians(tn.getRotation()[1]));
                    uniforms.put(id + "_rotZ", (float) Math.toRadians(tn.getRotation()[2]));
                    uniforms.put(id + "_scale", tn.getScale());
                }
                case MIRROR -> {
                    float[] axisVec = new float[3];
                    axisVec[tn.getAxis()] = 1.0f;
                    uniforms.put(id + "_mirrorAxis", axisVec);
                    uniforms.put(id + "_mirrorOffset", tn.getOffset()[tn.getAxis()]);
                }
                case TWIST, BEND, TAPER -> {
                    uniforms.put(id + "_axis", tn.getAxis());
                    uniforms.put(id + "_strength", tn.getScale());
                    uniforms.put(id + "_frequency", tn.getFrequency());
                    uniforms.put(id + "_offset", tn.getOffset()[0]);
                }
                case REPETITION -> {
                    uniforms.put(id + "_period", tn.getOffset().clone());
                }
                case REPETITION_1D -> {
                    uniforms.put(id + "_axis", tn.getAxis());
                    uniforms.put(id + "_period", tn.getOffset()[tn.getAxis()]);
                }
            }
            collectUniformsFromNode(tn.getChild(), uniforms);
        } else if (node instanceof MaterialNode mn) {
            // Material data flows through SSBO, not uniforms
            collectUniformsFromNode(mn.getChild(), uniforms);
        } else if (node instanceof CSGNode csn) {
            uniforms.put(csn.id + "_blend", csn.getBlend());
            collectUniformsFromNode(csn.getLeft(), uniforms);
            collectUniformsFromNode(csn.getRight(), uniforms);
        }
    }

    /**
     * Collect uniform values from an already-ID-assigned graph tree.
     * Use this for parameter-only updates (no recompilation needed).
     * Node IDs must have been assigned by a prior {@link #compile(GraphNode)} call.
     */
    public static Map<String, Object> collectUniformsStatic(GraphNode root) {
        Map<String, Object> uniforms = new LinkedHashMap<>();
        collectUniformsFromNode(root, uniforms);
        return uniforms;
    }

    /**
     * Collect material SSBO data from a graph tree (DFS order matching assignIds).
     * Returns a flat float array: 12 floats per MaterialNode, suitable for GL_SHADER_STORAGE_BUFFER.
     * Returns null if no MaterialNodes are present.
     */
    public static float[] collectMaterialSSBOData(GraphNode root) {
        List<MaterialNode> mats = new ArrayList<>();
        collectMaterialNodes(root, mats);
        if (mats.isEmpty()) return null;
        float[] data = new float[mats.size() * 12];
        for (int i = 0; i < mats.size(); i++) {
            MaterialNode mn = mats.get(i);
            int base = i * 12;
            data[base]     = mn.getMaterialType();
            data[base + 1] = mn.getColorMode();
            data[base + 2] = mn.getColorR();
            data[base + 3] = mn.getColorG();
            data[base + 4] = mn.getColorB();
            data[base + 5] = mn.getRoughness();
            data[base + 6] = mn.getMetallic();
            data[base + 7] = mn.getIor();
            data[base + 8] = mn.getEmission();
            // 9, 10, 11 = padding (0.0)
        }
        return data;
    }

    /** The graph's MaterialNodes in the order of their SSBO index (matId). */
    public static List<MaterialNode> materialNodes(GraphNode root) {
        List<MaterialNode> mats = new ArrayList<>();
        collectMaterialNodes(root, mats);
        return mats;
    }

    private static void collectMaterialNodes(GraphNode node, List<MaterialNode> result) {
        if (node instanceof MaterialNode mn) {
            result.add(mn);
            collectMaterialNodes(mn.getChild(), result);
        } else if (node instanceof TransformNode tn) {
            collectMaterialNodes(tn.getChild(), result);
        } else if (node instanceof EffectNode en) {
            collectMaterialNodes(en.getChild(), result);
        } else if (node instanceof CSGNode csn) {
            collectMaterialNodes(csn.getLeft(), result);
            collectMaterialNodes(csn.getRight(), result);
        }
        // FractalNode and PrimitiveNode are leaves — no children
    }

    // ========================================================================
    // Effect node support
    // ========================================================================

    private String generateEffectUniforms() {
        StringBuilder sb = new StringBuilder("// === Effect node uniforms ===\n");
        for (EffectInfo ei : effects) {
            String id = ei.id;
            sb.append("uniform float ").append(id).append("_strength;\n");
            sb.append("uniform float ").append(id).append("_time;\n");
            sb.append("uniform float ").append(id).append("_scale;\n");
            if (ei.node.getEffectType() == EffectNode.EffectType.CRYSTAL) sb.append("uniform float ").append(id).append("_sharpness;\n");
        }
        sb.append("\n");
        return sb.toString();
    }

    private DEResult emitEffectDE(EffectNode en, String posVar, StringBuilder sb, boolean full) {
        DEResult child = emitDEBody(en.getChild(), posVar, sb, full);
        String eid = en.id;
        String dVar = child.distVar();

        // Emit displacement with proximity gating inside a { } scope
        sb.append("    { // Effect ").append(eid).append(" (").append(en.getEffectType()).append(")\n");

        // DE and DE_simple get the same displacement. The *LightP() variants in common.glsl
        // are a cheaper noise (fewer octaves, other offsets, no hydraulic warp) and describe
        // a different surface; using them for DE_simple meant normals were the gradient of a
        // surface the eye ray never hit, shadow rays started inside it and AO darkened at
        // random. On Albedo 0.39 the two surfaces differed by as much as the land relief:
        // a golf-ball ocean, dark fringes along every coast near the terminator. The extra
        // cost is paid back by baking the erosion type as a literal (below), which lets the
        // compiler drop the two noise families the node does not use; making the light
        // variants full in common.glsl instead pushed every built-in shader, which already
        // takes 7-10 s to compile here, past the NVIDIA compiler's limit (C9999).
        switch (en.getEffectType()) {
            case EROSION -> {
                sb.append("      float _emaxD = erosionMaxDisplacementP(")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale);\n");
                sb.append("      if (").append(dVar).append(" < _emaxD + 0.1) ");
                sb.append(dVar).append(" += getErosionDisplacementP(")
                  .append(posVar).append(", ")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale, ")
                  .append(en.getErosionType()).append(");\n");
            }
            case CRYSTAL -> {
                sb.append("      float _cmaxD = crystalMaxDisplacementP(")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale);\n");
                sb.append("      if (").append(dVar).append(" < _cmaxD + 0.1) ");
                sb.append(dVar).append(" += getCrystalDisplacementP(")
                  .append(posVar).append(", ")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale, ")
                  .append(eid).append("_sharpness);\n");
            }
            case MOSS -> {
                sb.append("      float _mmaxD = mossMaxDisplacementP(")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale);\n");
                sb.append("      if (").append(dVar).append(" < _mmaxD + 0.1) ");
                sb.append(dVar).append(" += getMossDisplacementP(")
                  .append(posVar).append(", ")
                  .append(eid).append("_strength, ")
                  .append(eid).append("_time, ")
                  .append(eid).append("_scale);\n");
            }
        }

        sb.append("    }\n");

        // Effect doesn't change coloring — pass through child's winner/factors
        return new DEResult(dVar, child.winnerExpr(), child.factorsExpr());
    }

    // ========================================================================
    // Material node support
    // ========================================================================

    private String generateMaterialSSBODeclaration() {
        return """
            // === Material SSBO ===
            struct MaterialData {
                float type;       // int packed as float: -1=global, 0=Lambertian, 1=Metallic, 2=Glass
                float colorMode;  // 0=palette, 1=solid, 2=tint
                float albedoR, albedoG, albedoB;
                float roughness, metallic, ior, emission;
                float _pad0, _pad1, _pad2;
            };

            layout(std430, binding = 6) readonly buffer MaterialBuffer {
                MaterialData materials[];
            };

            """;
    }

    private DEResult emitMaterialDE(MaterialNode mn, String posVar, StringBuilder sb, boolean full) {
        DEResult child = emitDEBody(mn.getChild(), posVar, sb, full);
        if (full) {
            // Find this material's SSBO index
            int index = -1;
            for (MaterialInfo mi : materials) {
                if (mi.node == mn) { index = mi.index; break; }
            }
            sb.append("    _matId = ").append(index).append("; // ").append(mn.id).append("\n");
        }
        if (mn.isHideFromCamera()) {
            // not there for the eye's rays nor the sun's: as far as anything can be, so that no union
            // picks it; there for a ray that has bounced (it finds the light by chance, weighted
            // against the draw) and for the one drawn toward it (sampleEmitter)
            String hidden = "_hid_" + mn.id;
            sb.append("    float ").append(hidden).append(" = gRayKind != RAY_BOUNCED ? 1e10 : ")
              .append(child.distVar()).append(";\n");
            return new DEResult(hidden, child.winnerExpr(), child.factorsExpr());
        }
        return new DEResult(child.distVar(), child.winnerExpr(), child.factorsExpr());
    }

    /**
     * Emit material pick for Union/Intersect/Subtract CSG: winner takes all.
     * Left-side matId was saved before right subtree ran. Current _matId holds right side.
     */
    private void emitCSGMaterialPick(StringBuilder sb, String cid, String leftWinsCond) {
        sb.append("    if (").append(leftWinsCond).append(") _matId = _matId_L_").append(cid).append(";\n");
    }

    /**
     * Emit material pick for Morph CSG: snap at blend=0.5.
     * Left-side matId was saved before right subtree ran. Current _matId holds right side.
     */
    private void emitCSGMaterialMorph(StringBuilder sb, String cid, String blendUniform) {
        sb.append("    _matId = (").append(blendUniform).append(" < 0.5) ? _matId_L_").append(cid).append(" : _matId;\n");
    }

    // ========================================================================
    // Primitive node support
    // ========================================================================

    private DEResult emitPrimitiveDE(PrimitiveNode pn, String posVar, StringBuilder sb, boolean full) {
        String prefix = pn.id;
        int leafIdx = leafIndex(pn);
        String dVar = prefix + "_d";

        if (full) {
            String tVar = prefix + "_t";
            sb.append("    ").append(prefix).append("_OrbitTrap ").append(tVar).append(";\n");
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE(").append(posVar).append(", ").append(tVar).append(");\n");
        } else {
            sb.append("    float ").append(dVar).append(" = ").append(prefix)
              .append("_DE_simple(").append(posVar).append(");\n");
        }
        return new DEResult(dVar, String.valueOf(leafIdx));
    }

    // ========================================================================
    // Hybrid chains
    // ========================================================================
    // A CSG node combines two finished distance fields. A hybrid composes the maps
    // themselves: one loop, the steps applied in order, so the orbit is taken under
    // the composition. Every step carries its own derivative update, which is what
    // keeps the result a usable distance estimator.

    private String generateHybridGLSL(HybridNode hn, String p) {
        StringBuilder sb = new StringBuilder();
        List<HybridNode.Step> steps = hn.getSteps();

        sb.append("uniform int ").append(p).append("_maxIterations;\n");
        sb.append("uniform float ").append(p).append("_bailout;\n");
        sb.append("uniform vec3 ").append(p).append("_juliaC;\n");
        for (int i = 0; i < steps.size(); i++) {
            String u = p + "_s" + i + "_";
            for (String decl : stepUniforms(steps.get(i).getType())) {
                sb.append("uniform ").append(decl.replace("$", u)).append(";\n");
            }
        }
        sb.append("\n");

        sb.append("struct ").append(p).append("_OrbitTrap {\n")
          .append("    float minDist;\n    float planeX;\n    float planeY;\n    float planeZ;\n")
          .append("    float escapeR;\n    int iterations;\n};\n\n");

        // One shared chain body, so DE and DE_simple cannot drift apart. The iteration
        // index is passed in for the steps that depend on it: per-iteration rotation,
        // and any step gated to a range of iterations.
        // A chain whose steps add solids carries two more numbers: the distance to the
        // nearest of them, and the term that keeps it a lower bound through inversions
        // (see ADD_SHAPE). A chain without any is emitted exactly as it always was.
        boolean shapes = steps.stream().anyMatch(s -> s.getType().addsShape());
        boolean onlyShapes = shapes && hn.getDeMode() == HybridNode.DEMode.SHAPES;
        String shapeArgs = shapes ? ", sh, ac" : "";
        String shapeVars = shapes ? "    float sh = 1e10;\n    float ac = 0.0;\n" : "";
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).getType() == HybridNode.StepType.BRANCHES) sb.append(BRANCHES_FUNCTIONS.formatted(p + "_s" + i + "_"));
        }
        sb.append("void ").append(p).append("_chain(inout vec3 z, inout float dr, vec3 c, int i")
          .append(shapes ? ", inout float sh, inout float ac" : "").append(") {\n");
        for (int i = 0; i < steps.size(); i++) {
            HybridNode.Step st = steps.get(i);
            String body = stepBody(st, p + "_s" + i + "_", shapes);
            if (st.isGated()) {
                // Baked in rather than a uniform: the gate decides which code runs on
                // which pass, and the editor treats it as a structural edit.
                String cond = "i >= " + st.getIterStart() + " && i < " + st.getIterEnd();
                if (st.getIterEvery() != 1) {
                    cond += " && ((i - " + st.getIterStart() + ") % " + st.getIterEvery() + ") == 0";
                }
                body = "    if (" + cond + ") {\n" + body.indent(4) + "    }\n";
            }
            sb.append(body);
        }
        sb.append("}\n\n");

        String iterBound = p + "_maxIterations + gExtraIterations";
        String seed = "vec3 c = (dot(" + p + "_juliaC, " + p + "_juliaC) > 0.0001) ? " + p + "_juliaC : pos;\n";
        // Escape-time uses the radius at which the orbit escaped, captured at the top of
        // the loop exactly as the stand-alone shaders do. An IFS estimator instead needs
        // the radius of the final orbit point: when the loop ends by exhausting its
        // iterations rather than by escaping, those are different values, and using the
        // loop-top one makes the estimator disagree with the formula it should reproduce.
        String finalR = (hn.getDeMode() == HybridNode.DEMode.LOG) ? "" : "    r = length(z);\n";
        String deExpr = switch (hn.getDeMode()) {
            case LOG -> "0.5 * log(r) * r / dr";
            case LINEAR -> "r / max(abs(dr), 1e-9)";
            // Knighty's estimator for the pseudo-Kleinian: the distance of the final
            // orbit point to a plane, divided by the accumulated stretch. Orbits under
            // that fold never escape, so an escape radius means nothing to them. The
            // stand-alone pseudokleinian.glsl starts its stretch at 1.5 rather than 1
            // as a safety margin; the same margin is folded into the constant here.
            case PLANE -> "abs(z.z + 0.1) / (3.0 * max(abs(dr), 1e-9))";
            case SHAPES -> onlyShapes ? "sh" : "r / max(abs(dr), 1e-9)";
        };
        if (shapes && !onlyShapes) deExpr = "min(sh, " + deExpr + ")";

        sb.append("float ").append(p).append("_DE_simple(vec3 pos) {\n")
          .append("    vec3 z = pos;\n    ").append(seed)
          .append("    float dr = 1.0;\n    float r = 0.0;\n").append(shapeVars)
          .append("    for (int i = 0; i < ").append(iterBound).append("; i++) {\n")
          .append("        r = length(z);\n")
          .append("        if (r > ").append(p).append("_bailout) break;\n")
          .append("        ").append(p).append("_chain(z, dr, c, i").append(shapeArgs).append(");\n")
          .append("    }\n")
          .append(finalR)
          .append("    float de = ").append(deExpr).append(";\n")
          .append("    float rPos = length(pos);\n")
          .append("    if (rPos > 2.0 * ").append(p).append("_bailout) de = min(de, rPos - ").append(p).append("_bailout);\n")
          .append("    return de;\n}\n\n");

        sb.append("float ").append(p).append("_DE(vec3 pos, out ").append(p).append("_OrbitTrap trap) {\n")
          .append("    vec3 z = pos;\n    ").append(seed)
          .append("    float dr = 1.0;\n    float r = 0.0;\n").append(shapeVars)
          .append("    trap.minDist = 1e10;\n    trap.planeX = 0.0;\n")
          .append("    trap.planeY = 0.0;\n    trap.planeZ = 0.0;\n")
          .append("    trap.escapeR = 0.0;\n    trap.iterations = 0;\n")
          .append("    for (int i = 0; i < ").append(iterBound).append("; i++) {\n")
          .append("        r = length(z);\n")
          .append("        if (r > ").append(p).append("_bailout) break;\n")
          .append(onlyShapes ? "        float _before = sh;\n" : "")
          .append("        ").append(p).append("_chain(z, dr, c, i").append(shapeArgs).append(");\n")
          // The colour of a solid is that of the pass that put it there, not of the last one.
          .append(onlyShapes ? "        if (sh >= _before) continue;\n" : "")
          .append("        trap.minDist = min(trap.minDist, length(z));\n")
          .append("        vec3 _zd = normalize(z + vec3(1e-9));\n")
          .append("        trap.planeX = _zd.x;\n")
          .append("        trap.planeY = _zd.y;\n")
          .append("        trap.planeZ = _zd.z;\n")
          .append("        trap.iterations = i + 1;\n")
          .append("    }\n")
          .append("    trap.escapeR = r;\n")
          .append(finalR)
          .append("    float de = ").append(deExpr).append(";\n")
          .append("    float rPos = length(pos);\n")
          .append("    if (rPos > 2.0 * ").append(p).append("_bailout) de = min(de, rPos - ").append(p).append("_bailout);\n")
          .append("    return de;\n}\n\n");

        sb.append("vec3 ").append(p).append("_getFactors(").append(p).append("_OrbitTrap trap) {\n")
          .append("    float _n = float(max(trap.iterations, 1));\n")
          .append("    float _az = atan(trap.planeY, trap.planeX) / 6.2831853 + 0.5;\n")
          .append("    float _el = acos(clamp(trap.planeZ, -1.0, 1.0)) / 3.1415927;\n")
          .append("    float structural = 1.0 - exp(-trap.minDist * 0.22);\n")
          .append("    float _sm = _n;\n")
          .append("    if (trap.escapeR > 1.0001) {\n")
          .append("        float _lb = log(max(").append(p).append("_bailout, 1.0001));\n")
          .append("        _sm = _n - log2(max(log(trap.escapeR) / _lb, 1e-6));\n")
          .append("    }\n")
          .append("    float iterNorm = clamp(_sm / float(max(")
          .append(p).append("_maxIterations + gExtraIterations, 1)), 0.0, 1.0);\n")
          .append("    float flow = fract(_az + _el * 0.35 + iterNorm * 0.6);\n")
          .append("    return vec3(structural, flow, iterNorm);\n}\n");

        return sb.toString();
    }

    /** Uniform declarations a step type needs, with "$" standing for the per-step
     *  prefix. The same table drives {@link #collectHybridUniforms}, so a step cannot
     *  declare a uniform it never receives a value for. */
    public static List<String> stepUniforms(HybridNode.StepType t) {
        return switch (t) {
            case BULB, BULB_COSINE, COMPLEX_POWER -> List.of("float $power");
            case RIEMANN -> List.of("float $power", "float $scale");
            case QUAT_SQUARE, BRISTOR, BENESI_MAG, ADD_C -> List.of();
            case BOX_FOLD, AMAZING_SURF -> List.of("float $foldLimit", "float $minRadius", "float $fixedRadius", "float $scale");
            case BOX_FOLD_ONLY -> List.of("float $foldLimit");
            case SPHERE_FOLD -> List.of("float $minRadius", "float $fixedRadius");
            case ABOX_MOD -> List.of("vec3 $offset", "float $minRadius", "float $fixedRadius", "float $scale");
            case KLEINIAN_FOLD -> List.of("vec3 $offset", "float $radius");
            case MENGER_FOLD, SIERPINSKI_FOLD, OCTA_FOLD, ICOSA_FOLD, BENESI_FOLD, SCALE -> List.of("float $scale", "vec3 $offset");
            case ABS_FOLD -> List.of("vec3 $offset");
            case PLANE_FOLD -> List.of("vec3 $normal", "float $dist");
            case ROTATIONAL_FOLD -> List.of("int $count");
            case KALI_FOLD -> List.of("float $radius", "vec3 $offset");
            case SPHERE_INVERT -> List.of("float $radius");
            case HONEYCOMB -> List.of("vec3 $ball", "float $beam", "float $joint");
            case KLEIN_GROUP -> List.of("float $scale", "float $dist", "float $spaceX", "float $spaceZ");
            case MIRROR_BALL, INVERT_AT, SHAPE_BALL -> List.of("vec3 $offset", "float $radius");
            case SHAPE_PIPE -> List.of("vec3 $normal", "float $minRadius");
            case SHAPE_BOX -> List.of("vec3 $offset", "float $minRadius");
            case SHELL_FOLD -> List.of("float $radius", "float $scale");
            case TILE_FOLD -> List.of("vec3 $offset");
            case SMOOTH_FOLD -> List.of("float $foldLimit");
            case BRANCHES -> List.of("vec4 $turn", "vec4 $stem", "vec4 $side", "vec4 $limb", "vec4 $whorl", "vec4 $hull", "vec4 $bend", "int $count");
            case ROTATE -> List.of("mat3 $rot");
            case ROTATE_ITER -> List.of("vec3 $rotIter");
            case TWIST -> List.of("float $twist");
        };
    }

    /** The Mandelbox sphere fold, shared by every step that contains one. */
    private static final String SPHERE_FOLD_BODY = """
            float _r2 = dot(z, z);
            float _mn = %1$sminRadius * %1$sminRadius;
            float _fx = %1$sfixedRadius * %1$sfixedRadius;
            if (_r2 < _mn) { float _f = _fx / _mn; z = z * _f; dr = dr * _f; }
            else if (_r2 < _fx) { float _f = _fx / _r2; z = z * _f; dr = dr * _f; }
            """;

    /** Scale about the origin and pull towards the offset — the IFS contraction that
     *  ends every KIFS fold. */
    private static final String IFS_SCALE_BODY = """
            float _s = %1$sscale;
            vec3 _o = %1$soffset;
            z = z * _s - _o * (_s - 1.0);
            dr = dr * abs(_s);
            """;

    /** Plane coordinates (u, v) around one axis and the write-back, for the steps that
     *  act in the plane perpendicular to an axis. */
    private static String planeRead(int axis) {
        return switch (axis) {
            case 0 -> "vec2 _pq = z.yz;";
            case 1 -> "vec2 _pq = z.zx;";
            default -> "vec2 _pq = z.xy;";
        };
    }

    private static String planeWrite(int axis) {
        return switch (axis) {
            case 0 -> "z = vec3(z.x, _pq.x, _pq.y);";
            case 1 -> "z = vec3(_pq.y, z.y, _pq.x);";
            default -> "z = vec3(_pq.x, _pq.y, z.z);";
        };
    }

    private static String axisComponent(int axis) {
        return switch (axis) { case 0 -> "z.x"; case 1 -> "z.y"; default -> "z.z"; };
    }

    /**
     * Adds a solid at distance _d of the point as it is now. Seen from the original point
     * that distance is divided by the stretch, dr, but only to first order: through an
     * inversion of ratio k a free ball of radius d' around the image of a point at rho from
     * the centre is a free ball of radius d with 1/d = 1/rho + k/d'. Every inversion therefore
     * adds dr/rho to a second accumulator, ac, and d = _d / (dr + ac * _d) is a true lower
     * bound however far the point is: a ray never steps over a beam, with no safety factor.
     */
    private static final String ADD_SHAPE = "    sh = min(sh, _d / max(dr + ac * max(_d, 0.0), 1e-9));\n";

    /** Inversion of z in the sphere (centre _c, square of the radius _rr), when _on holds. */
    private static String invertBody(boolean shapes) {
        return "    vec3 _q = z - _c;\n"
             + "    float _q2 = max(dot(_q, _q), 1e-12);\n"
             + "    if (_on) {\n"
             + "        float _k = _rr / _q2;\n"
             + "        z = _c + _q * _k;\n"
             + (shapes ? "        ac = ac + dr / sqrt(_q2);\n" : "")
             + "        dr = dr * _k;\n"
             + "    }\n";
    }

    /** The plane mirrors around a vertex of a honeycomb, and the direction of the edge that
     *  leaves it: tetrahedral, octahedral or icosahedral. */
    private static final String[] VERTEX_FOLD = {
        """
            if (z.x + z.y < 0.0) { float _t = -z.y; z.y = -z.x; z.x = _t; }
            if (z.x + z.z < 0.0) { float _t = -z.z; z.z = -z.x; z.x = _t; }
            if (z.y + z.z < 0.0) { float _t = -z.z; z.z = -z.y; z.y = _t; }
            if (z.x + z.y < 0.0) { float _t = -z.y; z.y = -z.x; z.x = _t; }
            const vec3 _u = vec3(0.57735027, 0.57735027, 0.57735027);
        """,
        """
            z = abs(z);
            if (z.x < z.y) { float _t = z.x; z.x = z.y; z.y = _t; }
            if (z.x < z.z) { float _t = z.x; z.x = z.z; z.z = _t; }
            const vec3 _u = vec3(1.0, 0.0, 0.0);
        """,
        """
            const vec3 _n1 = vec3(-0.809017, 0.309017, 0.5);
            const vec3 _n2 = vec3(0.309017, -0.5, 0.809017);
            z = abs(z);
            z = z - 2.0 * min(0.0, dot(z, _n1)) * _n1;
            z = abs(z);
            z = z - 2.0 * min(0.0, dot(z, _n2)) * _n2;
            z = abs(z);
            z = z - 2.0 * min(0.0, dot(z, _n1)) * _n1;
            z = abs(z);
            const vec3 _n3 = vec3(-0.5, 0.809017, -0.309017);
            z = z - 2.0 * min(0.0, dot(z, _n3)) * _n3;
            const vec3 _u = vec3(0.0, 0.85065081, 0.52573111);
        """};

    /**
     * The one curved mirror of the honeycomb {p, 3, r} seen from a vertex. A vertex sits at
     * the origin of the (stereographic or Poincare) picture, so the mirrors around it are
     * planes, and the mirror that cuts its edges in two is a sphere centred on their line.
     * Half an edge measures cos(phi) = cos(pi/p) sin(pi/r) / sin(pi/h), cos2(pi/h) = 1/4 +
     * cos2(pi/r). Under 1 the space is a 3-sphere and the honeycomb a 4D polytope; over 1
     * it is hyperbolic and the honeycomb endless inside the unit ball; at 1 it is flat.
     * Returns the centre along the edge, the radius, and the curvature (1, 0, -1).
     */
    static float[] honeycombMirror(double p, int cell) {
        double cr = Math.cos(Math.PI / (3 + Math.max(0, Math.min(2, cell)))), sr = Math.sqrt(1 - cr * cr);
        double sh = Math.sqrt(Math.max(1e-9, 0.75 - cr * cr));
        double c = Math.cos(Math.PI / Math.max(2.0, p)) * sr / sh;
        if (Math.abs(c - 1) < 1e-4) {   // flat: a sphere large enough to pass for a plane
            float far = 400f, half = 0.45f;
            return new float[]{far + half, far, 0f};
        }
        if (c < 1) {
            double t = Math.tan(Math.acos(Math.max(-1, c)) / 2);
            return new float[]{(float) ((t - 1 / t) / 2), (float) ((t + 1 / t) / 2), 1f};
        }
        double t = Math.sqrt((c - 1) / (c + 1));
        return new float[]{(float) ((t + 1 / t) / 2), (float) ((1 / t - t) / 2), -1f};
    }

    /**
     * What the Branches step calls, see {@link BranchShape}; everything here is seen from the tip,
     * the root being at (0, -1, 0). A stem: its distance. Hull: how far a point is from what holds
     * the whole shape, a flattened cone that bends with it. Limbs: the two branches nearest to a
     * point by their hulls, the point in the frame of each, and the distance to the others.
     */
    private static final String BRANCHES_FUNCTIONS = """
        float %1$sstemAt(vec3 p) {
            const vec3 _P = vec3(0.0, -1.0, 0.0);
            vec3 _u = %1$sturn.xyz;
            float _w = %1$sturn.w;
            vec3 _t = %1$sstem.xyz;
            float _lq = %1$slimb.x;
            float _r = max(length(p), 1e-9);
            float _kr = log(_r) / _lq;
            float _pu = dot(p, _u);
            vec3 _pc = cross(_u, p);
            bool _curled = %1$sside.w > 0.5;
            float _k1 = 0.0;
            float _k2 = 0.0;
            if (_curled) {
                vec3 _a0 = _P - _u * dot(_P, _u);
                float _phi = atan(-dot(_pc, _a0), dot(p, _a0));
                _k1 = (6.2831853 * floor((_kr * _w - _phi) / 6.2831853) + _phi) / _w;
                // The turn inside that one; from far outside the stem, the first turn it has at this bearing
                // (both would be before the root, and the root alone is further than the stem is).
                _k2 = _k1 + 6.2831853 / _w;
                if (_k2 < 0.0) _k2 -= 6.2831853 / _w * floor(_k2 * _w / 6.2831853);
            }
            float _d = _r;
            float _reach = _curled ? 0.25 * _t.y : _t.y;     // how far the stem follows its tangent
            int _arms = _curled ? 3 : 1;
            for (int _j = 0; _j < _arms; _j++) {
                float _k = _kr;
                if (_j == 1) _k = _k1;
                if (_j == 2) _k = _k2;
                _k = clamp(_k, 0.0, -30.0 / _lq);       // past that a whorl is 1e-13 of the shape, its size underflows
                float _e = exp(_k * _lq);
                float _c = cos(_k * _w);
                float _s = sin(_k * _w);
                vec3 _v = (p * _c - _pc * _s + _u * (_pu * (1.0 - _c))) / _e - _P;
                float _h = clamp(dot(_v, _t), -min(_reach, _k * %1$sstem.w), _reach);
                _d = min(_d, (length(_v - _t * _h) - %1$swhorl.w) * _e);
            }
            return _d;
        }

        float %1$shullAt(vec3 b) {
            float _h = clamp(b.y, 0.0, 1.0);
            float _rx = mix(%1$shull.x, %1$shull.y, _h);
            float _rz = mix(%1$shull.z, %1$shull.w, _h);
            vec3 _v = vec3(b.x, b.y - _h, b.z - (%1$sbend.x + _h * (%1$sbend.y + _h * %1$sbend.z)));
            vec3 _a = vec3(_v.x / _rx, _v.y / min(_rx, _rz), _v.z / _rz);
            vec3 _b = vec3(_a.x / _rx, _a.y / min(_rx, _rz), _a.z / _rz);
            float _k = length(_a);
            return _k * (_k - 1.0) / max(length(_b), 1e-9);
        }

        float %1$slimbsAt(vec3 p, out vec3 q1, out float s1, out vec3 q2, out float s2, out float d2, out float rest) {
            const vec3 _P = vec3(0.0, -1.0, 0.0);
            vec3 _u = %1$sturn.xyz;
            float _w = %1$sturn.w;
            vec3 _t = %1$sstem.xyz;
            float _lq = %1$slimb.x;
            float _se = %1$slimb.y;
            float _r = max(length(p), 1e-9);
            float _kr = log(_r) / _lq;
            float _pu = dot(p, _u);
            vec3 _pc = cross(_u, p);
            float _c0 = cos(_kr * _w);
            float _s0 = sin(_kr * _w);
            vec3 _v0 = (p * _c0 - _pc * _s0 + _u * (_pu * (1.0 - _c0))) / _r - _P;
            float _h0 = dot(_v0, _t);
            float _f = _h0 - length(_v0 - _t * _h0) * %1$slimb.z / max(%1$slimb.w, 0.1);
            float _kb = _kr + log(max(1.0 - _f * _t.y, 0.05)) / _lq;
            float _first = max(floor(_kb - 0.5 * %1$sbend.w + 1.0), %1$swhorl.z);
            vec3 _e1 = %1$sside.xyz;
            vec3 _e2 = cross(_e1, _t);
            float d1 = 1e9;
            d2 = 1e9;
            rest = 1e9;
            q1 = p;
            q2 = p;
            s1 = 1.0;
            s2 = 1.0;
            int _whorls = int(%1$sbend.w);
            int _pair = (%1$scount == 1) ? 1 : 2;
            for (int _j = 0; _j < _whorls; _j++) {
                float _k = _first + float(_j);
                float _e = exp(_k * _lq);
                float _c = cos(_k * _w);
                float _s = sin(_k * _w);
                vec3 _v = (p * _c - _pc * _s + _u * (_pu * (1.0 - _c))) / _e - _P;
                float _a = dot(_v, _t);
                float _x = dot(_v, _e1);
                float _y = dot(_v, _e2);
                float _nx = -abs(_x);
                float _ny = _y;
                if (%1$scount == 2) {
                    _x = abs(_x);
                } else {
                    float _sec = 6.2831853 / float(%1$scount);
                    float _g = atan(_y, _x);
                    _g = _g - _sec * floor(_g / _sec + 0.5);
                    float _l = sqrt(_x * _x + _y * _y);
                    _x = _l * cos(_g);
                    _y = _l * sin(_g);
                    float _m = (_y < 0.0) ? -1.0 : 1.0;
                    _nx = _x * %1$swhorl.x + _m * _y * %1$swhorl.y;
                    _ny = _y * %1$swhorl.x - _m * _x * %1$swhorl.y;
                }
                for (int _i = 0; _i < _pair; _i++) {
                    float _xi = (_i == 0) ? _x : _nx;
                    float _yi = (_i == 0) ? _y : _ny;
                    vec3 _b = vec3(%1$slimb.z * _xi - %1$slimb.w * _a, %1$slimb.w * _xi + %1$slimb.z * _a, _yi) / _se;
                    float _sb = _se * _e;
                    float _n = %1$shullAt(_b) * _sb;
                    if (_n < d1) {
                        rest = min(rest, max(d2, 0.05 * s2));
                        d2 = d1;
                        q2 = q1;
                        s2 = s1;
                        d1 = _n;
                        q1 = _b + _P;
                        s1 = _sb;
                    } else if (_n < d2) {
                        rest = min(rest, max(d2, 0.05 * s2));
                        d2 = _n;
                        q2 = _b + _P;
                        s2 = _sb;
                    } else {
                        rest = min(rest, max(_n, 0.05 * _sb));
                    }
                }
            }
            return d1;
        }

        float %1$sinside(vec3 q) {
            vec3 _q1;
            vec3 _q2;
            float _s1;
            float _s2;
            float _d2;
            float _rest;
            float _d = %1$slimbsAt(q, _q1, _s1, _q2, _s2, _d2, _rest);
            return min(%1$sstemAt(q), _d);
        }

        """;

    /**
     * The Branches step. A chain follows one point, so the step adds the stem, then hands the point
     * to one branch; the others bound the distance. Where two branches reach for the point, the one
     * whose own stem or branches come nearest has it: judged by their hulls alone, half of the
     * leaflets of a fern were cut where its fronds overlap, against one in twenty-five.
     */
    private static final String BRANCHES_BODY = """
        {
            vec3 _p = (z - vec3(0.0, 1.0, 0.0)) * 0.5;
            float _d = %1$sstemAt(_p) * 2.0;
        """ + ADD_SHAPE + """
            vec3 _q1;
            vec3 _q2;
            float _s1;
            float _s2;
            float _d2;
            float _rest;
            float _d1 = %1$slimbsAt(_p, _q1, _s1, _q2, _s2, _d2, _rest);
            float _other = _d2;
            if (_d2 < 0.25 * _s2) {
                float _g1 = %1$sinside(_q1) * _s1;
                float _g2 = %1$sinside(_q2) * _s2;
                _other = max(_g1, _g2);
                if (_g2 < _g1) {
                    _q1 = _q2;
                    float _swap = _s1;
                    _s1 = _s2;
                    _s2 = _swap;
                }
            }
            _d = min(_rest, max(_other, 0.05 * _s2)) * 2.0;
        """ + ADD_SHAPE + """
            z = _q1 * 2.0 + vec3(0.0, 1.0, 0.0);
            dr = dr / _s1;
        }
        """;

    /** Where the curved mirror cuts the edge that leaves the origin. */
    private static float honeycombHalfEdge(HybridNode.Step st) {
        float[] m = honeycombMirror(st.getPower(), st.getAxis());
        return m[2] > 0.5f ? m[0] + m[1] : m[0] - m[1];
    }

    /** GLSL for one step. Local names are underscore-prefixed and block-scoped so
     *  repeated steps in a chain cannot collide. "shapes" says whether the chain carries
     *  the two accumulators of ADD_SHAPE. */
    private static String stepBody(HybridNode.Step st, String u, boolean shapes) {
        return switch (st.getType()) {
            case BULB -> ("""
                {
                    float _r = length(z);
                    if (_r > 1e-8) {
                        float _p = %1$spower;
                        float _th = acos(clamp(z.z / _r, -1.0, 1.0)) * _p;
                        float _ph = atan(z.y, z.x) * _p;
                        float _zr = pow(_r, _p);
                        dr = pow(_r, _p - 1.0) * _p * dr;
                        z = _zr * vec3(sin(_th) * cos(_ph), sin(_th) * sin(_ph), cos(_th));
                    }
                }
                """).formatted(u).indent(4);
            // Nylander's other convention: the polar angle is measured from the XY plane
            // (asin) instead of from the Z axis (acos). Same power, a different bulb.
            case BULB_COSINE -> ("""
                {
                    float _r = length(z);
                    if (_r > 1e-8) {
                        float _p = %1$spower;
                        float _ph = atan(z.y, z.x) * _p;
                        float _th = asin(clamp(z.z / _r, -1.0, 1.0)) * _p;
                        float _zr = pow(_r, _p);
                        dr = pow(_r, _p - 1.0) * _p * dr;
                        z = _zr * vec3(cos(_th) * cos(_ph), cos(_th) * sin(_ph), sin(_th));
                    }
                }
                """).formatted(u).indent(4);
            // (x + yi + zj)^2 with the k part dropped — the w = 0 slice of the quaternion
            // square, which is also the 3D slice of the bicomplex Tetrabrot.
            case QUAT_SQUARE -> """
                {
                    float _r = length(z);
                    dr = 2.0 * _r * dr;
                    z = vec3(z.x * z.x - z.y * z.y - z.z * z.z, 2.0 * z.x * z.y, 2.0 * z.x * z.z);
                }
                """.indent(4);
            // Same as the stand-alone bristorbrot.glsl, minus the +1 that ADD_C supplies.
            case BRISTOR -> """
                {
                    float _r = length(z);
                    dr = 2.0 * _r * dr;
                    z = vec3(z.x * z.x - z.y * z.y - z.z * z.z, 2.0 * z.x * z.y, -2.0 * z.x * z.z);
                }
                """.indent(4);
            // Benesi's quadratic "mag transform": x^2 - y^2 - z^2 on X, and the YZ plane
            // gets its angle doubled with the 2*x*rho magnitude of a complex square.
            case BENESI_MAG -> """
                {
                    float _r = length(z);
                    vec3 _q = z * z;
                    float _yz = _q.y + _q.z;
                    float _t = (_yz > 0.0) ? 2.0 * z.x / sqrt(_yz) : 1.0;
                    dr = 2.0 * _r * dr;
                    z = vec3(_q.x - _q.y - _q.z, 2.0 * _t * z.y * z.z, _t * (_q.y - _q.z));
                }
                """.indent(4);
            // msltoe's Riemann sphere: project the direction stereographically, fold the
            // plane with |sin|, project back, and raise the radius to the power. The
            // plane frequency is the scale parameter.
            case RIEMANN -> ("""
                {
                    float _r = length(z);
                    if (_r > 1e-8) {
                        vec3 _u = z / _r;
                        float _q = %1$sscale / max(1.0 - _u.z, 1e-6);
                        float _s = abs(sin(3.1415927 * _u.x * _q));
                        float _t = abs(sin(3.1415927 * _u.y * _q));
                        float _d = 1.0 + _s * _s + _t * _t;
                        float _p = %1$spower;
                        dr = pow(_r, _p - 1.0) * _p * dr;
                        z = vec3(2.0 * _s, 2.0 * _t, _d - 2.0) * (pow(_r, _p) / _d);
                    }
                }
                """).formatted(u).indent(4);
            // z^p on the complex XY plane; Z passes through, so alone this extrudes a 2D
            // Julia set along Z. A Twist or Rotate per Iteration before it bends the stack.
            case COMPLEX_POWER -> String.join("\n",
                    "{",
                    "    " + planeRead(st.getAxis()),
                    "    float _rr = length(_pq);",
                    "    if (_rr > 1e-8) {",
                    "        float _p = " + u + "power;",
                    "        float _a = atan(_pq.y, _pq.x) * _p;",
                    "        float _rp = pow(_rr, _p);",
                    "        dr = pow(_rr, _p - 1.0) * _p * dr;",
                    "        _pq = vec2(_rp * cos(_a), _rp * sin(_a));",
                    "        " + planeWrite(st.getAxis()),
                    "    }",
                    "}", "").indent(4);
            case BOX_FOLD -> ("""
                {
                    float _L = %1$sfoldLimit;
                    z = clamp(z, -_L, _L) * 2.0 - z;
                    float _r2 = dot(z, z);
                    float _mn = %1$sminRadius * %1$sminRadius;
                    float _fx = %1$sfixedRadius * %1$sfixedRadius;
                    if (_r2 < _mn) { float _f = _fx / _mn; z = z * _f; dr = dr * _f; }
                    else if (_r2 < _fx) { float _f = _fx / _r2; z = z * _f; dr = dr * _f; }
                    float _s = %1$sscale;
                    z = z * _s;
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            case MENGER_FOLD -> ("""
                {
                    z = abs(z);
                    if (z.x < z.y) { float _t = z.x; z.x = z.y; z.y = _t; }
                    if (z.x < z.z) { float _t = z.x; z.x = z.z; z.z = _t; }
                    if (z.y < z.z) { float _t = z.y; z.y = z.z; z.z = _t; }
                    float _s = %1$sscale;
                    vec3 _o = %1$soffset;
                    z = z * _s - _o * (_s - 1.0);
                    float _lim = -0.5 * _o.z * (_s - 1.0);
                    if (z.z < _lim) { z.z = z.z + _o.z * (_s - 1.0); }
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            case SIERPINSKI_FOLD -> ("""
                {
                    if (z.x + z.y < 0.0) { float _t = -z.y; z.y = -z.x; z.x = _t; }
                    if (z.x + z.z < 0.0) { float _t = -z.z; z.z = -z.x; z.x = _t; }
                    if (z.y + z.z < 0.0) { float _t = -z.z; z.z = -z.y; z.y = _t; }
                    float _s = %1$sscale;
                    vec3 _o = %1$soffset;
                    z = z * _s - _o * (_s - 1.0);
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            case ABS_FOLD -> ("""
                {
                    vec3 _o = %1$soffset;
                    z = abs(z + _o) - _o;
                }
                """).formatted(u).indent(4);
            case BOX_FOLD_ONLY -> ("""
                {
                    float _L = %1$sfoldLimit;
                    z = clamp(z, -_L, _L) * 2.0 - z;
                }
                """).formatted(u).indent(4);
            case SPHERE_FOLD -> ("{\n" + SPHERE_FOLD_BODY + "}\n").formatted(u).indent(4);
            // Kali's Amazing Surf: the Mandelbox step with no fold on Z, which is what
            // turns the box's cells into open sheets and shelves.
            case AMAZING_SURF -> ("""
                {
                    float _L = %1$sfoldLimit;
                    z = vec3(clamp(z.xy, -_L, _L) * 2.0 - z.xy, z.z);
                """ + SPHERE_FOLD_BODY + """
                    float _s = %1$sscale;
                    z = z * _s;
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            // Mandelbulber's ABoxMod: the box fold limit is a vector, one per axis. With
            // (1,1,1) it is the plain Mandelbox step.
            case ABOX_MOD -> ("""
                {
                    vec3 _o = abs(%1$soffset);
                    z = clamp(z, -_o, _o) * 2.0 - z;
                """ + SPHERE_FOLD_BODY + """
                    float _s = %1$sscale;
                    z = z * _s;
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            // The pseudo-Kleinian step: a per-axis box fold, then the interior of the
            // sphere r^2 < size is inverted outwards. A sphere fold with no inner radius.
            case KLEINIAN_FOLD -> ("""
                {
                    vec3 _o = abs(%1$soffset);
                    z = clamp(z, -_o, _o) * 2.0 - z;
                    float _r2 = max(dot(z, z), 1e-8);
                    float _k = max(%1$sradius / _r2, 1.0);
                    z = z * _k;
                    dr = dr * _k;
                }
                """).formatted(u).indent(4);
            // Knighty's octahedral fold: four reflections leave x >= |y| and x >= |z|.
            case OCTA_FOLD -> ("""
                {
                    if (z.x + z.y < 0.0) { float _t = -z.y; z.y = -z.x; z.x = _t; }
                    if (z.x + z.z < 0.0) { float _t = -z.z; z.z = -z.x; z.x = _t; }
                    if (z.x - z.y < 0.0) { float _t = z.y; z.y = z.x; z.x = _t; }
                    if (z.x - z.z < 0.0) { float _t = z.z; z.z = z.x; z.x = _t; }
                """ + IFS_SCALE_BODY + "}\n").formatted(u).indent(4);
            // Knighty's icosahedral fold: abs and reflections in two golden-ratio planes,
            // n1 = normalize(-phi, phi-1, 1) and n2 = normalize(1, -phi, phi+1).
            case ICOSA_FOLD -> ("""
                {
                    const vec3 _n1 = vec3(-0.809017, 0.309017, 0.5);
                    const vec3 _n2 = vec3(0.309017, -0.5, 0.809017);
                    z = abs(z);
                    z = z - 2.0 * min(0.0, dot(z, _n1)) * _n1;
                    z = abs(z);
                    z = z - 2.0 * min(0.0, dot(z, _n2)) * _n2;
                    z = abs(z);
                    z = z - 2.0 * min(0.0, dot(z, _n1)) * _n1;
                    z = abs(z);
                """ + IFS_SCALE_BODY + "}\n").formatted(u).indent(4);
            // One reflection: whatever lies below the plane (n, dist) is mirrored above it.
            // The generic conditional fold — a mirror on one axis is normal (1,0,0), dist 0.
            case PLANE_FOLD -> ("""
                {
                    vec3 _n = %1$snormal;
                    float _d = dot(z, _n) - %1$sdist;
                    if (_d < 0.0) z = z - 2.0 * _d * _n;
                }
                """).formatted(u).indent(4);
            // Fold the angle around one axis into a wedge of 2*pi/N, mirrored at its
            // half: N-fold dihedral symmetry, the kaleidoscope.
            case ROTATIONAL_FOLD -> String.join("\n",
                    "{",
                    "    float _n = float(max(" + u + "count, 1));",
                    "    float _w = 6.2831853 / _n;",
                    "    " + planeRead(st.getAxis()),
                    "    float _l = length(_pq);",
                    "    float _a = atan(_pq.y, _pq.x);",
                    "    _a = abs(mod(_a + 0.5 * _w, _w) - 0.5 * _w);",
                    "    _pq = _l * vec2(cos(_a), sin(_a));",
                    "    " + planeWrite(st.getAxis()),
                    "}", "").indent(4);
            // Benesi's T1: rotate so the body diagonal becomes the Z axis, abs, scale,
            // rotate back, subtract the offset. The rotation is orthogonal (rows checked),
            // so only the scale touches the derivative.
            case BENESI_FOLD -> ("""
                {
                    float _t = z.x * 0.8164966 - z.z * 0.5773503;
                    z = vec3((_t - z.y) * 0.7071068, (_t + z.y) * 0.7071068, z.x * 0.5773503 + z.z * 0.8164966);
                    z = abs(z);
                    float _s = %1$sscale;
                    z = z * _s;
                    dr = dr * abs(_s);
                    _t = (z.y + z.x) * 0.7071068;
                    z = vec3(z.z * 0.5773503 + _t * 0.8164966, (z.y - z.x) * 0.7071068, z.z * 0.8164966 - _t * 0.5773503);
                    z = z - %1$soffset;
                }
                """).formatted(u).indent(4);
            // The Kaliset: abs, invert in a sphere, subtract c. Abs Fold + Sphere Invert +
            // Scale would build it; it is here by name because it is a formula people ask for.
            case KALI_FOLD -> ("""
                {
                    z = abs(z);
                    float _r2 = max(dot(z, z), 1e-8);
                    float _k = (%1$sradius * %1$sradius) / _r2;
                    z = z * _k - %1$soffset;
                    dr = dr * _k;
                }
                """).formatted(u).indent(4);
            case ROTATE -> "    z = " + u + "rot * z;\n";
            // X, then Y, then Z, each by (angle per iteration) * i. Isometry: dr untouched.
            case ROTATE_ITER -> ("""
                {
                    vec3 _a = %1$srotIter * float(i);
                    float _cx = cos(_a.x), _sx = sin(_a.x);
                    float _cy = cos(_a.y), _sy = sin(_a.y);
                    float _cz = cos(_a.z), _sz = sin(_a.z);
                    z = vec3(z.x, _cx * z.y - _sx * z.z, _sx * z.y + _cx * z.z);
                    z = vec3(_cy * z.x + _sy * z.z, z.y, -_sy * z.x + _cy * z.z);
                    z = vec3(_cz * z.x - _sz * z.y, _sz * z.x + _cz * z.y, z.z);
                }
                """).formatted(u).indent(4);
            // Rotate the plane perpendicular to the axis by (twist * height). Not an
            // isometry: the shear grows with the distance from the axis, so the
            // derivative takes the bound 1 + |twist| * radius to stay conservative.
            case TWIST -> String.join("\n",
                    "{",
                    "    float _k = " + u + "twist;",
                    "    float _a = " + axisComponent(st.getAxis()) + " * _k;",
                    "    float _c = cos(_a), _sn = sin(_a);",
                    "    " + planeRead(st.getAxis()),
                    "    float _l = length(_pq);",
                    "    _pq = vec2(_c * _pq.x - _sn * _pq.y, _sn * _pq.x + _c * _pq.y);",
                    "    " + planeWrite(st.getAxis()),
                    "    dr = dr * (1.0 + abs(_k) * _l);",
                    "}", "").indent(4);
            case SCALE -> ("""
                {
                    float _s = %1$sscale;
                    z = z * _s + %1$soffset;
                    dr = dr * abs(_s);
                }
                """).formatted(u).indent(4);
            case SPHERE_INVERT -> ("""
                {
                    float _r2 = max(dot(z, z), 1e-8);
                    float _k = (%1$sradius * %1$sradius) / _r2;
                    z = z * _k;
                    dr = dr * _k;
                }
                """).formatted(u).indent(4);
            case HONEYCOMB -> ("{\n" + VERTEX_FOLD[st.getAxis()] + """
                    vec3 _m = %1$sball;
                    vec3 _c = _u * _m.x;
                    float _rr = _m.y * _m.y;
                    vec3 _p = z - _c;
                    bool _on = (_m.z > 0.5) ? (dot(_p, _p) > _rr) : (dot(_p, _p) < _rr);
                """ + invertBody(shapes) + """
                    float _z2 = dot(z, z);
                    float _along = max(dot(z, _u), 0.0);
                    float _w = 1.0 + _m.z * _z2;
                    float _d = length(z - _u * _along) - %1$sbeam * _w;
                    _d = min(_d, sqrt(_z2) - %1$sjoint * _w);
                """ + ADD_SHAPE + "}\n").formatted(u).indent(4);
            // Jos Leys and Knighty's estimator for the groups of Indra's Pearls: the point is
            // brought back into the strip 0 < y < a by the lattice of translations, turned
            // about the middle of the strip when above the line that separates its two halves,
            // then taken by the generator z -> 1/z. The floor and the ceiling of the strip are
            // the solid; the generators carry them into every bead.
            case KLEIN_GROUP -> ("""
                {
                    float _a = max(%1$sscale, 0.1);
                    float _b = %1$sdist;
                    float _bx = max(abs(%1$sspaceX), 0.05);
                    float _bz = max(abs(%1$sspaceZ), 0.05);
                    float _g = (_b < 0.0) ? -1.0 : 1.0;
                    float _x = z.x + _b / _a * z.y;
                    _x = mod(_x + _bx, 2.0 * _bx) - _bx;
                    z = vec3(_x - _b / _a * z.y, z.y, mod(z.z + _bz, 2.0 * _bz) - _bz);
                    float _e = z.x + _b * 0.5;
                    float _sg = (_e < 0.0) ? -1.0 : 1.0;
                    if (z.y >= _a * (0.5 + _g * 0.25 * _sg * (1.0 - exp(-3.2 * abs(_e))))) {
                        z = vec3(-_b - z.x, _a - z.y, -z.z);
                    }
                    float _d = min(z.y, _a - z.y);
                """ + ADD_SHAPE + """
                    float _r2 = max(dot(z, z), 1e-12);
                    ac = ac + dr / sqrt(_r2);
                    float _k = 1.0 / _r2;
                    z = vec3(-_b + z.x * _k, _a - z.y * _k, z.z * _k);
                    dr = dr * _k;
                }
                """).formatted(u).indent(4);
            // The mirror keeps the side the origin is on.
            case MIRROR_BALL -> ("""
                {
                    vec3 _c = %1$soffset;
                    float _rr = %1$sradius * %1$sradius;
                    vec3 _p = z - _c;
                    bool _on = (dot(_p, _p) < _rr) != (dot(_c, _c) < _rr);
                """ + invertBody(shapes) + "}\n").formatted(u).indent(4);
            case INVERT_AT -> ("""
                {
                    vec3 _c = %1$soffset;
                    float _rr = %1$sradius * %1$sradius;
                    bool _on = true;
                """ + invertBody(shapes) + "}\n").formatted(u).indent(4);
            // Mirrors at radius * ratio^n: a triangle wave on log(r). Conformal, so the
            // stretch is the ratio of the radii.
            case SHELL_FOLD -> ("""
                {
                    float _r = max(length(z), 1e-9);
                    float _l = log(max(abs(%1$sscale), 1.01));
                    float _t = mod(log(_r / %1$sradius) / _l, 2.0);
                    _t = 1.0 - abs(_t - 1.0);
                    float _k = %1$sradius * exp(_t * _l) / _r;
                    z = z * _k;
                """ + (shapes ? "    ac = ac + dr / _r;\n" : "") + """
                    dr = dr * _k;
                }
                """).formatted(u).indent(4);
            case TILE_FOLD -> ("""
                {
                    vec3 _o = abs(%1$soffset);
                    vec3 _L = max(_o, vec3(1e-3));
                    vec3 _t = _L - abs(mod(z + _L, 4.0 * _L) - 2.0 * _L);
                    z = vec3(_o.x > 1e-3 ? _t.x : z.x, _o.y > 1e-3 ? _t.y : z.y, _o.z > 1e-3 ? _t.z : z.z);
                }
                """).formatted(u).indent(4);
            // The box fold is 2 clamp(z, -L, L) - z; with z / sqrt(1 + (z/L)^2) for the clamp the
            // corner is round, and the slope still runs from 1 to -1, so dr stays as it is.
            case SMOOTH_FOLD -> ("""
                {
                    vec3 _q = z / %1$sfoldLimit;
                    vec3 _s = vec3(1.0 / sqrt(1.0 + _q.x * _q.x), 1.0 / sqrt(1.0 + _q.y * _q.y), 1.0 / sqrt(1.0 + _q.z * _q.z));
                    z = z * (2.0 * _s - vec3(1.0));
                }
                """).formatted(u).indent(4);
            case BRANCHES -> BRANCHES_BODY.formatted(u).indent(4);
            case SHAPE_BALL -> ("""
                {
                    float _d = length(z - %1$soffset) - %1$sradius;
                """ + ADD_SHAPE + "}\n").formatted(u).indent(4);
            case SHAPE_PIPE -> ("""
                {
                    vec3 _n = %1$snormal;
                    float _d = length(z - _n * dot(z, _n)) - %1$sminRadius;
                """ + ADD_SHAPE + "}\n").formatted(u).indent(4);
            case SHAPE_BOX -> ("""
                {
                    vec3 _e = abs(z) - abs(%1$soffset);
                    float _d = length(max(_e, vec3(0.0))) + min(max(_e.x, max(_e.y, _e.z)), 0.0) - %1$sminRadius;
                """ + ADD_SHAPE + "}\n").formatted(u).indent(4);
            // z += c is what turns an IFS into an escape-time set; the matching +1 on
            // the derivative comes from d(pos)/d(pos) in Mandelbrot mode, and is left
            // in place in Julia mode where it only makes the estimate conservative.
            case ADD_C -> "    z = z + c;\n    dr = dr + 1.0;\n";
        };
    }

    private static void collectHybridUniforms(HybridNode hn, Map<String, Object> uniforms) {
        String id = hn.getId();
        uniforms.put(id + "_maxIterations", hn.getMaxIterations());
        uniforms.put(id + "_bailout", hn.getBailout());
        uniforms.put(id + "_juliaC", new float[]{hn.getJuliaCx(), hn.getJuliaCy(), hn.getJuliaCz()});
        List<HybridNode.Step> steps = hn.getSteps();
        for (int i = 0; i < steps.size(); i++) {
            HybridNode.Step st = steps.get(i);
            String u = id + "_s" + i + "_";
            BranchShape branches = st.getType() == HybridNode.StepType.BRANCHES ? new BranchShape(st) : null;
            for (String decl : stepUniforms(st.getType())) {
                String name = decl.substring(decl.indexOf('$') + 1);
                uniforms.put(u + name, branches != null && !name.equals("count") ? branches.value(name) : stepUniformValue(st, name));
            }
        }
    }

    /** The value behind one of a step's uniforms, by the name used in {@link #stepUniforms}. */
    private static Object stepUniformValue(HybridNode.Step st, String name) {
        return switch (name) {
            case "ball" -> honeycombMirror(st.getPower(), st.getAxis());
            case "spaceX" -> st.getOffsetX();
            case "spaceZ" -> st.getOffsetZ();
            // In half edges, so that a honeycomb keeps its proportions when its symmetry changes.
            case "beam" -> st.getMinRadius() * honeycombHalfEdge(st);
            case "joint" -> st.getFixedRadius() * honeycombHalfEdge(st);
            case "power" -> st.getPower();
            case "scale" -> st.getScale();
            case "foldLimit" -> st.getFoldLimit();
            case "minRadius" -> st.getMinRadius();
            case "fixedRadius" -> st.getFixedRadius();
            case "radius" -> st.getRadius();
            case "dist" -> st.getDist();
            case "count" -> st.getCount();
            case "offset" -> new float[]{st.getOffsetX(), st.getOffsetY(), st.getOffsetZ()};
            case "normal" -> unitOrX(st.getOffsetX(), st.getOffsetY(), st.getOffsetZ());
            case "rot" -> eulerMatrix(st.getRotX(), st.getRotY(), st.getRotZ());
            case "rotIter" -> new float[]{
                    (float) Math.toRadians(st.getRotX()), (float) Math.toRadians(st.getRotY()),
                    (float) Math.toRadians(st.getRotZ())};
            case "twist" -> (float) Math.toRadians(st.getRotX());
            default -> throw new IllegalStateException("no value for hybrid step uniform " + name);
        };
    }

    /** Normalised, or the X axis when the vector is degenerate. */
    private static float[] unitOrX(float x, float y, float z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1e-6) return new float[]{1f, 0f, 0f};
        return new float[]{(float) (x / len), (float) (y / len), (float) (z / len)};
    }

    /** R = Rz * Ry * Rx, the same convention as the fractal rotation uniforms. */
    private static float[] eulerMatrix(float x, float y, float z) {
        float cx = (float) Math.cos(Math.toRadians(x)), sx = (float) Math.sin(Math.toRadians(x));
        float cy = (float) Math.cos(Math.toRadians(y)), sy = (float) Math.sin(Math.toRadians(y));
        float cz = (float) Math.cos(Math.toRadians(z)), sz = (float) Math.sin(Math.toRadians(z));
        return new float[]{
            cy * cz, -cy * sz, sy,
            sx * sy * cz + cx * sz, -sx * sy * sz + cx * cz, -sx * cy,
            -cx * sy * cz + sx * sz, cx * sy * sz + sx * cz, cx * cy
        };
    }

    /**
     * Generate complete inline GLSL for a primitive SDF node.
     * Emits uniforms, OrbitTrap struct, DE_simple, DE, and getFactors.
     */
    private String generatePrimitiveGLSL(PrimitiveNode pn, String p) {
        StringBuilder sb = new StringBuilder();

        // Uniforms
        sb.append("uniform float ").append(p).append("_sizeX;\n");
        sb.append("uniform float ").append(p).append("_sizeY;\n");
        sb.append("uniform float ").append(p).append("_sizeZ;\n");
        sb.append("uniform float ").append(p).append("_rounding;\n");
        sb.append("uniform float ").append(p).append("_shell;\n\n");

        // OrbitTrap struct
        sb.append("struct ").append(p).append("_OrbitTrap {\n");
        sb.append("    float minDist;\n");
        sb.append("    float planeX;\n");
        sb.append("    float planeY;\n");
        sb.append("    float planeZ;\n");
        sb.append("    int iterations;\n");
        sb.append("};\n\n");

        // DE_simple
        sb.append("float ").append(p).append("_DE_simple(vec3 pos) {\n");
        sb.append(getSdfBody(pn.getPrimitiveType(), p));
        sb.append("    if (").append(p).append("_shell > 0.0) d = abs(d) - ").append(p).append("_shell;\n");
        sb.append("    d -= ").append(p).append("_rounding;\n");
        sb.append("    return d;\n");
        sb.append("}\n\n");

        // DE (full, with orbit trap)
        sb.append("float ").append(p).append("_DE(vec3 pos, out ").append(p).append("_OrbitTrap trap) {\n");
        sb.append("    float d = ").append(p).append("_DE_simple(pos);\n");
        sb.append("    trap.minDist = abs(d);\n");
        sb.append("    trap.planeX = abs(pos.x);\n");
        sb.append("    trap.planeY = abs(pos.y);\n");
        sb.append("    trap.planeZ = abs(pos.z);\n");
        sb.append("    trap.iterations = 1;\n");
        sb.append("    return d;\n");
        sb.append("}\n\n");

        // getFactors
        sb.append("vec3 ").append(p).append("_getFactors(").append(p).append("_OrbitTrap trap) {\n");
        sb.append("    float structural = exp(-trap.minDist * 2.0);\n");
        sb.append("    float flowX = exp(-trap.planeX * 1.5);\n");
        sb.append("    float flowY = exp(-trap.planeY * 1.5);\n");
        sb.append("    float flowZ = exp(-trap.planeZ * 1.5);\n");
        sb.append("    return vec3(structural, (flowX + flowY) * 0.5, flowZ);\n");
        sb.append("}\n");

        return sb.toString();
    }

    private static String getSdfBody(PrimitiveNode.PrimitiveType type, String p) {
        return switch (type) {
            case SPHERE ->
                "    float d = length(pos) - " + p + "_sizeX;\n";
            case BOX ->
                "    vec3 _q = abs(pos) - vec3(" + p + "_sizeX, " + p + "_sizeY, " + p + "_sizeZ);\n" +
                "    float d = length(max(_q, 0.0)) + min(max(_q.x, max(_q.y, _q.z)), 0.0);\n";
            case ROUNDED_BOX ->
                "    vec3 _q = abs(pos) - vec3(" + p + "_sizeX, " + p + "_sizeY, " + p + "_sizeZ);\n" +
                "    float d = length(max(_q, 0.0)) + min(max(_q.x, max(_q.y, _q.z)), 0.0);\n";
            case PLANE ->
                "    float d = pos.y - " + p + "_sizeX;\n";
            case TORUS ->
                "    vec2 _q = vec2(length(pos.xz) - " + p + "_sizeX, pos.y);\n" +
                "    float d = length(_q) - " + p + "_sizeY;\n";
            case CYLINDER ->
                "    vec2 _dh = abs(vec2(length(pos.xz), pos.y)) - vec2(" + p + "_sizeX, " + p + "_sizeY);\n" +
                "    float d = min(max(_dh.x, _dh.y), 0.0) + length(max(_dh, 0.0));\n";
            case CAPSULE ->
                "    float _clampedY = clamp(pos.y, -" + p + "_sizeY, " + p + "_sizeY);\n" +
                "    float d = length(pos - vec3(0.0, _clampedY, 0.0)) - " + p + "_sizeX;\n";
            case CONE -> {
                // Capped cone with height (sizeX), bottom radius (sizeY), top radius (sizeZ)
                // Based on IQ sdCappedCone
                yield "    float _h = " + p + "_sizeX;\n" +
                    "    float _r1 = " + p + "_sizeY;\n" +
                    "    float _r2 = " + p + "_sizeZ;\n" +
                    "    vec2 _q = vec2(length(pos.xz), pos.y);\n" +
                    "    vec2 _k1 = vec2(_r2, _h);\n" +
                    "    vec2 _k2 = vec2(_r2 - _r1, 2.0 * _h);\n" +
                    "    vec2 _ca = vec2(_q.x - min(_q.x, (_q.y < 0.0) ? _r1 : _r2), abs(_q.y) - _h);\n" +
                    "    vec2 _cb = _q - _k1 + _k2 * clamp(dot(_k1 - _q, _k2) / dot(_k2, _k2), 0.0, 1.0);\n" +
                    "    float _s = (_cb.x < 0.0 && _ca.y < 0.0) ? -1.0 : 1.0;\n" +
                    "    float d = _s * sqrt(min(dot(_ca, _ca), dot(_cb, _cb)));\n";
            }
            case OCTAHEDRON -> {
                // IQ exact sdOctahedron (restructured to avoid early return)
                yield "    float _os = " + p + "_sizeX;\n" +
                    "    vec3 _op = abs(pos);\n" +
                    "    float _om = _op.x + _op.y + _op.z - _os;\n" +
                    "    vec3 _oq;\n" +
                    "    float d;\n" +
                    "    if (3.0 * _op.x < _om) _oq = _op.xyz;\n" +
                    "    else if (3.0 * _op.y < _om) _oq = _op.yzx;\n" +
                    "    else if (3.0 * _op.z < _om) _oq = _op.zxy;\n" +
                    "    else { d = _om * 0.57735027;\n" +
                    "           if (" + p + "_shell > 0.0) d = abs(d) - " + p + "_shell;\n" +
                    "           d -= " + p + "_rounding;\n" +
                    "           return d; }\n" +
                    "    float _ok = clamp(0.5 * (_oq.z - _oq.y + _os), 0.0, _os);\n" +
                    "    d = length(vec3(_oq.x, _oq.y - _os + _ok, _oq.z - _ok));\n";
            }
            case PYRAMID -> {
                // IQ sdPyramid (4-sided pyramid, base = 1, height = sizeX)
                yield "    float _h = " + p + "_sizeX;\n" +
                    "    float _m2 = _h * _h + 0.25;\n" +
                    "    vec3 _p = pos;\n" +
                    "    _p.xz = abs(_p.xz);\n" +
                    "    _p.xz = (_p.z > _p.x) ? _p.zx : _p.xz;\n" +
                    "    _p.xz -= 0.5;\n" +
                    "    vec3 _q = vec3(_p.z, _h * _p.y - 0.5 * _p.x, _h * _p.x + 0.5 * _p.y);\n" +
                    "    float _s = max(-_q.x, 0.0);\n" +
                    "    float _t = clamp((_q.y - 0.5 * _p.z) / (_m2 + 0.25), 0.0, 1.0);\n" +
                    "    float _a = _m2 * (_q.x + _s) * (_q.x + _s) + _q.y * _q.y;\n" +
                    "    float _b = _m2 * (_q.x + 0.5 * _t) * (_q.x + 0.5 * _t) + (_q.y - _m2 * _t) * (_q.y - _m2 * _t);\n" +
                    "    float d = min(_q.y, -_q.x * _m2 - _q.y * 0.5) > 0.0 ? 0.0 : min(_a, _b);\n" +   // over a face, only the height counts
                    "    d = sqrt((d + _q.z * _q.z) / _m2) * sign(max(_q.z, -_p.y));\n";
            }
            case HEX_PRISM -> {
                // IQ sdHexPrism — hex cross-section in XZ, height in Y
                yield "    float _hr = " + p + "_sizeX;\n" +
                    "    float _hh = " + p + "_sizeY;\n" +
                    "    vec3 _hp = abs(pos);\n" +
                    "    float _hk = -0.8660254;\n" +  // -sqrt(3)/2
                    "    vec2 _hxz = vec2(_hp.x, _hp.z);\n" +
                    "    _hxz -= 2.0 * min(dot(vec2(_hk, 0.5), _hxz), 0.0) * vec2(_hk, 0.5);\n" +
                    "    vec2 _hd = vec2(length(_hxz - vec2(clamp(_hxz.x, -0.57735 * _hr, 0.57735 * _hr), _hr)) * sign(_hxz.y - _hr), _hp.y - _hh);\n" +
                    "    float d = min(max(_hd.x, _hd.y), 0.0) + length(max(_hd, 0.0));\n";
            }
            case TRIANGULAR_PRISM -> {
                // IQ sdTriPrism: an equilateral triangle of side sizeX in XY, apex up, its base at
                // y = -sizeX/2 (so a prism standing on y = 0 is translated up by sizeX/2), extruded
                // along Z over a half length of sizeY. The prism of the spectrum.
                yield "    float _ts = " + p + "_sizeX;\n" +
                    "    float _tl = " + p + "_sizeY;\n" +
                    "    vec3 _tq = abs(pos);\n" +
                    "    float d = max(_tq.z - _tl, max(_tq.x * 0.866025 + pos.y * 0.5, -pos.y) - _ts * 0.5);\n";
            }
        };
    }

    // ========================================================================
    // Utilities
    // ========================================================================

    /**
     * Resolve a DEResult into a GLSL vec3 expression for coloring factors.
     * If the result has a factorsExpr (morph), use it directly.
     * Otherwise, if the result comes from a single leaf, call that leaf's getFactors.
     */
    private String resolveFactorsExpr(DEResult result) {
        if (result.factorsExpr() != null) return result.factorsExpr();
        // Single leaf: winnerExpr is a literal int index
        try {
            int idx = Integer.parseInt(result.winnerExpr());
            LeafInfo leaf = leaves.get(idx);
            return leaf.prefix + "_getFactors(" + leaf.prefix + "_t)";
        } catch (NumberFormatException e) {
            // winnerExpr is a runtime variable — can't resolve statically.
            // Fall back to first leaf (shouldn't happen in practice for morph children).
            return leaves.get(0).prefix + "_getFactors(" + leaves.get(0).prefix + "_t)";
        }
    }

    private int leafIndex(GraphNode node) {
        for (int i = 0; i < leaves.size(); i++) {
            if (leaves.get(i).node == node) return i;
        }
        throw new IllegalStateException("Leaf node not found in leaves: " + node.getClass().getSimpleName());
    }

    private String loadFractalShader(String kernelName) {
        String path = "/shaders/fractals/" + kernelName + ".glsl";
        try (InputStream is = getClass().getResourceAsStream(path)) {
            if (is == null) throw new RuntimeException("Shader not found: " + path);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to load shader: " + path, e);
        }
    }

    private static float[] createRotationMatrix(double rx, double ry, double rz) {
        double ax = Math.toRadians(rx), ay = Math.toRadians(ry), az = Math.toRadians(rz);
        double cx = Math.cos(ax), sx = Math.sin(ax);
        double cy = Math.cos(ay), sy = Math.sin(ay);
        double cz = Math.cos(az), sz = Math.sin(az);
        return new float[]{
            (float)(cy*cz), (float)(sx*sy*cz - cx*sz), (float)(cx*sy*cz + sx*sz),
            (float)(cy*sz), (float)(sx*sy*sz + cx*cz), (float)(cx*sy*sz - sx*cz),
            (float)(-sy),   (float)(sx*cy),             (float)(cx*cy)
        };
    }
}
