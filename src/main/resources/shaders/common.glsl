/**
 * Common GLSL utilities for Fractaliz3r
 *
 * This file is included first in all fractal shaders.
 */

// ============================================================================
// Constants
// ============================================================================

const float PI = 3.14159265359;
const float TAU = 6.28318530718;
const float MAX_DISTANCE = 100.0;
// How far a ray is marched. MAX_DISTANCE alone cut the scene away on a sphere around a camera
// backing out: at 100 units a Mandelbulb is still twenty pixels wide. The camera's own
// distance to the scene is added (main), so the limit follows a camera that leaves.
float gFarLimit = MAX_DISTANCE;
const float MIN_EPSILON = 0.000001;
const float STEP_FACTOR = 0.9;
const float NORMAL_EPSILON = 0.00001;

const int RENDER_MODE_FINAL = 0;
const int RENDER_MODE_NORMALS = 1;
const int RENDER_MODE_DEPTH = 2;
const int RENDER_MODE_AO = 3;
const int RENDER_MODE_SHADOW = 4;
const int RENDER_MODE_DIFFUSE = 5;
const int RENDER_MODE_SPECULAR = 6;
const int RENDER_MODE_ORBIT_TRAP = 7;
const int RENDER_MODE_ITERATIONS = 8;

const int MATERIAL_LAMBERTIAN = 0;
const int MATERIAL_METALLIC = 1;
const int MATERIAL_GLASS = 2;

const int EXTRA_LIGHT_OFF = 0;
const int EXTRA_LIGHT_DIRECTIONAL = 1;
const int EXTRA_LIGHT_POINT = 2;
const int EXTRA_LIGHT_SPOT = 3;
const int EXTRA_LIGHT_BEAM = 4;

// ============================================================================
// Common Uniforms
// ============================================================================

uniform vec2 resolution;
uniform vec2 tileOffset;       // [0,1] tile position in full image (default: 0,0)
uniform vec2 tileScale;        // [0,1] tile fraction of full image (default: 1,1)
uniform vec2 fullResolution;   // full image resolution in pixels (default: = resolution)
uniform int sampleIndex;
uniform float time;

uniform vec3 camPos;
uniform vec4 camQuat;
// The same camera as camPos without the float rounding (Camera holds it in double), for a
// march formed in double at a deep zoom. Unused, and so absent, in a program that does not.
uniform dvec3 camPosD;
uniform float fov;
uniform float tanHalfFov;   // tan(radians(fov) * 0.5), computed once per frame
uniform int projectionMode;

uniform vec3 lightDir;
uniform vec3 lightColor;
uniform float lightIntensity;
uniform vec3 ambientColor;
uniform float ambientIntensity;
uniform int extraLightType;
uniform int extraLightAttachToCamera;
uniform vec3 extraLightPos;
uniform vec3 extraLightDir;
uniform vec3 extraLightColor;
uniform float extraLightIntensity;
uniform float extraLightRange;
uniform float extraLightAreaRadius;
uniform float extraLightConeAngle;
uniform float extraLightConeSoftness;

uniform vec3 baseHue;
uniform int paletteIndex;
uniform float colorStrength;
uniform float paletteOffset;
uniform int coloringMode;
uniform int trapMode;

uniform float qualityMultiplier;
uniform int maxRaySteps;
uniform float baseEpsilon;
uniform float pixelRadius;      // Cone tracing: tan(fov/2) / (height/2), 0 = disabled
uniform float fudgeFactor;      // DE step multiplier (default 1.0)
uniform int refinementSteps;    // Binary search refinement after hit (0 = disabled)
uniform float stepRelaxation;   // Over-relaxation factor (0 = disabled, up to 1.0)

uniform float detailLOD;      // extra DE iterations per octave of zoom (0 = off)
uniform int detailLODMax;     // ceiling on those extra iterations
uniform float shadowSoftness;
uniform int shadowSteps;
uniform int aoSteps;
uniform float aoIntensity;
uniform float glowIntensity;
uniform float rimIntensity;
uniform float specularIntensity;
uniform float specularPower;

// The probe (raytracer.glsl, main): non-zero while the engine asks the scene where a few
// camera rays land. Its rays are the pinhole rays, whatever the depth of field says.
uniform int probeMode;

uniform int dofEnabled;
uniform float focalDistance;
uniform float aperture;
uniform int dofSamples;
uniform float anamorphicRatio;
uniform int bokehBlades;
uniform float bokehRotation;
uniform float opticalVignettingStrength;
uniform int tiltShiftEnabled;
uniform float tiltAngleX;
uniform float tiltAngleY;
uniform float dofChromaticStrength;

uniform int renderMode;

uniform int pathTracingEnabled;
uniform int maxBounces;
uniform float roughness;
uniform float skyIntensity;
uniform float indirectMultiplier;

uniform int materialType;
uniform float metalness;
uniform float ior;
// Spectral dispersion (path tracing only): each path carries one wavelength, glass bends
// it by Cauchy's n(l) = n_d + B (1/l^2 - 1/l_d^2) with l in micrometres and l_d the d
// line (587.6 nm), and the first dispersive refraction tints the path by the colour of
// its wavelength, normalised so the mean over 400-700 nm is white. Off: no draw, no branch
// taken, bit-exact with the plain render.
uniform int dispersionEnabled;
uniform float dispersion;          // Cauchy B, micrometres squared: crown glass 0.004, flint 0.013
// The glass's haze (path tracing only): scattering inside the glass, per unit length, 0 for
// a clear glass. A hazy glass shows the beam that crosses it (raytracer.glsl, hazeInScatter)
// and dims what passes through it, on the path tracer's and the photon pass's side alike.
uniform float glassHaze;
// A metal no rougher than this reflects a beam into a beam: the beam's path in the fog
// follows it (raytracer.glsl, beamPath), and the photon pass leaves that light to it.
const float MIRROR_ROUGHNESS = 0.05;

float dispersedIor(float nD, float lambdaNm) {
    float l = lambdaNm * 0.001;
    return nD + dispersion * (1.0 / (l * l) - 1.0 / (0.5876 * 0.5876));
}

float cmfLobe(float l, float mu, float s1, float s2) {
    float s = l < mu ? s1 : s2;
    float t = (l - mu) / s;
    return exp(-0.5 * t * t);
}

// Linear sRGB response of one wavelength: Wyman, Sloan and Shirley's multi-lobe fit of the
// CIE 1931 matching functions, XYZ to linear sRGB, negatives clamped, divided by the mean
// over 400-700 nm (0.58696, 0.38446, 0.36258) so a uniformly drawn wavelength averages to
// white.
vec3 spectralTint(float l) {
    float x = 1.056 * cmfLobe(l, 599.8, 37.9, 31.0) + 0.362 * cmfLobe(l, 442.0, 16.0, 26.7) - 0.065 * cmfLobe(l, 501.1, 20.4, 26.2);
    float y = 0.821 * cmfLobe(l, 568.8, 46.9, 40.5) + 0.286 * cmfLobe(l, 530.9, 16.3, 31.1);
    float z = 1.217 * cmfLobe(l, 437.0, 11.8, 36.0) + 0.681 * cmfLobe(l, 459.0, 26.0, 13.8);
    vec3 rgb = vec3( 3.2406 * x - 1.5372 * y - 0.4986 * z,
                    -0.9689 * x + 1.8758 * y + 0.0415 * z,
                     0.0557 * x - 0.2040 * y + 1.0570 * z);
    return max(rgb, 0.0) / vec3(0.58696, 0.38446, 0.36258);
}

uniform sampler2D envMap;
uniform int useEnvMap;
uniform float envRotation;
uniform float envLightingMix;

uniform int skyType;
uniform float cloudDensity;
// The nebula used to be coloured straight from the fractal palette, which meant the sky
// and the object always shared a hue and a single-hue gradient turned the whole frame one
// colour. nebulaTint blends towards a colour of its own: 0 keeps the historical
// behaviour, 1 detaches the sky from the palette entirely.
uniform vec3 nebulaColor;
uniform float nebulaTint;
uniform float skySpeed;
uniform float skyTime;
uniform float skyParallax;

// Gradient Palette (1D texture)
uniform sampler2D paletteTexture;

// Blue Noise (64x64 RG32F, tiling)
uniform sampler2D blueNoiseTex;

// Volumetric Fog
uniform int volumetricFogEnabled;
uniform float fogDensity;
uniform vec3 fogColor;
uniform float fogScattering;
uniform int fogHalo;               // second-order scattering of the beam in the fog, the halo (raytracer.glsl, beamHalo) // Anisotropy
uniform int fogSteps;

// Advanced Effects
uniform float reflectionIntensity;
uniform float emissiveIntensity;
uniform float sssIntensity;
uniform float sssRadius;
uniform vec3 sssColor;

// Audio-reactive uniforms
uniform int audioEnabled;
uniform float audioLevel;
uniform float audioBeat;
uniform float audioOnset;
uniform float audioBands[8];
uniform float audioReactPower;
uniform float audioReactColor;
uniform float audioReactGlow;
uniform float audioReactFOV;
uniform float audioReactOnset;
uniform float audioReactFog;
uniform float audioReactShake;       // Camera shake intensity
uniform float audioReactWarp;        // Space warp intensity
uniform float audioReactPaletteJump; // Palette jump intensity
uniform int audioFrameIndex;         // Deterministic per-frame counter

