package org.fractalizer.fractals;

import org.fractalizer.engine.Camera;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Abstract base class for fractal parameters.
 * Contains all common rendering parameters shared across fractal types.
 */
public abstract class AbstractFractalParams implements FractalParams {

    // Cache of animatable field metadata per concrete class (fields don't change at runtime)
    private static final Map<Class<?>, List<AnimatableFieldInfo>> FIELD_INFO_CACHE = new ConcurrentHashMap<>();

    /** Internal record to cache field reflection info without binding to a specific instance. */
    private record AnimatableFieldInfo(Field field, String name, String displayName, Class<?> valueType) {}

    // Base primitive shapes for IFS fractal DE formulas (must match common.glsl ifsBasePrimitive)
    public enum BasePrimitive {
        SPHERE, BOX, OCTAHEDRON, TORUS, ROUNDED_BOX;

        @Override
        public String toString() {
            return switch (this) {
                case SPHERE -> "Sphere";
                case BOX -> "Box";
                case OCTAHEDRON -> "Octahedron";
                case TORUS -> "Torus";
                case ROUNDED_BOX -> "Rounded Box";
            };
        }
    }

    // Render mode constants (must match shaders/common.glsl RENDER_MODE_* defines)
    public static final int RENDER_FINAL = 0;
    public static final int RENDER_NORMALS = 1;
    public static final int RENDER_DEPTH = 2;
    public static final int RENDER_AO = 3;
    public static final int RENDER_SHADOWS = 4;
    public static final int RENDER_DIFFUSE = 5;
    public static final int RENDER_SPECULAR = 6;
    public static final int RENDER_ORBIT_TRAP = 7;
    public static final int RENDER_ITERATIONS = 8;

    // Projection modes
    public static final int PROJECTION_PERSPECTIVE = 0;
    public static final int PROJECTION_360_EQUIRECTANGULAR = 1;

    // ========================================================================
    // Common parameters for all fractals
    // ========================================================================

    // Camera reference
    protected Camera camera;

    // Projection mode
    protected int projectionMode;

    // Field of view in radians
    protected float fov;

    // Ray marching parameters
    protected int maxRaySteps;
    protected float epsilon;

    // Interactive preview: how the viewport is drawn *while* the camera is moving.
    // renderPreview and renderFull used to differ only in sample count, so navigating a
    // path-traced scene meant paying for path tracing, full resolution and every quality
    // setting on each frame. Full quality comes back on its own once interaction stops.
    protected float previewScale = 0.5f;          // fraction of viewport resolution
    protected boolean previewFastShading = true;  // classic shading instead of path tracing
    protected boolean previewFog = false;         // that fast preview keeps the scene's air (volumetric fog)

    // Quality multiplier for adaptive precision (1.0 = normal, higher = more detail)
    protected float qualityMultiplier;

    // Raymarcher improvements
    protected boolean coneTracingEnabled = true;
    protected float fudgeFactor = 1.0f;
    protected int refinementSteps = 4;
    protected float stepRelaxation = 0.0f;

    // Deep-zoom detail: extra DE iterations granted per octave of zoom, and their
    // ceiling. Off by default: on an IFS or a Mandelbox the iteration count sets the
    // shape, not just how finely it is resolved, so raising it silently would change
    // every saved scene. Turn it on when diving, where it is what keeps fine
    // structure from smoothing away.
    protected float detailLOD = 0.0f;
    protected int detailLODMax = 24;

    // Deep precision: the primary rays and their normals marched in double, with the scene's
    // estimator in double (DeepSource derives it from the scene's own DE_simple, whatever the
    // scene). Off by default: it recompiles the scene and its estimator costs more. What it
    // buys is a dive past the ~1e-4 clearance where a float position stops resolving pixels.
    protected boolean deepPrecision = false;

    // Light direction (will be normalized in kernel)
    protected float lightX, lightY, lightZ;

    // Light color and intensity
    protected float lightR, lightG, lightB;
    protected float lightIntensity;

    // Ambient color and intensity
    protected float ambientR, ambientG, ambientB;
    protected float ambientIntensity;

    // Additional light source
    // Type: 0 = Off, 1 = Directional, 2 = Point (omni), 3 = Spot
    protected int extraLightType;
    protected boolean extraLightAttachToCamera;
    // Camera-local transform for additional light (offset + local direction).
    protected float extraLightX, extraLightY, extraLightZ;
    protected float extraLightDirX, extraLightDirY, extraLightDirZ;
    protected float extraLightR, extraLightG, extraLightB;
    protected float extraLightIntensity;
    protected float extraLightRange;
    protected float extraLightAreaRadius;
    protected float extraLightConeAngle;
    protected float extraLightConeSoftness;

    // Material hue offset for color palette
    protected float hueR, hueG, hueB;
    protected int paletteIndex;
    protected float colorStrength;
    protected float paletteOffset;
    protected int coloringMode;  // 0=Standard, 1=Bands, 2=Distance, 3=Angle, 4=Blend, 5=Contour
    protected int trapMode;      // 0=Default, 1=Sphere, 2=LineX, 3=LineY, 4=LineZ, 5=Cross, 6=Grid

    // Rendering quality
    protected float shadowSoftness;
    protected int shadowSteps;
    protected int aoSteps;
    protected float aoIntensity;
    protected float glowIntensity;
    // Fresnel rim light. It used to be hard-coded at 0.15 with no control, which put
    // white on every grazing angle — and on a convoluted fractal that is most of the
    // surface. Where the key light is shadowed it was the only term contributing at all,
    // so the palette had nothing to show. Classic shading only: a path-traced image has
    // no rim light; the image shown while the camera moves is classic and has one. A new
    // scene starts at NEW_SCENE_RIM, what the shipped chains use; a .frac that does not
    // carry the value still loads at 0.15 (FractalConfig), so a scene saved before the
    // slider existed renders as it did.
    public static final float NEW_SCENE_RIM = 0.03f;
    protected float rimIntensity = NEW_SCENE_RIM;

    // Specular
    protected float specularIntensity;
    protected float specularPower;

    // Render mode for pass visualization
    protected int renderMode;

    // Depth of Field
    protected boolean dofEnabled;
    protected float focalDistance;
    protected float aperture;
    protected int dofSamples;
    protected float anamorphicRatio = 1.0f;
    protected int bokehBlades = 0;
    protected float bokehRotation = 0.0f;
    protected float opticalVignettingStrength = 0.0f;
    protected boolean tiltShiftEnabled = false;
    protected float tiltAngleX = 0.0f;
    protected float tiltAngleY = 0.0f;
    protected float dofChromaticStrength = 0.0f;

    // Path Tracing
    protected boolean pathTracingEnabled;
    protected int maxBounces;
    protected boolean causticsEnabled;    // photons from the sun through glass and off smooth metal (path tracing)
    protected int causticPhotons;         // per pass, as the side of a square
    protected float causticRadius;        // radius of the disk the photons leave from
    protected float[] causticCenter;      // the disk is centred over this point
    protected float roughness;
    protected float skyIntensity;
    protected float indirectMultiplier;  // Controls indirect light contribution (0 = no GI, 1 = full GI)
    
    // Sky
    protected int skyType; // 0=Clouds, 1=Space, 2=Ocean, 3=Studio, 4 and 5=Space (cinematic, ultra), 6=Aurora
    protected float cloudDensity;
    // Nebula colour, independent of the fractal palette. tint 0 = historical behaviour
    // (sky coloured by the same gradient as the fractal), 1 = fully its own colour.
    protected float nebulaR = 0.25f, nebulaG = 0.35f, nebulaB = 0.75f;
    protected float nebulaTint = 0f;
    protected float skySpeed; // Renamed to "Variation" in UI
    protected float skyTime;  // Manual time control
    protected float skyParallax;

    // Lens Effects
    protected boolean lensEffectsEnabled;
    protected float lensDirtIntensity;
    protected float starburstIntensity;

    // Volumetric Fog
    protected boolean volumetricFogEnabled;
    protected float fogDensity;
    protected float[] fogColorVec;
    protected float fogScattering; // Anisotropy (-1 to 1)
    protected int fogSteps;
    protected boolean fogHalo;     // second-order scattering of the beam in the fog (the halo), path tracing

    // Material System
    // Type: 0 = Lambertian (diffuse), 1 = Metallic, 2 = Glass (dielectric)
    public static final int MATERIAL_LAMBERTIAN = 0;
    public static final int MATERIAL_METALLIC = 1;
    public static final int MATERIAL_GLASS = 2;

    // Additional Light Types
    public static final int EXTRA_LIGHT_OFF = 0;
    public static final int EXTRA_LIGHT_DIRECTIONAL = 1;
    public static final int EXTRA_LIGHT_POINT = 2;
    public static final int EXTRA_LIGHT_SPOT = 3;
    public static final int EXTRA_LIGHT_BEAM = 4;    // a directional light confined to a cylinder: a laser, a shaft

    protected int materialType;
    protected float metalness;       // For metallic: blend between dielectric and metal (0-1)
    protected float ior;             // Index of refraction for glass (typically 1.5)
    protected boolean dispersionEnabled;   // spectral dispersion through glass (path tracing)
    protected float dispersion;            // Cauchy B, micrometres squared (crown 0.004, flint 0.013)
    protected float glassHaze;             // scattering inside glass per unit length, 0 = clear (path tracing)

    // Advanced Effects
    protected float reflectionIntensity;  // 0-1, ray-marched reflections (classic mode)
    protected float emissiveIntensity;    // 0-3, self-illumination based on orbit traps
    protected float sssIntensity;         // 0-2, subsurface scattering strength
    protected float sssRadius;            // 0.01-0.5, SSS sampling depth
    protected float[] sssColorVec;        // RGB color for SSS (warm = wax/skin, cool = jade/marble)

    // Motion Blur (for animation export)
    // shutterAngle: 0 = no blur, 180 = half frame, 360 = full frame blur (cinematic default)
    protected float shutterAngle;

    // NEE + MIS (environment importance sampling)
    protected boolean neeEnabled = true;

    // Adaptive Sampling
    protected boolean adaptiveSampling = false;
    protected float varianceThreshold = 0.0005f;
    protected int minAdaptiveSamples = 16;

    // Erosion
    protected boolean erosionEnabled = false;
    protected float erosionStrength = 0.5f;
    protected float erosionTime = 0.0f;
    protected float erosionScale = 1.0f;
    protected int erosionType = 0; // 0=All, 1=Hydraulic, 2=Thermal, 3=Cracks

    // Crystallization
    protected boolean crystalEnabled = false;
    protected float crystalStrength = 0.5f;
    protected float crystalTime = 0.0f;
    protected float crystalScale = 1.0f;
    protected float crystalSharpness = 2.0f;

    // Moss/Lichen
    protected boolean mossEnabled = false;
    protected float mossStrength = 0.5f;
    protected float mossTime = 0.0f;
    protected float mossScale = 1.0f;
    protected float mossColorR = 0.15f;
    protected float mossColorG = 0.35f;
    protected float mossColorB = 0.08f;
    protected float mossNormalThreshold = 0.3f;

    // Boolean Operations (CSG)
    protected boolean booleanEnabled = false;
    protected int booleanOp = 1;           // 1=Union, 2=Intersect, 3=Subtract
    protected String boolSecondaryType = null;  // kernelName of secondary fractal
    protected float boolOffsetX = 0.5f, boolOffsetY = 0f, boolOffsetZ = 0f;
    protected float boolScale = 1.0f;
    protected float boolBlend = 0.0f;
    protected float boolRotX = 0f, boolRotY = 0f, boolRotZ = 0f;
    protected float nestThreshold = 0.1f;
    protected float nestRepeatScale = 5.0f;
    protected float nestRotation = 0.0f;
    protected float nestMix = 1.0f;

    // Ocean & Floor
    @Animatable(display = "Ocean Enabled")
    protected boolean oceanEnabled = false;
    @Animatable(display = "Ocean Height")
    protected float oceanHeight = -1.0f;
    @Animatable(display = "Ocean Color R")
    protected float oceanColorR = 0.05f;
    @Animatable(display = "Ocean Color G")
    protected float oceanColorG = 0.15f;
    @Animatable(display = "Ocean Color B")
    protected float oceanColorB = 0.3f;
    @Animatable(display = "Ocean Wave Scale")
    protected float oceanWaveScale = 2.0f;
    @Animatable(display = "Ocean Wave Height")
    protected float oceanWaveHeight = 0.1f;
    @Animatable(display = "Ocean Speed")
    protected float oceanSpeed = 1.0f;
    @Animatable(display = "Ocean Time")
    protected float oceanTime = 0.0f;
    /** The water's mean free path, world units: 0 = opaque (a tinted surface), more = clearer
     *  water the path tracer sees into (refraction, scattering, the sun reaching under it). */
    @Animatable(display = "Ocean Clarity")
    protected float oceanClarity = 0.0f;

    // Custom gradient palette (used when paletteIndex == 6)
    protected GradientPalette customGradient;