// Adaptive Sampling
uniform int adaptiveSampling;        // 0 = off, 1 = on
uniform float varianceThreshold;     // Convergence threshold (default 0.005)
uniform int minAdaptiveSamples;      // Min samples before convergence check (default 8)

// Erosion
uniform int erosionEnabled;          // 0 = off, 1 = on
uniform float erosionStrength;       // 0-1, overall intensity
uniform float erosionTime;           // 0-20, progression (animatable)
uniform float erosionScale;          // 0.1-5, world-space feature scale
uniform int erosionType;             // 0=All, 1=Hydraulic, 2=Thermal, 3=Cracks

// Crystallization
uniform int crystalEnabled;          // 0 = off, 1 = on
uniform float crystalStrength;       // 0-1
uniform float crystalTime;           // 0-10, growth progression
uniform float crystalScale;          // 0.1-5, crystal size
uniform float crystalSharpness;      // 0.5-5, edge sharpness

// Moss/Lichen
uniform int mossEnabled;             // 0 = off, 1 = on
uniform float mossStrength;          // 0-1
uniform float mossTime;              // 0-10, growth progression
uniform float mossScale;             // 0.1-5, patch size
uniform vec3 mossColor;              // default (0.15, 0.35, 0.08) = dark green
uniform float mossNormalThreshold;   // 0-1, default 0.3


// Ocean & Floor
uniform int oceanEnabled;
uniform float oceanHeight;
uniform vec3 oceanColor;
uniform float oceanWaveScale;
uniform float oceanWaveHeight;
uniform float oceanSpeed;
uniform float oceanTime;
uniform float oceanClarity;   // the water's mean free path; 0 = opaque (a tinted surface, as it always was)

// ============================================================================
// Math & Random Helpers
// ============================================================================

// Henyey-Greenstein Phase Function for volumetric scattering
float phaseHG(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (pow(1.0 + g2 - 2.0 * g * cosTheta, 1.5) * 4.0 * PI);
}

float hash3D(ivec3 p) {
    uvec3 v = uvec3(p);
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    return float(v.x) / 4294967295.0;
}

float hash1(uint n) {
    n = (n << 13U) ^ n;
    n = n * (n * n * 15731U + 789221U) + 1376312589U;
    return float(n & uint(0x7fffffffU)) / 2147483647.0;
}

float noise(vec3 p) {
    ivec3 i = ivec3(floor(p));
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(mix(hash3D(i + ivec3(0,0,0)), hash3D(i + ivec3(1,0,0)), f.x),
            mix(hash3D(i + ivec3(0,1,0)), hash3D(i + ivec3(1,1,0)), f.x), f.y),
        mix(mix(hash3D(i + ivec3(0,0,1)), hash3D(i + ivec3(1,0,1)), f.x),
            mix(hash3D(i + ivec3(0,1,1)), hash3D(i + ivec3(1,1,1)), f.x), f.y), f.z);
}

float fbm(vec3 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 5; ++i) {
        v += a * noise(p);
        p = p * 2.0 + vec3(10.0);
        a *= 0.5;
    }
    return v;
}

// Lightweight fbm (3 octaves) for erosion displacement
float fbmLow(vec3 p) {
    float n0 = noise(p);
    float n1 = noise(p * 2.0 + vec3(10.0));
    float n2 = noise(p * 4.0 + vec3(30.0));
    return n0 * 0.5 + n1 * 0.25 + n2 * 0.125;
}

float warpedFbm(vec3 p) {
    vec3 q = vec3(fbm(p), fbm(p + vec3(5.2, 1.3, 2.8)), fbm(p + vec3(1.3, 2.8, 5.2)));
    return fbm(p + 1.0 * q);
}

// Triplanar noise: blend 3 projected noise lookups weighted by surface normal
float triplanarNoise(vec3 pos, vec3 normal, float freq) {
    vec3 w = abs(normal);
    w = w / (w.x + w.y + w.z + 1e-6);
    float nx = noise(vec3(pos.yz * freq, 7.3));
    float ny = noise(vec3(pos.xz * freq, 3.7));
    float nz = noise(vec3(pos.xy * freq, 5.1));
    return w.x * nx + w.y * ny + w.z * nz;
}

// === Parameterized erosion functions (used by node graph per-node effects) ===
float erosionMaxDisplacementP(float pStrength, float pTime, float pScale) {
    return (0.2 + 0.5 + 0.35) * pTime * pStrength * pScale * 0.05;
}

float getErosionDisplacementP(vec3 pos, float pStrength, float pTime, float pScale, int pType) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;

    float weathering = 0.0, hydraulic = 0.0, thermal = 0.0;

    if (pType == 0 || pType == 3) {
        weathering = (fbmLow(p * 8.0 + vec3(42.0)) - 0.4) * 0.2;
    }
    if (pType == 0 || pType == 1) {
        vec3 flowP = vec3(p.x, p.y * 0.25, p.z);
        vec3 wp = flowP * 2.5;
        float warp = fbmLow(wp);
        float raw = pow(fbmLow(wp + warp * 1.0), 1.5) * 0.5;
        hydraulic = raw * (1.0 + 0.3 * (1.0 - p.y));
    }
    if (pType == 0 || pType == 2) {
        thermal = fbmLow(p * 1.5 + vec3(13.0, 7.0, 19.0)) * 0.35;
    }

    return (weathering + hydraulic + thermal) * t * pScale * 0.05;
}

// Maximum possible erosion displacement magnitude for proximity gating
float erosionMaxDisplacement() {
    return erosionMaxDisplacementP(erosionStrength, erosionTime, erosionScale);
}

float getErosionDisplacement(vec3 pos) {
    if (erosionEnabled == 0) return 0.0;
    return getErosionDisplacementP(pos, erosionStrength, erosionTime, erosionScale, erosionType);
}

// Voronoi / cellular noise — returns vec2(minDist, secondMinDist)
vec2 voronoi3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    float d1 = 1e10;
    float d2 = 1e10;
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                vec3 neighbor = vec3(float(x), float(y), float(z));
                vec3 cellPos = neighbor + vec3(
                    hash3D(ivec3(i + neighbor)),
                    hash3D(ivec3(i + neighbor) + ivec3(127, 311, 74)),
                    hash3D(ivec3(i + neighbor) + ivec3(269, 183, 47))
                );
                float d = length(f - cellPos);
                if (d < d1) { d2 = d1; d1 = d; }
                else if (d < d2) { d2 = d; }
            }
        }
    }
    return vec2(d1, d2);
}

// Lighter erosion for shadow/AO (2 octaves, no hydraulic warp)
float getErosionDisplacementLightP(vec3 pos, float pStrength, float pTime, float pScale, int pType) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;

    float weathering = 0.0;
    float hydraulic = 0.0;
    float thermal = 0.0;

    if (pType == 0 || pType == 3) {
        float n1 = noise(p * 8.0 + vec3(42.0)) * 0.5;
        float n2 = noise(p * 16.0 + vec3(42.0)) * 0.25;
        weathering = (n1 + n2 - 0.3) * 0.2;
    }
    if (pType == 0 || pType == 1) {
        vec3 flowP = vec3(p.x, p.y * 0.25, p.z);
        float n1 = noise(flowP * 2.5) * 0.5;
        float n2 = noise(flowP * 5.0) * 0.25;
        float raw = pow(max(0.0, n1 + n2), 1.5) * 0.5;
        hydraulic = raw * (1.0 + 0.3 * (1.0 - p.y));
    }
    if (pType == 0 || pType == 2) {
        float n1 = noise(p * 1.5 + vec3(13.0, 7.0, 19.0)) * 0.5;
        float n2 = noise(p * 3.0 + vec3(13.0, 7.0, 19.0)) * 0.25;
        thermal = (n1 + n2) * 0.35;
    }

    return (weathering + hydraulic + thermal) * t * pScale * 0.05;
}

float getErosionDisplacementLight(vec3 pos) {
    if (erosionEnabled == 0) return 0.0;
    return getErosionDisplacementLightP(pos, erosionStrength, erosionTime, erosionScale, erosionType);
}

// ============================================================================
// Crystallization — sharp Voronoi facets growing outward from surface
// ============================================================================

// === Parameterized crystal functions (used by node graph per-node effects) ===
float crystalMaxDisplacementP(float pStrength, float pTime, float pScale) {
    return pTime * pStrength * pScale * 0.3 * 0.1;
}

float getCrystalDisplacementP(vec3 pos, float pStrength, float pTime, float pScale, float pSharpness) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;
    vec2 v = voronoi3D(p * 4.0 + vec3(77.0, 33.0, 55.0));
    float edgeDist = v.y - v.x;
    float facet = pow(max(0.0, 1.0 - edgeDist * pSharpness), 2.0);
    vec2 v2 = voronoi3D(p * 12.0 + vec3(11.0, 22.0, 33.0));
    float fine = pow(max(0.0, 1.0 - (v2.y - v2.x) * pSharpness * 1.5), 3.0);
    return -(facet * 0.25 + fine * 0.05) * t * pScale * 0.1;
}