    /**
     * Initialize common parameters with sensible defaults.
     */
    protected AbstractFractalParams() {
        this.camera = new Camera();
        this.projectionMode = PROJECTION_PERSPECTIVE;
        this.fov = (float) Math.toRadians(60);

        // Ray marching defaults
        this.maxRaySteps = 400;
        this.epsilon = 0.00001f;
        this.qualityMultiplier = 1.0f;
        this.previewScale = 0.5f;
        this.previewFastShading = true;
        this.previewFog = false;

        // Raymarcher improvements
        this.coneTracingEnabled = true;
        this.fudgeFactor = 1.0f;
        this.refinementSteps = 4;
        this.stepRelaxation = 0.0f;

        // Default light direction (top-right-front)
        this.lightX = 2f;
        this.lightY = 3f;
        this.lightZ = -2f;

        // Default light color (warm white)
        this.lightR = 1.0f;
        this.lightG = 0.95f;
        this.lightB = 0.9f;
        this.lightIntensity = 1.2f;

        // Default ambient (cool blue)
        this.ambientR = 0.1f;
        this.ambientG = 0.15f;
        this.ambientB = 0.25f;
        this.ambientIntensity = 0.3f;

        // Additional light defaults (disabled)
        this.extraLightType = EXTRA_LIGHT_OFF;
        this.extraLightAttachToCamera = true;
        this.extraLightX = 0.0f;
        this.extraLightY = 0.0f;
        this.extraLightZ = 0.0f;
        this.extraLightDirX = 0.0f;
        this.extraLightDirY = 0.0f;
        this.extraLightDirZ = 1.0f;
        this.extraLightR = 1.0f;
        this.extraLightG = 0.95f;
        this.extraLightB = 0.9f;
        this.extraLightIntensity = 1.5f;
        this.extraLightRange = 2.0f;
        this.extraLightAreaRadius = 0.03f;
        this.extraLightConeAngle = 35.0f;
        this.extraLightConeSoftness = 0.3f;

        // Default material hue (blue-purple)
        this.hueR = 0.0f;
        this.hueG = 0.33f;
        this.hueB = 0.67f;
        this.paletteIndex = 0;
        this.colorStrength = 1.0f;
        this.paletteOffset = 0.0f;
        this.coloringMode = 0;
        this.trapMode = 0;

        // Enhanced rendering defaults
        this.shadowSoftness = 16f;
        this.shadowSteps = 128;
        this.aoSteps = 5;
        this.aoIntensity = 0.5f;
        this.glowIntensity = 0.15f;
        this.rimIntensity = NEW_SCENE_RIM;

        // Specular defaults
        this.specularIntensity = 0.5f;
        this.specularPower = 32f;

        // DoF defaults (disabled by default)
        this.dofEnabled = false;
        this.focalDistance = 2.5f;
        this.aperture = 0.02f;
        this.dofSamples = 16;

        // Path tracing defaults
        this.pathTracingEnabled = true;
        this.maxBounces = 4;
        this.causticsEnabled = false;
        this.causticPhotons = 512;
        this.causticRadius = 3.0f;
        this.causticCenter = new float[]{0f, 0f, 0f};
        this.roughness = 0.5f;
        this.skyIntensity = 1.0f;
        this.indirectMultiplier = 0.5f;
        this.skyType = 1; // Default to Deep Space
        this.cloudDensity = 0.5f;
        this.nebulaR = 0.25f; this.nebulaG = 0.35f; this.nebulaB = 0.75f;
        this.nebulaTint = 0f;
        this.skySpeed = 1.0f; // Variation scale
        this.skyTime = 0.0f;
        this.skyParallax = 0.25f;

        // Material defaults (Lambertian diffuse)
        this.materialType = MATERIAL_LAMBERTIAN;
        this.metalness = 0.9f;
        this.ior = 1.5f;  // Glass IOR
        this.dispersionEnabled = false;
        this.dispersion = 0.01f;
        this.glassHaze = 0f;

        // Advanced Effects (all disabled by default)
        this.reflectionIntensity = 0.0f;
        this.emissiveIntensity = 0.0f;
        this.sssIntensity = 0.0f;
        this.sssRadius = 0.1f;
        this.sssColorVec = new float[]{1.0f, 0.4f, 0.2f};

        // Motion blur defaults (180° = cinematic film standard)
        this.shutterAngle = 180.0f;

        // Custom gradient (default: Spectral rainbow)
        this.customGradient = GradientPalette.createSpectral();

        // Lens defaults
        this.lensEffectsEnabled = false;
        this.lensDirtIntensity = 0.0f;
        this.starburstIntensity = 0.0f;

        // Volumetric Fog defaults
        this.volumetricFogEnabled = false;
        this.fogDensity = 0.15f;
        this.fogColorVec = new float[]{0.5f, 0.6f, 0.7f};
        this.fogScattering = 0.5f; // Forward scattering
        this.fogSteps = 32;
        this.fogHalo = false;
    }