float getCrystalDisplacementLightP(vec3 pos, float pStrength, float pTime, float pScale, float pSharpness) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;
    vec2 v = voronoi3D(p * 4.0 + vec3(77.0, 33.0, 55.0));
    float edgeDist = v.y - v.x;
    float facet = pow(max(0.0, 1.0 - edgeDist * pSharpness), 2.0);
    return -(facet * 0.25) * t * pScale * 0.1;
}

float crystalMaxDisplacement() {
    return crystalMaxDisplacementP(crystalStrength, crystalTime, crystalScale);
}

float getCrystalDisplacement(vec3 pos) {
    if (crystalEnabled == 0) return 0.0;
    return getCrystalDisplacementP(pos, crystalStrength, crystalTime, crystalScale, crystalSharpness);
}

float getCrystalDisplacementLight(vec3 pos) {
    if (crystalEnabled == 0) return 0.0;
    return getCrystalDisplacementLightP(pos, crystalStrength, crystalTime, crystalScale, crystalSharpness);
}

// ============================================================================
// Moss/Lichen — organic growth on surfaces
// ============================================================================

// === Parameterized moss functions (used by node graph per-node effects) ===
float mossMaxDisplacementP(float pStrength, float pTime, float pScale) {
    return pTime * pStrength * pScale * 0.05 * 0.2;
}

float getMossDisplacementP(vec3 pos, float pStrength, float pTime, float pScale) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;
    float patches = fbmLow(p * 3.0 + vec3(91.0, 17.0, 53.0));
    float detail = noise(p * 12.0 + vec3(7.0)) * 0.3;
    float growth = max(0.0, patches + detail - 0.3);
    return -growth * 0.05 * t * pScale * 0.2;
}

float getMossDisplacementLightP(vec3 pos, float pStrength, float pTime, float pScale) {
    vec3 p = pos / pScale;
    float t = pTime * pStrength;
    float n1 = noise(p * 3.0 + vec3(91.0, 17.0, 53.0)) * 0.5;
    float n2 = noise(p * 6.0 + vec3(91.0, 17.0, 53.0)) * 0.25;
    float growth = max(0.0, n1 + n2 - 0.2);
    return -growth * 0.05 * t * pScale * 0.2;
}

float mossMaxDisplacement() {
    return mossMaxDisplacementP(mossStrength, mossTime, mossScale);
}

float getMossDisplacement(vec3 pos) {
    if (mossEnabled == 0) return 0.0;
    return getMossDisplacementP(pos, mossStrength, mossTime, mossScale);
}

float getMossDisplacementLight(vec3 pos) {
    if (mossEnabled == 0) return 0.0;
    return getMossDisplacementLightP(pos, mossStrength, mossTime, mossScale);
}

// Factor for coloring (0 = no moss, 1 = full moss)
// mossNormalThreshold: 0 = grows everywhere, 1 = only on horizontal surfaces and crevices
float getMossFactor(vec3 pos, vec3 normal, float ao) {
    if (mossEnabled == 0) return 0.0;
    vec3 p = pos / mossScale;
    float t = clamp(mossTime * mossStrength, 0.0, 5.0);
    // Horizontal surface preference (normal.y > threshold)
    float upFacing = smoothstep(mossNormalThreshold - 0.1, mossNormalThreshold + 0.2, normal.y);
    // Crevice preference (low AO = occluded = crevice)
    float crevice = 1.0 - smoothstep(0.2, 0.8, ao);
    // Combine: upFacing OR crevice
    float placement = max(upFacing, crevice * 0.8);
    // When threshold is low, moss grows almost everywhere
    placement = mix(1.0, placement, mossNormalThreshold);
    // Organic patchiness — fbmLow returns [0, 0.875], remap to wide coverage
    float patches = fbmLow(p * 3.0 + vec3(91.0, 17.0, 53.0));
    float patchMask = smoothstep(0.1, 0.6, patches);
    float growth = patchMask * placement * t;
    return clamp(growth, 0.0, 1.0);
}