    /**
     * Copy common parameters to another instance.
     */
    public void copyCommonParams(AbstractFractalParams target) {
        target.camera = this.camera; // Share camera reference
        target.projectionMode = this.projectionMode;
        target.fov = this.fov;
        target.maxRaySteps = this.maxRaySteps;
        target.epsilon = this.epsilon;
        target.qualityMultiplier = this.qualityMultiplier;
        target.previewScale = this.previewScale;
        target.previewFastShading = this.previewFastShading;
        target.previewFog = this.previewFog;

        // Raymarcher improvements
        target.coneTracingEnabled = this.coneTracingEnabled;
        target.detailLOD = this.detailLOD;
        target.detailLODMax = this.detailLODMax;
        target.deepPrecision = this.deepPrecision;
        target.fudgeFactor = this.fudgeFactor;
        target.refinementSteps = this.refinementSteps;
        target.stepRelaxation = this.stepRelaxation;

        // Copy lighting
        target.lightX = this.lightX;
        target.lightY = this.lightY;
        target.lightZ = this.lightZ;
        target.lightR = this.lightR;
        target.lightG = this.lightG;
        target.lightB = this.lightB;
        target.lightIntensity = this.lightIntensity;
        target.ambientR = this.ambientR;
        target.ambientG = this.ambientG;
        target.ambientB = this.ambientB;
        target.ambientIntensity = this.ambientIntensity;
        target.extraLightType = this.extraLightType;
        target.extraLightAttachToCamera = this.extraLightAttachToCamera;
        target.extraLightX = this.extraLightX;
        target.extraLightY = this.extraLightY;
        target.extraLightZ = this.extraLightZ;
        target.extraLightDirX = this.extraLightDirX;
        target.extraLightDirY = this.extraLightDirY;
        target.extraLightDirZ = this.extraLightDirZ;
        target.extraLightR = this.extraLightR;
        target.extraLightG = this.extraLightG;
        target.extraLightB = this.extraLightB;
        target.extraLightIntensity = this.extraLightIntensity;
        target.extraLightRange = this.extraLightRange;
        target.extraLightAreaRadius = this.extraLightAreaRadius;
        target.extraLightConeAngle = this.extraLightConeAngle;
        target.extraLightConeSoftness = this.extraLightConeSoftness;
        target.hueR = this.hueR;
        target.hueG = this.hueG;
        target.hueB = this.hueB;
        target.paletteIndex = this.paletteIndex;
        target.colorStrength = this.colorStrength;
        target.paletteOffset = this.paletteOffset;
        target.coloringMode = this.coloringMode;
        target.trapMode = this.trapMode;

        // Copy specular
        target.specularIntensity = this.specularIntensity;
        target.specularPower = this.specularPower;

        // Copy shadows and AO
        target.shadowSoftness = this.shadowSoftness;
        target.shadowSteps = this.shadowSteps;
        target.aoSteps = this.aoSteps;
        target.aoIntensity = this.aoIntensity;
        target.glowIntensity = this.glowIntensity;
        target.rimIntensity = this.rimIntensity;

        // Copy render mode
        target.renderMode = this.renderMode;

        // Copy DoF
        target.dofEnabled = this.dofEnabled;
        target.focalDistance = this.focalDistance;
        target.aperture = this.aperture;
        target.dofSamples = this.dofSamples;
        target.anamorphicRatio = this.anamorphicRatio;
        target.bokehBlades = this.bokehBlades;
        target.bokehRotation = this.bokehRotation;
        target.opticalVignettingStrength = this.opticalVignettingStrength;
        target.tiltShiftEnabled = this.tiltShiftEnabled;
        target.tiltAngleX = this.tiltAngleX;
        target.tiltAngleY = this.tiltAngleY;
        target.dofChromaticStrength = this.dofChromaticStrength;

        // Copy path tracing
        target.pathTracingEnabled = this.pathTracingEnabled;
        target.maxBounces = this.maxBounces;
        target.causticsEnabled = this.causticsEnabled;
        target.causticPhotons = this.causticPhotons;
        target.causticRadius = this.causticRadius;
        target.causticCenter = this.causticCenter.clone();
        target.roughness = this.roughness;
        target.skyIntensity = this.skyIntensity;
        target.indirectMultiplier = this.indirectMultiplier;
        target.skyType = this.skyType;
        target.cloudDensity = this.cloudDensity;
        target.nebulaR = this.nebulaR; target.nebulaG = this.nebulaG; target.nebulaB = this.nebulaB;
        target.nebulaTint = this.nebulaTint;
        target.skySpeed = this.skySpeed;
        target.skyTime = this.skyTime;
        target.skyParallax = this.skyParallax;

        // Copy Lens Effects
        target.lensEffectsEnabled = this.lensEffectsEnabled;
        target.lensDirtIntensity = this.lensDirtIntensity;
        target.starburstIntensity = this.starburstIntensity;

        // Copy Volumetric Fog
        target.volumetricFogEnabled = this.volumetricFogEnabled;
        target.fogDensity = this.fogDensity;
        target.fogColorVec = this.fogColorVec.clone();
        target.fogScattering = this.fogScattering;
        target.fogSteps = this.fogSteps;
        target.fogHalo = this.fogHalo;

        // Copy material
        target.materialType = this.materialType;
        target.metalness = this.metalness;
        target.ior = this.ior;
        target.dispersionEnabled = this.dispersionEnabled;
        target.dispersion = this.dispersion;
        target.glassHaze = this.glassHaze;

        // Copy Advanced Effects
        target.reflectionIntensity = this.reflectionIntensity;
        target.emissiveIntensity = this.emissiveIntensity;
        target.sssIntensity = this.sssIntensity;
        target.sssRadius = this.sssRadius;
        target.sssColorVec = this.sssColorVec.clone();

        // Copy NEE + MIS
        target.neeEnabled = this.neeEnabled;

        // Copy Adaptive Sampling
        target.adaptiveSampling = this.adaptiveSampling;
        target.varianceThreshold = this.varianceThreshold;
        target.minAdaptiveSamples = this.minAdaptiveSamples;

        // Copy Erosion
        target.erosionEnabled = this.erosionEnabled;
        target.erosionStrength = this.erosionStrength;
        target.erosionTime = this.erosionTime;
        target.erosionScale = this.erosionScale;
        target.erosionType = this.erosionType;

        // Copy Crystallization
        target.crystalEnabled = this.crystalEnabled;
        target.crystalStrength = this.crystalStrength;
        target.crystalTime = this.crystalTime;
        target.crystalScale = this.crystalScale;
        target.crystalSharpness = this.crystalSharpness;

        // Copy Moss
        target.mossEnabled = this.mossEnabled;
        target.mossStrength = this.mossStrength;
        target.mossTime = this.mossTime;
        target.mossScale = this.mossScale;
        target.mossColorR = this.mossColorR;
        target.mossColorG = this.mossColorG;
        target.mossColorB = this.mossColorB;
        target.mossNormalThreshold = this.mossNormalThreshold;

        // Copy Boolean Operations
        target.booleanEnabled = this.booleanEnabled;
        target.booleanOp = this.booleanOp;
        target.boolSecondaryType = this.boolSecondaryType;
        target.boolOffsetX = this.boolOffsetX;
        target.boolOffsetY = this.boolOffsetY;
        target.boolOffsetZ = this.boolOffsetZ;
        target.boolScale = this.boolScale;
        target.boolBlend = this.boolBlend;
        target.boolRotX = this.boolRotX;
        target.boolRotY = this.boolRotY;
        target.boolRotZ = this.boolRotZ;
        target.nestThreshold = this.nestThreshold;
        target.nestRepeatScale = this.nestRepeatScale;
        target.nestRotation = this.nestRotation;
        target.nestMix = this.nestMix;

        // Copy Ocean & Floor
        target.oceanEnabled = this.oceanEnabled;
        target.oceanHeight = this.oceanHeight;
        target.oceanColorR = this.oceanColorR;
        target.oceanColorG = this.oceanColorG;
        target.oceanColorB = this.oceanColorB;
        target.oceanWaveScale = this.oceanWaveScale;
        target.oceanWaveHeight = this.oceanWaveHeight;
        target.oceanSpeed = this.oceanSpeed;
        target.oceanTime = this.oceanTime;
        target.oceanClarity = this.oceanClarity;

        // Copy custom gradient
        target.customGradient = this.customGradient.copy();
    }

    /**
     * Apply reduced quality settings for preview rendering.
     */
    protected void applyReducedQuality(AbstractFractalParams target, int reductionFactor) {
        target.maxRaySteps = Math.max(50, this.maxRaySteps / reductionFactor);
        target.epsilon = this.epsilon * reductionFactor * 2;
        target.shadowSoftness = 8f;
        target.shadowSteps = Math.max(32, this.shadowSteps / reductionFactor);
        target.aoSteps = 2;
        target.dofSamples = Math.max(4, this.dofSamples / reductionFactor);
        // Extra deep-zoom iterations are the single most expensive part of a dive;
        // the interactive preview trades that detail for framerate.
        target.detailLOD = this.detailLOD / reductionFactor;
    }

    // ========================================================================
    // Animatable parameter discovery via reflection
    // ========================================================================

    /**
     * Get the kernel name for this fractal type (e.g. "mandelbulb").
     * Used to prefix animation track names.
     */
    public String getKernelName() {
        return getType().getKernelName();
    }

    /**
     * Discover all @Animatable fields in this concrete class via reflection.
     * Field metadata is cached per class; getter/setter lambdas are bound to this instance.
     */
    public List<AnimatableParameter> getAnimatableParameters() {
        List<AnimatableFieldInfo> fieldInfos = FIELD_INFO_CACHE.computeIfAbsent(this.getClass(), clazz -> {
            List<AnimatableFieldInfo> infos = new ArrayList<>();
            for (Field field : clazz.getDeclaredFields()) {
                Animatable ann = field.getAnnotation(Animatable.class);
                if (ann == null) continue;

                field.setAccessible(true);

                // Map primitive types to boxed types
                Class<?> valueType;
                if (field.getType() == float.class) {
                    valueType = Float.class;
                } else if (field.getType() == int.class) {
                    valueType = Integer.class;
                } else if (field.getType() == double.class) {
                    valueType = Double.class;
                } else {
                    valueType = field.getType();
                }

                infos.add(new AnimatableFieldInfo(field, field.getName(), ann.display(), valueType));
            }
            return infos;
        });

        // Build AnimatableParameter list with getter/setter bound to THIS instance
        List<AnimatableParameter> params = new ArrayList<>(fieldInfos.size());
        for (AnimatableFieldInfo info : fieldInfos) {
            final Field f = info.field();
            params.add(new AnimatableParameter(
                info.name(), info.displayName(), info.valueType(),
                () -> {
                    try {
                        return f.get(this);
                    } catch (IllegalAccessException e) {
                        throw new RuntimeException("Cannot read animatable field: " + f.getName(), e);
                    }
                },
                value -> {
                    try {
                        if (f.getType() == int.class && value instanceof Number n) {
                            f.setInt(this, n.intValue());
                        } else if (f.getType() == float.class && value instanceof Number n) {
                            f.setFloat(this, n.floatValue());
                        } else if (f.getType() == double.class && value instanceof Number n) {
                            f.setDouble(this, n.doubleValue());
                        } else {
                            f.set(this, value);
                        }
                    } catch (IllegalAccessException e) {
                        throw new RuntimeException("Cannot write animatable field: " + f.getName(), e);
                    }
                }
            ));
        }
        return params;
    }

    // ========================================================================
    // Abstract methods to be implemented by specific fractals
    // ========================================================================

    /**
     * Get the fractal type enum.
     */
    public abstract FractalType getType();

    @Override
    public String getFractalType() {
        return getType().getDisplayName();
    }

    // ========================================================================
    // Common getters and setters
    // ========================================================================

    // Camera
    public Camera getCamera() { return camera; }
    public void setCamera(Camera camera) { this.camera = camera; }
    
    public int getProjectionMode() { return projectionMode; }
    public void setProjectionMode(int mode) { this.projectionMode = mode; }

    // FOV
    public float getFov() { return fov; }
    public void setFov(float radians) { this.fov = radians; }
    public void setFovDegrees(float degrees) { this.fov = (float) Math.toRadians(degrees); }

    // Ray marching
    public int getMaxRaySteps() { return maxRaySteps; }
    public void setMaxRaySteps(int steps) { this.maxRaySteps = steps; }
    public float getEpsilon() { return epsilon; }
    public void setEpsilon(float epsilon) { this.epsilon = epsilon; }
    public float getPreviewScale() { return previewScale; }
    public void setPreviewScale(float v) { this.previewScale = Math.max(0.2f, Math.min(1f, v)); }
    public boolean isPreviewFastShading() { return previewFastShading; }
    public void setPreviewFastShading(boolean v) { this.previewFastShading = v; }
    /** Whether the fast preview keeps the air (the volumetric fog) of the scene: its light is then there while the
     *  camera moves, at the cost of the air's own steps. Off, the fast preview leaves the air out. */
    public boolean isPreviewFog() { return previewFog; }
    public void setPreviewFog(boolean v) { this.previewFog = v; }

    public float getQualityMultiplier() { return qualityMultiplier; }
    public void setQualityMultiplier(float multiplier) { this.qualityMultiplier = Math.max(0.5f, multiplier); }

    // Raymarcher improvements
    public boolean isConeTracingEnabled() { return coneTracingEnabled; }
    public void setConeTracingEnabled(boolean enabled) { this.coneTracingEnabled = enabled; }
    public float getDetailLOD() { return detailLOD; }
    public void setDetailLOD(float v) { this.detailLOD = Math.max(0f, Math.min(8f, v)); }
    public int getDetailLODMax() { return detailLODMax; }
    public boolean isDeepPrecision() { return deepPrecision; }
    public void setDeepPrecision(boolean v) { this.deepPrecision = v; }
    public void setDetailLODMax(int v) { this.detailLODMax = Math.max(0, Math.min(128, v)); }
    public float getFudgeFactor() { return fudgeFactor; }
    public void setFudgeFactor(float f) { this.fudgeFactor = Math.max(0.1f, Math.min(2.0f, f)); }
    public int getRefinementSteps() { return refinementSteps; }
    public void setRefinementSteps(int steps) { this.refinementSteps = Math.max(0, Math.min(8, steps)); }
    public float getStepRelaxation() { return stepRelaxation; }
    public void setStepRelaxation(float r) { this.stepRelaxation = Math.max(0.0f, Math.min(1.0f, r)); }

    // Light direction
    public float getLightX() { return lightX; }
    public float getLightY() { return lightY; }
    public float getLightZ() { return lightZ; }
    public void setLightDirection(float x, float y, float z) {
        this.lightX = x;
        this.lightY = y;
        this.lightZ = z;
    }

    // Light color
    public float getLightR() { return lightR; }
    public float getLightG() { return lightG; }
    public float getLightB() { return lightB; }
    public void setLightColor(float r, float g, float b) {
        this.lightR = r;
        this.lightG = g;
        this.lightB = b;
    }
    public float getLightIntensity() { return lightIntensity; }
    public void setLightIntensity(float intensity) { this.lightIntensity = intensity; }

    // Ambient
    public float getAmbientR() { return ambientR; }
    public float getAmbientG() { return ambientG; }
    public float getAmbientB() { return ambientB; }
    public void setAmbientColor(float r, float g, float b) {
        this.ambientR = r;
        this.ambientG = g;
        this.ambientB = b;
    }
    public float getAmbientIntensity() { return ambientIntensity; }
    public void setAmbientIntensity(float intensity) { this.ambientIntensity = intensity; }

    // Additional light
    public int getExtraLightType() { return extraLightType; }
    public void setExtraLightType(int type) {
        int clamped = Math.max(EXTRA_LIGHT_OFF, Math.min(EXTRA_LIGHT_BEAM, type));
        // Directional mode is intentionally disabled for this additional light workflow.
        this.extraLightType = (clamped == EXTRA_LIGHT_DIRECTIONAL) ? EXTRA_LIGHT_OFF : clamped;
    }
    /** Camera-relative (the default, position and direction follow the camera) or fixed in
     *  the world: a beam aimed at a prism has to stay where it is while the camera moves. */
    public boolean isExtraLightAttachToCamera() { return extraLightAttachToCamera; }
    public void setExtraLightAttachToCamera(boolean attachToCamera) { this.extraLightAttachToCamera = attachToCamera; }
    public float getExtraLightX() { return extraLightX; }
    public float getExtraLightY() { return extraLightY; }
    public float getExtraLightZ() { return extraLightZ; }
    public void setExtraLightPosition(float x, float y, float z) {
        this.extraLightX = x;
        this.extraLightY = y;
        this.extraLightZ = z;
    }
    public float getExtraLightDirX() { return extraLightDirX; }
    public float getExtraLightDirY() { return extraLightDirY; }
    public float getExtraLightDirZ() { return extraLightDirZ; }
    public void setExtraLightDirection(float x, float y, float z) {
        this.extraLightDirX = x;
        this.extraLightDirY = y;
        this.extraLightDirZ = z;
    }
    public float getExtraLightR() { return extraLightR; }
    public float getExtraLightG() { return extraLightG; }
    public float getExtraLightB() { return extraLightB; }
    public void setExtraLightColor(float r, float g, float b) {
        this.extraLightR = Math.max(0.0f, r);
        this.extraLightG = Math.max(0.0f, g);
        this.extraLightB = Math.max(0.0f, b);
    }
    public float getExtraLightIntensity() { return extraLightIntensity; }
    public void setExtraLightIntensity(float intensity) { this.extraLightIntensity = Math.max(0.0f, intensity); }
    public float getExtraLightRange() { return extraLightRange; }
    public void setExtraLightRange(float range) { this.extraLightRange = Math.max(0.01f, range); }
    public float getExtraLightAreaRadius() { return extraLightAreaRadius; }
    public void setExtraLightAreaRadius(float radius) { this.extraLightAreaRadius = Math.max(0.0f, Math.min(0.1f, radius)); }
    public float getExtraLightConeAngle() { return extraLightConeAngle; }
    public void setExtraLightConeAngle(float angle) { this.extraLightConeAngle = Math.max(1.0f, Math.min(89.0f, angle)); }
    public float getExtraLightConeSoftness() { return extraLightConeSoftness; }
    public void setExtraLightConeSoftness(float softness) { this.extraLightConeSoftness = Math.max(0.0f, Math.min(1.0f, softness)); }