uint pcg_hash(uint seed) {
    uint state = seed * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float random(inout uint seed) {
    seed = pcg_hash(seed);
    return float(seed) / 4294967295.0;
}

vec2 random2(inout uint seed) { return vec2(random(seed), random(seed)); }
vec3 random3(inout uint seed) { return vec3(random(seed), random(seed), random(seed)); }

uint initRandom(vec2 fragCoord, int sampleIdx) {
    return uint(fragCoord.x) * 1973u + uint(fragCoord.y) * 9277u + uint(sampleIdx) * 26699u;
}

// ============================================================================
// Palette & Material
// ============================================================================

// Environment palette — clamp to avoid wrap discontinuity at edges
vec3 getSmoothPalette(float t) {
    return texture(paletteTexture, vec2(clamp(t, 0.0, 1.0), 0.5)).rgb;
}

// Fractal palette — fract for cyclic wrapping on orbit traps
vec3 getPresetPalette(float t) {
    return texture(paletteTexture, vec2(fract(t), 0.5)).rgb;
}

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0/3.0, 2.0/3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 remapTrapFactors(vec3 factors, vec3 hitPos) {
    if (trapMode == 0) return factors;

    float depth = factors.z; // always keep original depth

    if (trapMode == 1) {
        // Sphere trap: distance to origin + angular
        float d = length(hitPos);
        float structural = 1.0 - exp(-d * 2.0);
        float flow = atan(hitPos.x, hitPos.z) / 6.2832 + 0.5;
        return vec3(structural, flow, depth);
    }
    if (trapMode == 2) {
        // Line X trap: distance to X axis + angular around X
        float d = length(hitPos.yz);
        float structural = 1.0 - exp(-d * 3.0);
        float flow = atan(hitPos.y, hitPos.z) / 6.2832 + 0.5;
        return vec3(structural, flow, depth);
    }
    if (trapMode == 3) {
        // Line Y trap: distance to Y axis + angular around Y
        float d = length(hitPos.xz);
        float structural = 1.0 - exp(-d * 3.0);
        float flow = atan(hitPos.x, hitPos.z) / 6.2832 + 0.5;
        return vec3(structural, flow, depth);
    }
    if (trapMode == 4) {
        // Line Z trap: distance to Z axis + angular around Z
        float d = length(hitPos.xy);
        float structural = 1.0 - exp(-d * 3.0);
        float flow = atan(hitPos.x, hitPos.y) / 6.2832 + 0.5;
        return vec3(structural, flow, depth);
    }
    if (trapMode == 5) {
        // Cross trap: min distance to any axis + which-axis indicator
        float dx = length(hitPos.yz);
        float dy = length(hitPos.xz);
        float dz = length(hitPos.xy);
        float minD = min(dx, min(dy, dz));
        float structural = 1.0 - exp(-minD * 3.0);
        float flow = (minD == dx) ? 0.0 : (minD == dy) ? 0.333 : 0.667;
        return vec3(structural, flow, depth);
    }
    if (trapMode == 6) {
        // Grid trap: fract-based 3D cell + per-cell hash
        vec3 cell = floor(hitPos * 3.0);
        vec3 f = fract(hitPos * 3.0);
        float structural = 1.0 - exp(-length(f - 0.5) * 4.0);
        float flow = fract(sin(dot(cell, vec3(12.9898, 78.233, 45.164))) * 43758.5453);
        return vec3(structural, flow, depth);
    }

    return factors;
}

// Forward declaration: DE_simple is defined in fractal shader (included after common.glsl)
float DE_simple(vec3 pos);

vec3 applyMaterial(vec3 factors, vec3 hitPos, vec3 normal, vec3 rayDir) {
    float structural = factors.x;
    float flow = factors.y;
    float depth = factors.z;

    // Modes 9-12: geometry-based (scale-invariant, bypass orbit traps)
    if (coloringMode == 9) {
        // Normal Map: surface orientation → palette lookup
        float t = dot(normal, normalize(vec3(1.0, 0.8, 0.6))) * 0.5 + 0.5;
        t = t * colorStrength + paletteOffset;
        return getPresetPalette(t);
    }
    if (coloringMode == 10) {
        // Triplanar: 3D noise projected via triplanar mapping
        float freq = colorStrength * 5.0;
        float n1 = triplanarNoise(hitPos, normal, freq);
        float n2 = triplanarNoise(hitPos, normal, freq * 2.7 + 3.1);
        float t = n1 * 0.7 + n2 * 0.3;
        t = t * colorStrength + paletteOffset;
        vec3 color = getPresetPalette(t);
        // Edge darkening from normal curvature
        float edge = 1.0 - pow(abs(dot(normal, rayDir)), 0.5);
        color *= 1.0 - edge * 0.3;
        return color;
    }
    if (coloringMode == 11) {
        // Curvature: Laplacian of DE → concave/convex → palette
        float eps = max(length(hitPos - camPos) * 0.001, 0.0001);
        float d0 = DE_simple(hitPos);
        float dx = DE_simple(hitPos + vec3(eps, 0.0, 0.0)) + DE_simple(hitPos - vec3(eps, 0.0, 0.0));
        float dy = DE_simple(hitPos + vec3(0.0, eps, 0.0)) + DE_simple(hitPos - vec3(0.0, eps, 0.0));
        float dz = DE_simple(hitPos + vec3(0.0, 0.0, eps)) + DE_simple(hitPos - vec3(0.0, 0.0, eps));
        float laplacian = (dx + dy + dz - 6.0 * d0) / (eps * eps);
        // Normalize: positive = convex, negative = concave
        float t = laplacian * eps * colorStrength * 0.5;
        t = clamp(t * 0.5 + 0.5, 0.0, 1.0) + paletteOffset;
        return getPresetPalette(t);
    }
    if (coloringMode == 12) {
        // Fresnel: view-dependent rim lighting → palette
        float fr = pow(1.0 - abs(dot(normal, rayDir)), 2.0);
        float t = fr * colorStrength + paletteOffset;
        return getPresetPalette(t);
    }

    // Modes 6-8 bypass the palette entirely
    if (coloringMode == 6) {
        // HSV Direct: 3 factors independently control Hue/Saturation/Value
        float h = fract(flow * colorStrength + paletteOffset);
        float s = mix(0.4, 1.0, structural);
        float v = mix(0.3, 1.0, 1.0 - depth * 0.7);
        return hsv2rgb(vec3(h, s, v));
    }
    if (coloringMode == 7) {
        // Dual Palette: two independent palette lookups blended by depth
        float t1 = structural * colorStrength + paletteOffset;
        float t2 = flow * colorStrength * 1.5 + paletteOffset + 0.5;
        vec3 c1 = getPresetPalette(t1);
        vec3 c2 = getPresetPalette(t2);
        vec3 color = mix(c1, c2, depth);
        color *= 1.0 - depth * 0.3;
        return color;
    }
    if (coloringMode == 8) {
        // Neon: HSV with high saturation, sharp hue bands from all 3 factors
        float h = fract(floor((structural + flow) * colorStrength * 8.0) / 8.0 + paletteOffset);
        float s = 0.9;
        float v = mix(0.5, 1.0, 1.0 - depth * 0.5);
        vec3 color = hsv2rgb(vec3(h, s, v));
        // Add glow on structural edges
        color += hsv2rgb(vec3(h, 0.5, 1.0)) * smoothstep(0.3, 0.7, structural) * 0.3;
        return color;
    }

    // Modes 0-5: palette-based coloring
    float t;

    if (coloringMode == 1) {
        // Iteration Bands: sharp discrete color bands by depth
        t = floor(depth * 12.0) / 12.0 * colorStrength + paletteOffset;
    } else if (coloringMode == 2) {
        // Distance: proximity/structural based coloring
        t = structural * colorStrength + paletteOffset;
    } else if (coloringMode == 3) {
        // Angular: atan2-based spiral patterns from flow vs structural
        t = atan(flow - 0.5, structural - 0.5) / 6.2832 + 0.5;
        t = t * colorStrength + paletteOffset;
    } else if (coloringMode == 4) {
        // Blend: equal weight mix of all three factors
        t = (structural + flow + depth) * 0.333 * colorStrength + paletteOffset;
    } else if (coloringMode == 5) {
        // Contour: high-frequency sine stripes (topographic map effect)
        float combined = flow * 3.0 + structural * 2.0 + depth;
        t = sin(combined * colorStrength * 20.0) * 0.5 + 0.5 + paletteOffset;
    } else {
        // Standard (mode 0): original flow + depth coloring
        t = flow * colorStrength + paletteOffset + depth * 0.1;
    }

    vec3 color = getPresetPalette(t);

    // Structural highlights (shared across palette modes)
    vec3 highlight = mix(vec3(1.0), color * 1.5, 0.5);
    color = mix(color, highlight, clamp(structural * 0.9, 0.0, 1.0));

    // Depth darkening
    color *= 1.0 - depth * 0.4;

    return color;
}

// ============================================================================
// Star Generation System
// ============================================================================

vec3 getStarColor(float temp) {
    // Spectral classes: O (blue) to M (red)
    vec3 c;
    if (temp < 0.2) c = vec3(0.5, 0.7, 1.0);      // Blue-ish
    else if (temp < 0.4) c = vec3(0.8, 0.9, 1.0); // White
    else if (temp < 0.6) c = vec3(1.0, 1.0, 0.8); // Yellow
    else if (temp < 0.8) c = vec3(1.0, 0.8, 0.5); // Orange
    else c = vec3(1.0, 0.4, 0.3);                 // Red-ish
    return c;
}

// --- LEGACY SPACE (v1.0) ---
vec3 renderStarLayerLegacy(vec3 dir, float scale, float threshold, float brightness, float parallaxFactor) {
    vec3 sp = (dir + camPos * parallaxFactor * skyParallax) * scale;
    ivec3 ip = ivec3(floor(sp));
    float h = hash3D(ip);
    if (h > threshold) {
        vec3 fp = fract(sp) - 0.5;
        float dist = length(fp);
        float core = smoothstep(0.05, 0.0, dist);
        float glow = smoothstep(0.4, 0.0, dist) * 0.5;
        vec3 starTint = mix(vec3(0.6, 0.8, 1.0), vec3(1.0, 0.9, 0.6), h);
        return starTint * (core + glow) * pow(h, 20.0) * brightness;
    }
    return vec3(0.0);
}

vec3 renderSpaceLegacy(vec3 dir) {
    vec3 p1 = (dir + camPos * 0.02 * skyParallax) * 1.0 * skySpeed;
    p1.z += skyTime * 0.01;
    float n1 = warpedFbm(p1);
    vec3 _nebBase = mix(getSmoothPalette(n1 * 1.2 + paletteOffset), nebulaColor, nebulaTint);
    vec3 nebula = _nebBase * smoothstep(0.2, 0.8, n1) * cloudDensity * 0.4;
    
    vec3 p2 = (dir + camPos * 0.05 * skyParallax) * 2.0 * skySpeed;
    p2.x += skyTime * 0.02;
    float n2 = fbm(p2);
    float dust = smoothstep(0.4, 0.7, n2);
    nebula *= (1.0 - dust * 0.8);
    
    vec3 stars = vec3(0.0);
    stars += renderStarLayerLegacy(dir, 40.0, 0.98, 2.0, 0.01);
    stars += renderStarLayerLegacy(dir, 100.0, 0.95, 0.8, 0.05);
    stars += renderStarLayerLegacy(dir, 300.0, 0.90, 0.3, 0.15) * (1.0 - dust);

    return nebula + stars;
}

// --- CINEMATIC SPACE (v2.0 - Augmented) ---
vec3 renderStarLayerV2(vec3 dir, float scale, float threshold, float brightness, float parallaxFactor) {
    vec3 sp = (dir + camPos * parallaxFactor * skyParallax) * scale;
    ivec3 ip = ivec3(floor(sp));
    float h = hash3D(ip);

    if (h < threshold) return vec3(0.0);

    vec3 offset = vec3(hash1(uint(h*1234.0)), hash1(uint(h*5678.0)), hash1(uint(h*9101.0))) - 0.5;
    vec3 fp = fract(sp) - 0.5 - offset;
    float dist = length(fp);

    // Core and Natural Halo
    float star = 0.015 / (dist + 0.008);
    star = star * smoothstep(0.5, 0.2, dist);

    // Cinematic Anamorphic Flare (screen-space horizontal streak)
    vec3 upRef = abs(dir.y) > 0.99 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 right = normalize(cross(dir, upRef));
    vec3 up = cross(right, dir);
    float screenX = dot(fp, right);
    float screenY = dot(fp, up);
    float flare = max(0.0, 1.0 - abs(screenY) * 60.0) * max(0.0, 1.0 - abs(screenX) * 4.0);
    star = star + flare * pow(h, 20.0) * 2.5;

    // Spectral Twinkle (Color shifts slightly while flickering)
    float t = skyTime * (1.0 + h * 2.0) + h * 10.0;
    float twinkle = sin(t) * 0.5 + 0.5;
    vec3 color = getStarColor(fract(h + sin(t * 0.5) * 0.05));

    return color * star * twinkle * brightness * 0.2;
}

vec3 renderSpaceV2(vec3 dir) {
    vec3 col = vec3(0.0);
    float timeMod = skyTime * 0.05;
    
    // 1. Distant Galactic Clusters (Large scale diffuse blobs)
    vec3 p0 = (dir + camPos * 0.005 * skyParallax) * 0.6;
    float n0 = fbmLow(p0);
    col = col + getSmoothPalette(n0 * 0.5 + paletteOffset) * pow(n0, 3.0) * 0.15;

    // 2. Deep Background Nebula (Turbulent Warped FBM)
    vec3 p1 = (dir + camPos * 0.01 * skyParallax) * 1.2 * skySpeed;
    p1 = p1 + warpedFbm(p1 * 0.5) * 0.25; // Organic distortion
    float n1 = warpedFbm(p1 + vec3(0, 0, timeMod * 0.1));
    vec3 nebulaBase = getSmoothPalette(n1 + paletteOffset) * 0.3 * cloudDensity;
    col = col + nebulaBase * smoothstep(0.1, 0.9, n1);
    
    // 3. High-Detail Filament Layer (Warped Billow + Sharpness)
    vec3 p2 = (dir + camPos * 0.03 * skyParallax) * 2.8 * skySpeed;
    float n2 = abs(warpedFbm(p2 + vec3(timeMod, 0, 0)) * 2.0 - 1.0);
    vec3 filaments = getSmoothPalette(n2 * 0.7 + paletteOffset + 0.4);
    col = col + filaments * pow(1.0 - n2, 6.0) * 1.3 * cloudDensity;
    
    // 4. Dark Dust Clouds (Stronger Occlusion)
    vec3 p3 = (dir + camPos * 0.05 * skyParallax) * 2.2 * skySpeed;
    float dust = smoothstep(0.4, 0.7, fbm(p3 + vec3(0, timeMod * 0.5, 0)));
    col = col * (1.0 - dust * 0.98);
    
    // 5. Stars (Multi-Layered with flares)
    col = col + renderStarLayerV2(dir, 45.0, 0.985, 4.0, 0.01);
    col = col + renderStarLayerV2(dir, 130.0, 0.97, 2.0, 0.04) * (1.0 - dust * 0.6);
    col = col + renderStarLayerV2(dir, 400.0, 0.94, 0.8, 0.1) * (1.0 - dust);

    return col;
}

// Multi-layered Clouds with Spatial Parallax
vec3 renderClouds(vec3 dir) {
    float t = 0.5 * (dir.y + 1.0);
    vec3 sky = mix(vec3(0.1, 0.2, 0.4), vec3(0.4, 0.6, 0.9), t);
    float sun = pow(max(0.0, dot(dir, normalize(lightDir))), 256.0) * 8.0 * lightIntensity;
    
    // Layer 1: Heavy Low Clouds
    vec3 p1 = (dir + camPos * 0.1 * skyParallax) * 3.0 * skySpeed;
    p1.x += skyTime * 0.05;
    float c1 = smoothstep(1.0 - cloudDensity, 1.4 - cloudDensity, fbm(p1));
    
    // Layer 2: Fast High Cirrus
    vec3 p2 = (dir + camPos * 0.03 * skyParallax) * 8.0 * skySpeed;
    p2.z += skyTime * 0.15;
    float c2 = smoothstep(0.6, 1.0, fbm(p2)) * 0.4;
    
    float totalClouds = clamp(c1 + c2, 0.0, 1.0) * max(0.0, dir.y + 0.2);
    sky = mix(sky, vec3(1.0), totalClouds * 0.7);
    
    return sky + sun * lightColor;
}

vec3 renderOcean(vec3 dir) {
    vec3 sky = mix(vec3(0.0, 0.1, 0.3), vec3(0.5, 0.7, 1.0), smoothstep(-0.1, 0.5, dir.y));
    if (dir.y < 0.0) {
        vec3 p = (dir + camPos * 0.1 * skyParallax) * 15.0 / abs(dir.y);
        p.xz += skyTime * 0.5;
        float wave = fbm(p * 0.2) * 0.5 + 0.5;
        sky = mix(vec3(0.0, 0.05, 0.1), vec3(0.0, 0.2, 0.4), wave);
        sky += pow(wave, 16.0) * 0.4;
    }
    return sky + pow(max(0.0, dot(dir, normalize(lightDir))), 128.0) * lightColor * 2.0;
}

vec3 renderStudio(vec3 dir) {
    float g = dot(dir, vec3(0,1,0)) * 0.5 + 0.5;
    return mix(vec3(0.05), vec3(0.2), g) * cloudDensity;
}

// --- ULTRA SPACE (v3.3 - No Clipping & Deep Parallax) ---

vec3 getStarUltra(ivec3 p, vec3 sp, vec3 viewDir, float threshold, float brightness) {
    float h = hash3D(p);
    if (h < threshold) return vec3(0.0);

    // Limited Jitter (0.2 instead of 0.5) ensures the star stays within the 2x2x2 search bounds
    vec3 offset = (vec3(hash1(uint(h*1234.0)), hash1(uint(h*5678.0)), hash1(uint(h*9101.0))) - 0.5) * 0.4;
    vec3 fp = (vec3(p) + 0.5 + offset) - sp;
    float dist = length(fp);

    // Smooth falloff within the 2x2x2 radius (max dist approx 0.8)
    float star = 0.02 / (dist + 0.005);
    star = star * smoothstep(0.7, 0.2, dist);

    float t = skyTime * (1.0 + h * 2.0) + h * 10.0;
    float twinkle = sin(t) * 0.4 + 0.6;

    // Screen-space diffraction spike (cross pattern aligned to screen axes)
    vec3 upRef = abs(viewDir.y) > 0.99 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 right = normalize(cross(viewDir, upRef));
    vec3 up = cross(right, viewDir);
    float sx = dot(fp, right);
    float sy = dot(fp, up);
    float spike = max(0.0, 1.0 - abs(sx * sy) * 5000.0) * smoothstep(0.4, 0.0, dist);
    vec3 color = getStarColor(fract(h + sin(t * 0.4) * 0.1));

    return color * (star + spike * pow(h, 15.0) * 15.0) * twinkle * brightness * 0.2;
}

vec3 renderStarLayerUltra(vec3 dir, float scale, float threshold, float brightness, float parallaxFactor) {
    vec3 sp = (dir + camPos * parallaxFactor * skyParallax) * scale;
    // Centering the grid: sampling -0.5 to +0.5 around sp
    ivec3 b = ivec3(floor(sp - 0.5));

    vec3 c = vec3(0.0);
    c = c + getStarUltra(b + ivec3(0,0,0), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(1,0,0), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(0,1,0), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(1,1,0), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(0,0,1), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(1,0,1), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(0,1,1), sp, dir, threshold, brightness);
    c = c + getStarUltra(b + ivec3(1,1,1), sp, dir, threshold, brightness);
    return c;
}

vec3 renderSpaceUltra(vec3 dir) {
    vec3 col = vec3(0.0);
    float timeMod = skyTime * 0.03;
    vec3 light = normalize(lightDir);

    // 1. Volumetric Gas (5 octaves billow noise)
    vec3 pBase = (dir + camPos * 0.12 * skyParallax) * 1.5 * skySpeed;
    vec3 p = pBase;
    float n = 0.0;
    float amp = 0.5;
    for(int i = 0; i < 5; i++) {
        n = n + amp * abs(noise(p + timeMod * 0.1) * 2.0 - 1.0);
        p = p * 1.85 + vec3(10.7, 12.3, 15.1);
        amp = amp * 0.55;
    }
    
    float gasDensity = pow(max(0.0, 1.0 - n), 3.0);
    vec3 gasColor = getSmoothPalette(n * 0.8 + paletteOffset);
    float rim = pow(max(0.0, dot(dir, light)), 6.0) * 1.5;
    col = col + gasColor * gasDensity * (0.4 + rim) * cloudDensity;

    // 2. Distant Stellar Clusters
    // PARALLAX BOOSTED (0.02 -> 0.05)
    vec3 p0 = (dir + camPos * 0.05 * skyParallax) * 1.8;
    float clusters = pow(fbmLow(p0), 4.0);
    col = col + vec3(0.7, 0.85, 1.0) * clusters * 0.5;

    // 3. Deep Dust Occlusion
    vec3 pDust = pBase * 0.5 + vec3(timeMod * 0.2);
    float dust = smoothstep(0.4, 0.8, fbm(pDust));
    col = col * (1.0 - dust * 0.95);

    // 4. Stars (Heavy layers with MASSIVE Parallax)
    // Factors increased for strong 3D depth feeling
    vec3 s1 = renderStarLayerUltra(dir, 30.0, 0.985, 6.0, 0.08);
    vec3 s2 = renderStarLayerUltra(dir, 80.0, 0.98, 3.5, 0.25) * (1.0 - dust * 0.7);
    vec3 s3 = renderStarLayerUltra(dir, 200.0, 0.96, 2.0, 0.50) * (1.0 - dust);
    vec3 s4 = renderStarLayerUltra(dir, 500.0, 0.93, 1.0, 0.80) * (1.0 - dust);
    
    col = col + s1 + s2 + s3 + s4;

    return col;
}

// ---- Aurora ----
// Curtains of light standing over a round earth, a unit being a hundred kilometres: their foot
// at 1, their top lost near 3. Seen from above a curtain is a winding line; where a ray crosses
// it, it gives what the curtain holds at that height, and the more the longer it runs along it:
// the bright edge of a fold.

// Which side of which curtain a point of the ground plan is on: they stand where it is whole.
float auroraSide(vec2 p, float t) {
    float w = 0.62 * sin(p.x * 0.50 + 0.10 * t) + 0.30 * sin(p.x * 1.25 - 0.16 * t + 1.4 * sin(p.y * 0.40 + 0.05 * t))
            + 0.115 * sin(p.x * 3.3 + 0.42 * t + 1.1 * p.y) + 0.036 * sin(p.x * 8.7 - 0.8 * t + 2.0 * sin(p.x * 1.9));
    return (p.y + w) * 0.42;
}

float auroraWave(float x) { float i = floor(x), f = fract(x); return mix(hash1(uint(int(i) + 4096)), hash1(uint(int(i) + 4097)), f * f * (3.0 - 2.0 * f)); }

vec3 auroraStars(vec3 dir) {
    vec3 col = vec3(0.0);
    for (int layer = 0; layer < 2; layer++) {
        float n = layer == 0 ? 42.0 : 95.0;
        ivec3 c = ivec3(floor(dir * n));
        float h = hash3D(c + ivec3(layer * 101));
        if (h < (layer == 0 ? 0.955 : 0.93)) continue;
        vec3 at = normalize((vec3(c) + 0.25 + 0.5 * vec3(hash3D(c + 7), hash3D(c + 13), hash3D(c + 29))) / n);
        float own = layer == 0 ? 0.00085 : 0.00050, r = max(own, 0.9 * pixelRadius);
        float d = length(dir - at) / r, m = fract(h * 977.0);
        vec3 tint = mix(vec3(0.72, 0.84, 1.0), vec3(1.0, 0.86, 0.68), fract(h * 3571.0));
        col += tint * (0.6 + 7.0 * m * m * m * m) * exp(-d * d * 1.6) * (own * own) / (r * r);
    }
    return col;
}

// The sky at the instant t: a formula may show it at another than the scene's.
vec3 auroraAt(vec3 dir, float t) {
    float y = max(dir.y, 0.0);
    vec3 col = mix(vec3(0.016, 0.046, 0.088), vec3(0.0035, 0.0085, 0.030), sqrt(y)) + auroraStars(dir) * smoothstep(0.0, 0.25, dir.y);
    if (dir.y < 0.0) return col * exp(6.0 * dir.y);

    const float EARTH = 63.7;
    const int STEPS = 60;
    float foot = -EARTH * y + sqrt(EARTH * EARTH * y * y + 2.0 * EARTH + 1.0);
    float top = -EARTH * y + sqrt(EARTH * EARTH * y * y + 6.0 * EARTH + 9.0);
    float ds = (top - foot) / float(STEPS), s = foot;
    vec3 low = mix(vec3(0.10, 1.0, 0.36), nebulaColor / max(max(nebulaColor.x, nebulaColor.y), max(nebulaColor.z, 1e-3)), nebulaTint);
    vec3 high = mix(vec3(0.52, 0.14, 0.95), low.zxy, 0.6 * nebulaTint);
    float g = auroraSide(dir.xz * s * skySpeed, t);
    vec3 light = vec3(0.0);
    for (int i = 0; i < STEPS; i++) {
        float s1 = s + ds, g1 = auroraSide(dir.xz * s1 * skySpeed, t);
        float line = floor(max(g, g1)), u = clamp((line - g) / (abs(g1 - g) > 1e-7 ? g1 - g : 1e-7), 0.0, 1.0);
        bool crossed = floor(g) != floor(g1);
        float at = crossed ? s + ds * u : s + 0.5 * ds;
        float up = (sqrt(EARTH * EARTH + at * at + 2.0 * EARTH * at * y) - EARTH - 1.0) * 0.5;      // 0 at the foot, 1 at the top
        float along = dir.x * at * skySpeed, id = floor(0.5 * (g + g1) + 0.5) * 17.0;
        float strong = smoothstep(0.18, 0.75, auroraWave(along * 0.42 + id + 0.035 * t));
        float rays = auroraWave(along * 11.0 + id + 0.5 * t) * 0.6 + auroraWave(along * 31.0 - id - 0.8 * t) * 0.4;
        float glow = smoothstep(0.0, 0.035, up) * exp(-up * mix(9.0, 2.6, rays)) * strong * (0.35 + 1.1 * rays);
        vec3 hue = mix(low, high, smoothstep(0.10, 0.62, up));
        if (crossed) {
            // how fast the ray leaves the line, taken at the crossing: from the steps' ends it would jump from one step to the next
            float e = 0.25 * ds, slope = abs(auroraSide(dir.xz * (at + e) * skySpeed, t) - auroraSide(dir.xz * (at - e) * skySpeed, t)) / (2.0 * e);
            // where the ray only grazes a fold it crosses twice within a step, or not at all: that light is left out
            light += hue * glow * min(0.176 / max(slope, 1e-4), 2.6) * smoothstep(0.5 * ds, 1.8 * ds, slope);
        }
        float off = abs(fract(0.5 * (g + g1) + 0.5) - 0.5) / 0.42;
        light += hue * smoothstep(0.0, 0.06, up) * exp(-up * 4.0) * strong * exp(-off * off * 14.0) * min(ds, 0.12) * 0.55;
        s = s1; g = g1;
    }
    // what the air near the horizon takes
    return col + light * 2.0 * cloudDensity * smoothstep(0.0, 0.16, y);
}

vec3 renderAurora(vec3 dir) { return auroraAt(dir, skyTime); }

vec3 proceduralSky(vec3 dir) {
    if (skyType == 1) return renderSpaceLegacy(dir);
    if (skyType == 2) return renderOcean(dir);
    if (skyType == 3) return renderStudio(dir);
    if (skyType == 4) return renderSpaceV2(dir);
    if (skyType == 5) return renderSpaceUltra(dir);
    if (skyType == 6) return renderAurora(dir);
    return renderClouds(dir);
}

// ============================================================================
// Sampling & Lighting
// ============================================================================

struct Ray { vec3 origin; vec3 direction; };

vec2 dirToEquirectangular(vec3 dir) {
    float u = fract(atan(dir.z, dir.x) / TAU + 0.5 - envRotation / TAU);
    float v = asin(clamp(dir.y, -1.0, 1.0)) / PI + 0.5;
    return vec2(u, v);
}

// The map is read at its full size, never by texture(): the mip level it derives from the neighbouring
// pixels means nothing for a bounced ray, a random direction, the map's seam or a silhouette, where it
// falls on the map's average colour.
vec3 sampleEnvironment(vec3 dir) {
    if (useEnvMap != 0) return textureLod(envMap, dirToEquirectangular(dir), 0.0).rgb * skyIntensity;
    // Rotate direction for procedural sky to match env rotation convention
    float cosR = cos(envRotation);
    float sinR = sin(envRotation);
    vec3 rotDir = vec3(cosR * dir.x + sinR * dir.z, dir.y, -sinR * dir.x + cosR * dir.z);
    return proceduralSky(rotDir) * skyIntensity;
}

vec3 sampleEnvironmentWithGlow(vec3 dir, float minDist) {
    vec3 bg = sampleEnvironment(dir);
    float glow = exp(-minDist * 10.0) * glowIntensity;
    bg += getSmoothPalette(minDist * 2.0) * glow;
    return bg;
}

vec3 sampleEnvironmentDiffuse(vec3 normal) {
    vec3 up = abs(normal.y) < 0.99 ? vec3(0, 1, 0) : vec3(1, 0, 0);
    vec3 right = normalize(cross(up, normal));
    up = cross(normal, right);
    vec3 irradiance = sampleEnvironment(normal);
    irradiance += sampleEnvironment(normalize(normal + right * 0.7));
    irradiance += sampleEnvironment(normalize(normal - right * 0.7));
    irradiance += sampleEnvironment(normalize(normal + up * 0.7));
    irradiance += sampleEnvironment(normalize(normal - up * 0.7));
    return irradiance * 0.2;
}

vec3 getAmbientLighting(vec3 normal) {
    return mix(ambientColor * ambientIntensity, sampleEnvironmentDiffuse(normal), envLightingMix);
}

// ============================================================================
// Optics & Physics
// ============================================================================

vec3 dofColorWeight = vec3(1.0);
// The primary ray's origin, and its offset from the camera (the lens sample of the DoF). Kept
// apart on purpose: a march in double or renormalised coordinates must never form the lens
// position as an absolute float (camPos + 1e-8 rounds back to camPos); it takes the small
// offset as part of its delta. gPrimaryOrigin is what a camera ray's origin is compared to.
vec3 gLensOffset = vec3(0.0);
vec3 gPrimaryOrigin = vec3(0.0);

vec2 randomDisk(inout uint seed) {
    float r = sqrt(random(seed));
    float theta = random(seed) * TAU;
    return r * vec2(cos(theta), sin(theta));
}

vec2 sampleAperture(inout uint seed) {
    vec2 disk = randomDisk(seed);
    if (bokehBlades < 3) return disk;

    float r = length(disk);
    if (r < 0.0001) return disk;
    float theta = atan(disk.y, disk.x) + bokehRotation;

    float n = float(bokehBlades);
    float halfSector = PI / n;
    float sectorTheta = mod(theta + halfSector, TAU / n) - halfSector;
    float polyRadius = cos(PI / n) / cos(sectorTheta);
    r *= polyRadius;

    return r * vec2(cos(theta), sin(theta));
}

vec3 randomCosineHemisphere(inout uint seed, vec3 normal) {
    float r1 = random(seed); float r2 = random(seed);
    float phi = TAU * r1; float sinTheta = sqrt(r2); float cosTheta = sqrt(1.0 - r2);
    vec3 w = normal;
    vec3 u = normalize(cross(abs(w.x) > 0.1 ? vec3(0, 1, 0) : vec3(1, 0, 0), w));
    vec3 v = cross(w, u);
    return normalize(u * cos(phi) * sinTheta + v * sin(phi) * sinTheta + w * cosTheta);
}

vec3 randomGGX(inout uint seed, vec3 normal, float roughness) {
    float r1 = random(seed); float r2 = random(seed);
    float a = roughness * roughness; float a2 = a * a;
    float phi = TAU * r1;
    float cosTheta = sqrt((1.0 - r2) / (1.0 + (a2 - 1.0) * r2));
    float sinTheta = sqrt(1.0 - cosTheta * cosTheta);
    vec3 H = vec3(sinTheta * cos(phi), sinTheta * sin(phi), cosTheta);
    vec3 w = normal;
    vec3 u = normalize(cross(abs(w.x) > 0.1 ? vec3(0, 1, 0) : vec3(1, 0, 0), w));
    vec3 v = cross(w, u);
    return normalize(u * H.x + v * H.y + w * H.z);
}

float fresnelSchlick(float cosTheta, float F0) { return F0 + (1.0 - F0) * pow(1.0 - cosTheta, 5.0); }
vec3 fresnelSchlickVec(float cosTheta, vec3 F0) { return F0 + (1.0 - F0) * pow(1.0 - cosTheta, 5.0); }

bool refractRay(vec3 incident, vec3 normal, float eta, out vec3 refracted) {
    float cosI = -dot(incident, normal);
    float sin2T = eta * eta * (1.0 - cosI * cosI);
    if (sin2T > 1.0) return false;
    float cosT = sqrt(1.0 - sin2T);
    refracted = eta * incident + (eta * cosI - cosT) * normal;
    return true;
}

float fresnelDielectric(float cosTheta, float ior) {
    float r0 = (1.0 - ior) / (1.0 + ior);
    float F0 = r0 * r0;
    return fresnelSchlick(cosTheta, F0);
}

// ============================================================================
// GGX Geometry Term (Smith)
// ============================================================================

float smithG1GGX(float NdotX, float a2) {
    return 2.0 * NdotX / (NdotX + sqrt(a2 + (1.0 - a2) * NdotX * NdotX));
}

float smithG2GGX(float NdotL, float NdotV, float a2) {
    return smithG1GGX(NdotL, a2) * smithG1GGX(NdotV, a2);
}

float powerHeuristic(float pdf_a, float pdf_b) {
    float a2 = pdf_a * pdf_a;
    float b2 = pdf_b * pdf_b;
    return a2 / max(a2 + b2, 1e-8);
}

// ============================================================================
// Environment Importance Sampling (NEE + MIS)
// ============================================================================

uniform sampler2D envMarginalCDF;   // 1 x height, R32F
uniform sampler2D envConditionalCDF; // width x height, R32F
uniform float envTotalLuminance;
uniform int envMapWidth;
uniform int envMapHeight;
uniform int neeEnabled;

// Binary search a 1D CDF stored in a texture row
int binarySearchCDF(sampler2D cdfTex, float xi, int row, int width, bool isMarginal) {
    int lo = 0, hi = width - 1;
    while (lo < hi) {
        int mid = (lo + hi) / 2;
        float cdfVal;
        if (isMarginal) {
            cdfVal = texelFetch(cdfTex, ivec2(0, mid), 0).r;
        } else {
            cdfVal = texelFetch(cdfTex, ivec2(mid, row), 0).r;
        }
        if (cdfVal < xi) {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    return lo;
}

// Convert equirectangular UV to world direction (exact inverse of dirToEquirectangular)
// dirToEquirectangular: u = atan(z,x)/TAU + 0.5, v = asin(y)/PI + 0.5
// Inverse: phi = (u-0.5)*TAU, lat = (v-0.5)*PI
//   dir = (cos(phi)*cos(lat), sin(lat), sin(phi)*cos(lat))
vec3 equirectangularToDir(vec2 uv) {
    float phi = (uv.x - 0.5) * TAU;
    float lat = (uv.y - 0.5) * PI;
    float cosLat = cos(lat);
    return vec3(cos(phi) * cosLat, sin(lat), sin(phi) * cosLat);
}

// Sample a direction from the HDRI luminance CDF
// Returns: sampled color, direction, pdf in solid angle measure
void sampleEnvironmentImportance(inout uint seed, out vec3 envColor, out vec3 envDir, out float envPdf) {
    float xi1 = random(seed);
    float xi2 = random(seed);

    // 1) Pick row from marginal CDF
    int row = binarySearchCDF(envMarginalCDF, xi1, 0, envMapHeight, true);

    // 2) Pick column from conditional CDF for that row
    int col = binarySearchCDF(envConditionalCDF, xi2, row, envMapWidth, false);

    // 3) Convert pixel to UV (in texture space, unrotated)
    float u = (float(col) + 0.5) / float(envMapWidth);
    float v = (float(row) + 0.5) / float(envMapHeight);

    // 4) Sample environment color directly from texture
    envColor = textureLod(envMap, vec2(u, v), 0.0).rgb * skyIntensity;

    // 5) Convert UV to texture-space direction, then rotate to world space
    envDir = equirectangularToDir(vec2(u, v));
    float cosR = cos(envRotation);
    float sinR = sin(envRotation);
    envDir = vec3(cosR * envDir.x - sinR * envDir.z, envDir.y, sinR * envDir.x + cosR * envDir.z);

    // 6) Compute PDF in solid angle
    float theta = acos(clamp(envDir.y, -1.0, 1.0));
    float sinTheta = max(sin(theta), 1e-8);
    float luminance = dot(envColor / skyIntensity, vec3(0.2126, 0.7152, 0.0722));
    envPdf = (luminance * float(envMapWidth) * float(envMapHeight)) / (envTotalLuminance * 2.0 * PI * PI * sinTheta);
    envPdf = max(envPdf, 1e-8);
}

// Compute PDF for a given direction under the environment importance distribution
float environmentPDF(vec3 dir) {
    vec2 uv = dirToEquirectangular(dir);
    vec3 color = textureLod(envMap, uv, 0.0).rgb;
    float luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));

    float theta = acos(clamp(dir.y, -1.0, 1.0));
    float sinTheta = max(sin(theta), 1e-8);
    return (luminance * float(envMapWidth) * float(envMapHeight)) / (envTotalLuminance * 2.0 * PI * PI * sinTheta);
}

vec3 rotateByQuaternion(vec3 v, vec4 q) {
    vec3 qv = q.xyz; float qw = q.w;
    return v + 2.0 * cross(qv, cross(qv, v) + qw * v);
}

vec4 quaternionMultiply(vec4 a, vec4 b) {
    return vec4(a.w * b.xyz + b.w * a.xyz + cross(a.xyz, b.xyz), a.w * b.w - dot(a.xyz, b.xyz));
}

vec4 quaternionFromAxisAngle(vec3 axis, float angle) {
    float halfAngle = angle * 0.5;
    return vec4(axis * sin(halfAngle), cos(halfAngle));
}

Ray getCameraRay(vec2 screenUV) {
    Ray ray;
    ray.origin = camPos;
    gLensOffset = vec3(0.0);
    gPrimaryOrigin = camPos;

    if (projectionMode == 1) { // 360 EQUIRECTANGULAR
        // screenUV is in range [-1, 1]
        // Longitude: -PI to PI
        float lon = screenUV.x * PI;
        // Latitude: -PI/2 to PI/2
        float lat = screenUV.y * PI * 0.5;
        
        // Spherical to Cartesian (Right-handed, Z is forward)
        // We use Z as the primary axis to align with the camera rotation logic
        float x = sin(lon) * cos(lat);
        float y = sin(lat);
        float z = cos(lon) * cos(lat);
        
        ray.direction = rotateByQuaternion(vec3(x, y, z), camQuat);
    } else { // PERSPECTIVE (Standard)
        float effectiveFov = fov;
        // Audio-reactive FOV pulse on beats
        if (audioEnabled != 0) {
            effectiveFov += audioBeat * audioReactFOV * 8.0;
        }

        // Audio-reactive camera shake
        if (audioEnabled != 0 && audioReactShake > 0.0) {
            float shakeAmount = audioBeat * audioReactShake * 0.02;
            float shakeTime = float(audioFrameIndex) * 1.7;
            float sx = noise(vec3(shakeTime, 0.0, 0.0)) * 2.0 - 1.0;
            float sy = noise(vec3(0.0, shakeTime, 0.0)) * 2.0 - 1.0;
            screenUV += vec2(sx, sy) * shakeAmount;
        }

        // Audio-reactive space warp (bass-driven ray distortion)
        if (audioEnabled != 0 && audioReactWarp > 0.0) {
            float bassEnergy = (audioBands[0] + audioBands[1]) * 0.5;
            float warpAmount = bassEnergy * audioReactWarp * 0.03;
            float warpTime = float(audioFrameIndex) * 0.3;
            float nx = noise(vec3(screenUV * 3.0, warpTime)) * 2.0 - 1.0;
            float ny = noise(vec3(screenUV * 3.0 + vec2(17.0, 31.0), warpTime)) * 2.0 - 1.0;
            screenUV += vec2(nx, ny) * warpAmount;
        }

        float aspect = fullResolution.x / fullResolution.y;
        float halfHeight = tan(radians(effectiveFov) * 0.5);
        float halfWidth = halfHeight * aspect;
        vec3 localDir = normalize(vec3(screenUV.x * halfWidth, screenUV.y * halfHeight, 1.0));
        ray.direction = rotateByQuaternion(localDir, camQuat);
    }
    return ray;
}

Ray getCameraRayDOF(vec2 screenUV, inout uint seed, vec2 bnDof) {
    dofColorWeight = vec3(1.0);
    // No absolute threshold here: at a deep zoom a useful aperture is 1e-8 and the old
    // `aperture < 0.0001` silently switched the depth of field off.
    if (dofEnabled == 0 || aperture <= 0.0 || probeMode != 0) return getCameraRay(screenUV);

    Ray centerRay = getCameraRay(screenUV);
    vec3 forward = rotateByQuaternion(vec3(0,0,1), camQuat);
    vec3 right   = rotateByQuaternion(vec3(1,0,0), camQuat);
    vec3 up      = rotateByQuaternion(vec3(0,1,0), camQuat);

    // --- Longitudinal CA ---
    float effectiveFocalDist = focalDistance;
    if (dofChromaticStrength > 0.0001) {
        float ch = random(seed);
        if (ch < 0.333)      { effectiveFocalDist *= (1.0 - dofChromaticStrength); dofColorWeight = vec3(3,0,0); }
        else if (ch < 0.666) { dofColorWeight = vec3(0,3,0); }
        else                 { effectiveFocalDist *= (1.0 + dofChromaticStrength); dofColorWeight = vec3(0,0,3); }
    }

    // --- Focal point (with optional tilt-shift), as a vector from the camera ---
    // Relative on purpose: at a deep zoom the focal distance is ~1e-6 and an absolute
    // focal point would round back onto the camera.
    vec3 focalVec;
    if (tiltShiftEnabled != 0 && (abs(tiltAngleX) > 0.001 || abs(tiltAngleY) > 0.001)) {
        vec3 planeCenterVec = forward * effectiveFocalDist;
        vec3 pn = forward;
        float cx = cos(tiltAngleX), sx = sin(tiltAngleX);
        pn = pn * cx + cross(right, pn) * sx + right * dot(right, pn) * (1.0 - cx);
        float cy = cos(tiltAngleY), sy = sin(tiltAngleY);
        pn = pn * cy + cross(up, pn) * sy + up * dot(up, pn) * (1.0 - cy);
        pn = normalize(pn);
        float denom = dot(centerRay.direction, pn);
        if (abs(denom) > 0.0001) {
            float t = dot(planeCenterVec, pn) / denom;
            focalVec = centerRay.direction * max(t, effectiveFocalDist * 0.01);
        } else {
            focalVec = centerRay.direction * effectiveFocalDist;
        }
    } else {
        focalVec = centerRay.direction * effectiveFocalDist;
    }

    // --- Aperture sampling: blue noise disk (polygon or circle) ---
    float bnR = sqrt(bnDof.x);
    float bnTheta = bnDof.y * TAU;
    vec2 diskSample = bnR * vec2(cos(bnTheta), sin(bnTheta));
    // Apply polygon bokeh shaping if blades >= 3
    if (bokehBlades >= 3) {
        float r = length(diskSample);
        if (r > 0.0001) {
            float theta = atan(diskSample.y, diskSample.x) + bokehRotation;
            float n = float(bokehBlades);
            float halfSector = PI / n;
            float sectorTheta = mod(theta + halfSector, TAU / n) - halfSector;
            float polyRadius = cos(PI / n) / cos(sectorTheta);
            r = r * polyRadius;
            diskSample = r * vec2(cos(theta), sin(theta));
        }
    }
    diskSample = diskSample * aperture;
    // Advance PCG by 2 to keep downstream chain consistent (replaces randomDisk's 2 calls)
    random(seed); random(seed);

    // --- Anamorphic stretch ---
    diskSample.y *= anamorphicRatio;

    // --- Optical vignetting (cat's eye) ---
    if (opticalVignettingStrength > 0.001) {
        float screenDist = length(screenUV);
        float vScale = max(1.0 - opticalVignettingStrength * screenDist * screenDist, 0.1);
        vec2 radDir = screenDist > 0.001 ? normalize(screenUV) : vec2(1,0);
        vec2 tanDir = vec2(-radDir.y, radDir.x);
        diskSample = radDir * dot(diskSample, radDir) * vScale + tanDir * dot(diskSample, tanDir);
    }

    // --- Construct ray ---
    // The lens offset is carried separately (gLensOffset); the float origin below is what
    // the ordinary march uses, a march in double rebuilds it exactly from camPosD + gLensOffset.
    vec3 lens = right * diskSample.x + up * diskSample.y;
    Ray ray;
    ray.origin = camPos + lens;
    gLensOffset = lens;
    gPrimaryOrigin = ray.origin;
    ray.direction = normalize(focalVec - lens);
    return ray;
}

float fresnel(vec3 viewDir, vec3 normal, float power) { return pow(1.0 - max(dot(viewDir, normal), 0.0), power); }

float computeAdaptiveEpsilon(float totalDist, float baseEps, float quality) {
    float scaled = baseEps / max(quality, 0.5);
    // Gentle log growth: epsilon stays tight at distance (log(1+30)~3.4 vs linear 30*0.1=3.0)
    // but grows much slower at large distances (log(1+100)~4.6 vs linear 100*0.1=10.0)
    return max(MIN_EPSILON, scaled * (1.0 + log(1.0 + totalDist) * 0.02));
}

float computeStep(float dist, float quality, float stepFactor) {
    float factor = stepFactor / max(1.0, quality * 0.5);
    return dist * factor;
}

// ============================================================================
// View-relative scales
// ============================================================================
// Diving into a fractal shrinks the world-space size of what the frame shows,
// but fixed world-space radii (AO probe distances, secondary-ray bias) do not
// shrink with it. Past a certain zoom they span the whole visible area: the
// occlusion term saturates to flat grey and shadow rays start beyond every
// nearby fold, so fine structure loses its shading and the image both flattens
// and darkens. These helpers express such radii relative to the view instead.

/** World-space half-height of the view frustum at distance d from the camera. */
float viewScaleAt(float d) {
    return d * tanHalfFov;
}

/** World-space size of one pixel at distance d from the camera. */
float pixelScaleAt(float d) {
    if (pixelRadius > 0.0) return pixelRadius * d;
    return 2.0 * viewScaleAt(d) / max(resolution.y, 1.0);
}

/** Offset for secondary rays leaving a surface.
 *
 *  The legacy `0.005 + 0.01 * d` was well calibrated for ordinary framings but its
 *  constant term does not shrink, so during a dive it dwarfs everything on screen and
 *  contact shadows disappear. `0.0125 * d` reproduces it at the usual hit distances
 *  while scaling all the way down.
 *
 *  Sizing this purely from the pixel footprint (the hit-point accuracy) is tempting
 *  but wrong: that term keeps shrinking as resolution rises, and at 720p the rays
 *  then start so close to the surface that they burn extra march steps escaping the
 *  near field and catch far more self-shadowing — measured +38% path-tracer time and
 *  -15% luminance. It is kept only as a `max` guard, so low resolutions (where a hit
 *  really is imprecise) cannot fall below their own footprint and pick up acne. */
float surfaceBias(float d) {
    // The old 1e-5 floor is a float concern (positions near |pos| ~ 1 cannot be offset by
    // less): at a deep zoom it is larger than the whole view and kills every contact shadow.
    // It scales with the view below d = 0.01 instead; above, it is what it always was.
    return max(max(3.0 * pixelScaleAt(d), 0.0125 * d), 1e-5 * min(1.0, d * 100.0));
}

// ============================================================================
// Deep-zoom iteration LOD
// ============================================================================
// A distance estimator run with a fixed iteration budget stops resolving
// structure below a scale set by that budget. The escape-time boundary it does
// resolve is a smooth manifold, so a deep dive eventually lands on featureless
// drapes: the detail is missing from the geometry, not from the lighting. Every
// extra iteration roughly halves the scale at which structure survives, so the
// budget is raised by a fixed number of iterations per octave of zoom.
//
// Set once per pixel before marching; fractal DEs add it to their own
// maxIterations.
//
// Gated by DETAIL_LOD, injected before this file when the feature is enabled. A
// *mutable* global read inside the DE loop stops the compiler folding the loop
// bound, which costs ~30% on the path tracer even while the value is zero; as a
// constant it folds away and the DEs compile exactly as they did before.
#ifdef DETAIL_LOD
int gExtraIterations = 0;
#else
const int gExtraIterations = 0;
#endif

/** Extra iterations to spend given the camera's clearance to the nearest surface.
 *  Clearance below one world unit is the zoomed-in regime; each halving of it is
 *  one octave. */
int zoomDetailIterations(float clearance) {
    if (detailLOD <= 0.0) return 0;
    float octaves = max(0.0, -log2(max(clearance, 1e-7)));
    return int(min(detailLOD * octaves, float(detailLODMax)));
}