    // Material hue
    public float getHueR() { return hueR; }
    public float getHueG() { return hueG; }
    public float getHueB() { return hueB; }
    public void setMaterialHue(float r, float g, float b) {
        this.hueR = r;
        this.hueG = g;
        this.hueB = b;
    }
    public int getPaletteIndex() { return paletteIndex; }
    public void setPaletteIndex(int index) { this.paletteIndex = index; }
    public float getColorStrength() { return colorStrength; }
    public void setColorStrength(float strength) { this.colorStrength = strength; }
    public float getPaletteOffset() { return paletteOffset; }
    public void setPaletteOffset(float offset) { this.paletteOffset = offset; }
    public int getColoringMode() { return coloringMode; }
    public void setColoringMode(int mode) { this.coloringMode = mode; }
    public int getTrapMode() { return trapMode; }
    public void setTrapMode(int mode) { this.trapMode = mode; }

    // Shadows
    public float getShadowSoftness() { return shadowSoftness; }
    public void setShadowSoftness(float softness) { this.shadowSoftness = softness; }
    public int getShadowSteps() { return shadowSteps; }
    public void setShadowSteps(int steps) { this.shadowSteps = steps; }

    // AO
    public int getAoSteps() { return aoSteps; }
    public void setAoSteps(int steps) { this.aoSteps = steps; }
    public float getAoIntensity() { return aoIntensity; }
    public void setAoIntensity(float intensity) { this.aoIntensity = intensity; }

    // Glow
    public float getRimIntensity() { return rimIntensity; }
    public void setRimIntensity(float v) { this.rimIntensity = Math.max(0f, Math.min(1f, v)); }

    public float getGlowIntensity() { return glowIntensity; }
    public void setGlowIntensity(float intensity) { this.glowIntensity = intensity; }

    // Specular
    public float getSpecularIntensity() { return specularIntensity; }
    public void setSpecularIntensity(float intensity) { this.specularIntensity = intensity; }
    public float getSpecularPower() { return specularPower; }
    public void setSpecularPower(float power) { this.specularPower = power; }

    // Render mode
    public int getRenderMode() { return renderMode; }
    public void setRenderMode(int mode) { this.renderMode = mode; }

    // DoF
    public boolean isDofEnabled() { return dofEnabled; }
    public void setDofEnabled(boolean enabled) { this.dofEnabled = enabled; }
    public float getFocalDistance() { return focalDistance; }
    public void setFocalDistance(float distance) { this.focalDistance = distance; }
    public float getAperture() { return aperture; }
    public void setAperture(float aperture) { this.aperture = aperture; }
    public int getDofSamples() { return dofSamples; }
    public void setDofSamples(int samples) { this.dofSamples = samples; }

    // Enhanced DoF
    public float getAnamorphicRatio() { return anamorphicRatio; }
    public void setAnamorphicRatio(float ratio) { this.anamorphicRatio = Math.max(0.3f, Math.min(1.0f, ratio)); }
    public int getBokehBlades() { return bokehBlades; }
    public void setBokehBlades(int blades) { this.bokehBlades = blades; }
    public float getBokehRotation() { return bokehRotation; }
    public void setBokehRotation(float radians) { this.bokehRotation = radians; }
    public float getOpticalVignettingStrength() { return opticalVignettingStrength; }
    public void setOpticalVignettingStrength(float strength) { this.opticalVignettingStrength = Math.max(0.0f, Math.min(1.0f, strength)); }
    public boolean isTiltShiftEnabled() { return tiltShiftEnabled; }
    public void setTiltShiftEnabled(boolean enabled) { this.tiltShiftEnabled = enabled; }
    public float getTiltAngleX() { return tiltAngleX; }
    public void setTiltAngleX(float radians) { this.tiltAngleX = radians; }
    public float getTiltAngleY() { return tiltAngleY; }
    public void setTiltAngleY(float radians) { this.tiltAngleY = radians; }
    public float getDofChromaticStrength() { return dofChromaticStrength; }
    public void setDofChromaticStrength(float strength) { this.dofChromaticStrength = Math.max(0.0f, Math.min(0.1f, strength)); }

    // Path Tracing
    public boolean isPathTracingEnabled() { return pathTracingEnabled; }
    public void setPathTracingEnabled(boolean enabled) { this.pathTracingEnabled = enabled; }
    public int getMaxBounces() { return maxBounces; }
    public void setMaxBounces(int bounces) { this.maxBounces = bounces; }
    public boolean isCausticsEnabled() { return causticsEnabled; }
    public void setCausticsEnabled(boolean on) { this.causticsEnabled = on; }
    public int getCausticPhotons() { return causticPhotons; }
    public void setCausticPhotons(int side) { this.causticPhotons = Math.max(64, Math.min(2048, side)); }
    public float getCausticRadius() { return causticRadius; }
    public void setCausticRadius(float r) { this.causticRadius = Math.max(0.1f, Math.min(100f, r)); }
    public float[] getCausticCenter() { return causticCenter.clone(); }
    public void setCausticCenter(float x, float y, float z) { this.causticCenter = new float[]{x, y, z}; }
    public float getRoughness() { return roughness; }
    public void setRoughness(float roughness) { this.roughness = roughness; }
    public float getSkyIntensity() { return skyIntensity; }
    public void setSkyIntensity(float intensity) { this.skyIntensity = intensity; }
    public float getIndirectMultiplier() { return indirectMultiplier; }
    public void setIndirectMultiplier(float multiplier) { this.indirectMultiplier = Math.max(0, Math.min(1, multiplier)); }

    // Sky
    public int getSkyType() { return skyType; }
    public void setSkyType(int type) { this.skyType = type; }
    public float[] getNebulaColor() { return new float[]{nebulaR, nebulaG, nebulaB}; }
    public void setNebulaColor(float r, float g, float b) { nebulaR = r; nebulaG = g; nebulaB = b; }
    public float getNebulaTint() { return nebulaTint; }
    public void setNebulaTint(float v) { this.nebulaTint = Math.max(0f, Math.min(1f, v)); }

    public float getCloudDensity() { return cloudDensity; }
    public void setCloudDensity(float density) { this.cloudDensity = density; }
    public float getSkySpeed() { return skySpeed; }
    public void setSkySpeed(float speed) { this.skySpeed = speed; }
    public float getSkyTime() { return skyTime; }
    public void setSkyTime(float time) { this.skyTime = time; }
    public float getSkyParallax() { return skyParallax; }
    public void setSkyParallax(float parallax) { this.skyParallax = parallax; }

    // Lens Effects
    public boolean isLensEffectsEnabled() { return lensEffectsEnabled; }
    public void setLensEffectsEnabled(boolean enabled) { this.lensEffectsEnabled = enabled; }
    public float getLensDirtIntensity() { return lensDirtIntensity; }
    public void setLensDirtIntensity(float intensity) { this.lensDirtIntensity = intensity; }
    public float getStarburstIntensity() { return starburstIntensity; }
    public void setStarburstIntensity(float intensity) { this.starburstIntensity = intensity; }

    // Volumetric Fog
    public boolean isVolumetricFogEnabled() { return volumetricFogEnabled; }
    public void setVolumetricFogEnabled(boolean enabled) { this.volumetricFogEnabled = enabled; }
    public float getFogDensity() { return fogDensity; }
    public void setFogDensity(float density) { this.fogDensity = density; }
    public float[] getFogColor() { return fogColorVec; }
    public void setFogColor(float r, float g, float b) {
        this.fogColorVec[0] = r;
        this.fogColorVec[1] = g;
        this.fogColorVec[2] = b;
    }
    public float getFogScattering() { return fogScattering; }
    public void setFogScattering(float scattering) { this.fogScattering = scattering; }
    public int getFogSteps() { return fogSteps; }
    public void setFogSteps(int steps) { this.fogSteps = steps; }
    public boolean isFogHalo() { return fogHalo; }
    public void setFogHalo(boolean on) { this.fogHalo = on; }

    // Material
    public int getMaterialType() { return materialType; }
    public void setMaterialType(int type) { this.materialType = Math.max(0, Math.min(2, type)); }
    public float getMetalness() { return metalness; }
    public void setMetalness(float metalness) { this.metalness = Math.max(0, Math.min(1, metalness)); }
    public float getIor() { return ior; }
    public void setIor(float ior) { this.ior = Math.max(1.0f, Math.min(3.0f, ior)); }
    public boolean isDispersionEnabled() { return dispersionEnabled; }
    public void setDispersionEnabled(boolean on) { this.dispersionEnabled = on; }
    public float getDispersion() { return dispersion; }
    public void setDispersion(float b) { this.dispersion = Math.max(0f, Math.min(0.05f, b)); }
    public float getGlassHaze() { return glassHaze; }
    public void setGlassHaze(float h) { this.glassHaze = Math.max(0f, Math.min(5f, h)); }

    // Advanced Effects
    public float getReflectionIntensity() { return reflectionIntensity; }
    public void setReflectionIntensity(float intensity) { this.reflectionIntensity = Math.max(0, Math.min(1, intensity)); }
    public float getEmissiveIntensity() { return emissiveIntensity; }
    public void setEmissiveIntensity(float intensity) { this.emissiveIntensity = Math.max(0, Math.min(3, intensity)); }
    public float getSssIntensity() { return sssIntensity; }
    public void setSssIntensity(float intensity) { this.sssIntensity = Math.max(0, Math.min(2, intensity)); }
    public float getSssRadius() { return sssRadius; }
    public void setSssRadius(float radius) { this.sssRadius = Math.max(0.01f, Math.min(0.5f, radius)); }
    public float[] getSssColor() { return sssColorVec; }
    public void setSssColor(float r, float g, float b) {
        this.sssColorVec[0] = r;
        this.sssColorVec[1] = g;
        this.sssColorVec[2] = b;
    }

    // Motion Blur
    public float getShutterAngle() { return shutterAngle; }
    public void setShutterAngle(float angle) { this.shutterAngle = Math.max(0, Math.min(360, angle)); }

    // NEE + MIS
    public boolean isNeeEnabled() { return neeEnabled; }
    public void setNeeEnabled(boolean enabled) { this.neeEnabled = enabled; }

    // Adaptive Sampling
    public boolean isAdaptiveSampling() { return adaptiveSampling; }
    public void setAdaptiveSampling(boolean enabled) { this.adaptiveSampling = enabled; }
    public float getVarianceThreshold() { return varianceThreshold; }
    public void setVarianceThreshold(float threshold) { this.varianceThreshold = threshold; }
    public int getMinAdaptiveSamples() { return minAdaptiveSamples; }
    public void setMinAdaptiveSamples(int min) { this.minAdaptiveSamples = min; }

    // Erosion
    public boolean isErosionEnabled() { return erosionEnabled; }
    public void setErosionEnabled(boolean enabled) { this.erosionEnabled = enabled; }
    public float getErosionStrength() { return erosionStrength; }
    public void setErosionStrength(float strength) { this.erosionStrength = Math.max(0, Math.min(1, strength)); }
    public float getErosionTime() { return erosionTime; }
    public void setErosionTime(float time) { this.erosionTime = Math.max(0, Math.min(20, time)); }
    public float getErosionScale() { return erosionScale; }
    public void setErosionScale(float scale) { this.erosionScale = Math.max(0.1f, Math.min(5, scale)); }
    public int getErosionType() { return erosionType; }
    public void setErosionType(int type) { this.erosionType = Math.max(0, Math.min(3, type)); }

    // Crystallization
    public boolean isCrystalEnabled() { return crystalEnabled; }
    public void setCrystalEnabled(boolean enabled) { this.crystalEnabled = enabled; }
    public float getCrystalStrength() { return crystalStrength; }
    public void setCrystalStrength(float strength) { this.crystalStrength = Math.max(0, Math.min(1, strength)); }
    public float getCrystalTime() { return crystalTime; }
    public void setCrystalTime(float time) { this.crystalTime = Math.max(0, Math.min(10, time)); }
    public float getCrystalScale() { return crystalScale; }
    public void setCrystalScale(float scale) { this.crystalScale = Math.max(0.1f, Math.min(5, scale)); }
    public float getCrystalSharpness() { return crystalSharpness; }
    public void setCrystalSharpness(float sharpness) { this.crystalSharpness = Math.max(0.5f, Math.min(5, sharpness)); }

    // Moss/Lichen
    public boolean isMossEnabled() { return mossEnabled; }
    public void setMossEnabled(boolean enabled) { this.mossEnabled = enabled; }
    public float getMossStrength() { return mossStrength; }
    public void setMossStrength(float strength) { this.mossStrength = Math.max(0, Math.min(1, strength)); }
    public float getMossTime() { return mossTime; }
    public void setMossTime(float time) { this.mossTime = Math.max(0, Math.min(10, time)); }
    public float getMossScale() { return mossScale; }
    public void setMossScale(float scale) { this.mossScale = Math.max(0.1f, Math.min(5, scale)); }
    public float getMossColorR() { return mossColorR; }
    public float getMossColorG() { return mossColorG; }
    public float getMossColorB() { return mossColorB; }
    public void setMossColor(float r, float g, float b) {
        this.mossColorR = r;
        this.mossColorG = g;
        this.mossColorB = b;
    }
    public float getMossNormalThreshold() { return mossNormalThreshold; }
    public void setMossNormalThreshold(float threshold) { this.mossNormalThreshold = Math.max(0, Math.min(1, threshold)); }


    // Boolean Operations
    public boolean isBooleanEnabled() { return booleanEnabled; }
    public void setBooleanEnabled(boolean enabled) { this.booleanEnabled = enabled; }
    public int getBooleanOp() { return booleanOp; }
    public void setBooleanOp(int op) { this.booleanOp = Math.max(1, Math.min(5, op)); }
    public String getBoolSecondaryType() { return boolSecondaryType; }
    public void setBoolSecondaryType(String type) { this.boolSecondaryType = type; }
    public float getBoolOffsetX() { return boolOffsetX; }
    public void setBoolOffsetX(float x) { this.boolOffsetX = x; }
    public float getBoolOffsetY() { return boolOffsetY; }
    public void setBoolOffsetY(float y) { this.boolOffsetY = y; }
    public float getBoolOffsetZ() { return boolOffsetZ; }
    public void setBoolOffsetZ(float z) { this.boolOffsetZ = z; }
    public float getBoolScale() { return boolScale; }
    public void setBoolScale(float scale) { this.boolScale = Math.max(0.01f, Math.min(10f, scale)); }
    public float getBoolBlend() { return boolBlend; }
    public void setBoolBlend(float blend) { this.boolBlend = Math.max(0f, Math.min(2f, blend)); }
    public float getBoolRotX() { return boolRotX; }
    public void setBoolRotX(float v) { this.boolRotX = v; }
    public float getBoolRotY() { return boolRotY; }
    public void setBoolRotY(float v) { this.boolRotY = v; }
    public float getBoolRotZ() { return boolRotZ; }
    public void setBoolRotZ(float v) { this.boolRotZ = v; }
    public float getNestThreshold() { return nestThreshold; }
    public void setNestThreshold(float v) { this.nestThreshold = Math.max(0.01f, Math.min(1.0f, v)); }
    public float getNestRepeatScale() { return nestRepeatScale; }
    public void setNestRepeatScale(float v) { this.nestRepeatScale = Math.max(0.5f, Math.min(50.0f, v)); }
    public float getNestRotation() { return nestRotation; }
    public void setNestRotation(float v) { this.nestRotation = Math.max(0f, Math.min(360f, v)); }
    public float getNestMix() { return nestMix; }
    public void setNestMix(float v) { this.nestMix = Math.max(0f, Math.min(1f, v)); }

    // Custom Gradient
    public GradientPalette getCustomGradient() { return customGradient; }
    public void setCustomGradient(GradientPalette gradient) { this.customGradient = gradient; }

    // ========================================================================
    // Builder-style setters (return this for chaining)
    // These return AbstractFractalParams but subclasses can override
    // ========================================================================

    @SuppressWarnings("unchecked")
    protected <T extends AbstractFractalParams> T self() {
        return (T) this;
    }

    public <T extends AbstractFractalParams> T fov(float degrees) {
        this.fov = (float) Math.toRadians(degrees);
        return self();
    }

    public <T extends AbstractFractalParams> T raySteps(int max) {
        this.maxRaySteps = max;
        return self();
    }

    public <T extends AbstractFractalParams> T epsilon(float epsilon) {
        this.epsilon = epsilon;
        return self();
    }

    public <T extends AbstractFractalParams> T lightDirection(float x, float y, float z) {
        setLightDirection(x, y, z);
        return self();
    }

    public <T extends AbstractFractalParams> T lightColor(float r, float g, float b) {
        setLightColor(r, g, b);
        return self();
    }

    public <T extends AbstractFractalParams> T lightIntensity(float intensity) {
        this.lightIntensity = intensity;
        return self();
    }

    public <T extends AbstractFractalParams> T ambientColor(float r, float g, float b) {
        setAmbientColor(r, g, b);
        return self();
    }

    public <T extends AbstractFractalParams> T ambientIntensity(float intensity) {
        this.ambientIntensity = intensity;
        return self();
    }

    public <T extends AbstractFractalParams> T materialHue(float r, float g, float b) {
        setMaterialHue(r, g, b);
        return self();
    }

    public <T extends AbstractFractalParams> T shadowSoftness(float softness) {
        this.shadowSoftness = softness;
        return self();
    }

    public <T extends AbstractFractalParams> T shadowSteps(int steps) {
        this.shadowSteps = steps;
        return self();
    }

    public <T extends AbstractFractalParams> T aoSteps(int steps) {
        this.aoSteps = steps;
        return self();
    }

    public <T extends AbstractFractalParams> T aoIntensity(float intensity) {
        this.aoIntensity = intensity;
        return self();
    }

    public <T extends AbstractFractalParams> T glowIntensity(float intensity) {
        this.glowIntensity = intensity;
        return self();
    }

    public <T extends AbstractFractalParams> T specularIntensity(float intensity) {
        this.specularIntensity = intensity;
        return self();
    }

    public <T extends AbstractFractalParams> T specularPower(float power) {
        this.specularPower = power;
        return self();
    }

    public <T extends AbstractFractalParams> T renderMode(int mode) {
        this.renderMode = mode;
        return self();
    }

    public <T extends AbstractFractalParams> T dofEnabled(boolean enabled) {
        this.dofEnabled = enabled;
        return self();
    }

    public <T extends AbstractFractalParams> T focalDistance(float distance) {
        this.focalDistance = distance;
        return self();
    }

    public <T extends AbstractFractalParams> T aperture(float aperture) {
        this.aperture = aperture;
        return self();
    }

    public <T extends AbstractFractalParams> T dofSamples(int samples) {
        this.dofSamples = samples;
        return self();
    }

    // Ocean
    public boolean isOceanEnabled() { return oceanEnabled; }
    public void setOceanEnabled(boolean enabled) { this.oceanEnabled = enabled; }
    public float getOceanHeight() { return oceanHeight; }
    public void setOceanHeight(float height) { this.oceanHeight = height; }
    public float getOceanColorR() { return oceanColorR; }
    public float getOceanColorG() { return oceanColorG; }
    public float getOceanColorB() { return oceanColorB; }
    public void setOceanColor(float r, float g, float b) {
        this.oceanColorR = r;
        this.oceanColorG = g;
        this.oceanColorB = b;
    }
    public float getOceanWaveScale() { return oceanWaveScale; }
    public void setOceanWaveScale(float scale) { this.oceanWaveScale = scale; }
    public float getOceanWaveHeight() { return oceanWaveHeight; }
    public void setOceanWaveHeight(float height) { this.oceanWaveHeight = height; }
    public float getOceanSpeed() { return oceanSpeed; }
    public void setOceanSpeed(float speed) { this.oceanSpeed = speed; }
    public float getOceanTime() { return oceanTime; }
    public void setOceanTime(float time) { this.oceanTime = time; }
    public float getOceanClarity() { return oceanClarity; }
    public void setOceanClarity(float clarity) { this.oceanClarity = Math.max(0f, clarity); }
}
