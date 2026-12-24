#version 430 core

/**
 * Post-processing shader for Fractaliz3r
 *
 * Effects:
 * - Tone mapping (ACES/Reinhard/Filmic)
 * - Color Grading (Procedural LUTs: Cinema, Vintage, Matrix, Neon, B&W)
 * - Bloom (bright areas glow)
 * - Chromatic aberration (color fringing)
 * - Vignette (darkened edges)
 * - Film grain
 * - Sharpening
 */

in vec2 uv;
out vec4 FragColor;

// Input textures
uniform sampler2D accumTexture;    // Main render (accumulated)
uniform sampler2D bloomTexture;    // Blurred bright areas
uniform int sampleCount;
uniform int renderMode;

// Resolution for effects
uniform vec2 resolution;

// Post-processing parameters
uniform int toneMapMode;           // 0=ACES, 1=Reinhard, 2=Filmic, 3=None
uniform float exposure;            // Exposure adjustment (default 1.0)

// Color Grading
uniform int colorGradingMode;      // 0=None, 1=Cinema, 2=Vintage, 3=Matrix, 4=Neon, 5=B&W
uniform float colorGradingIntensity;

uniform int bloomEnabled;          // 0=off, 1=on
uniform float bloomIntensity;      // Bloom strength (default 0.5)
uniform float bloomThreshold;      // Brightness threshold (default 1.0)

uniform int chromaticAberrationEnabled;
uniform float chromaticAberrationIntensity; // 0.0 - 0.02 typical

uniform int vignetteEnabled;
uniform float vignetteIntensity;   // 0.0 - 1.0
uniform float vignetteSoftness;    // 0.0 - 1.0

uniform int filmGrainEnabled;
uniform float filmGrainIntensity;  // 0.0 - 0.1 typical
uniform float filmGrainTime;       // For animation

uniform int sharpenEnabled;
uniform float sharpenIntensity;    // 0.0 - 1.0

// Engraving: the finished picture drawn as ink on paper
uniform int engraveEnabled;
uniform float engraveSpacing;      // between two lines, in pixels of an image 1080 high
uniform float engraveInk;          // how dark the picture prints (1 = as it is)
uniform float engraveContrast;     // each tone against that of its surroundings, 0 = the picture's own
uniform float engraveOutline;      // the contour drawn where the depth breaks, 0 - 1
uniform float engraveRelief;       // how far the lines bend with the relief, 0 = straight
uniform float engraveTint;         // 0 = ink and paper alone, 1 = the picture's colours washed under the ink
uniform float engraveSky;          // how much of the background is drawn, 0 = bare paper
uniform vec3 engraveInkColor;      // the ink; lighter than the paper, it draws the lights (chalk on a board)
uniform vec3 engravePaperColor;    // the paper
uniform vec2 imageOrigin;          // where this framebuffer sits in the whole image, pixels (a tile of an export)
uniform float imageHeight;         // the whole image's height, pixels (0 = this framebuffer's)
uniform sampler2D guideDepthTex;   // a denoised image's depth guide: along the view axis, the sky far beyond 100
uniform int guidedDepth;           // 1 = the accumulation holds a denoised image, its depth is in the guide
uniform float guideTanHalfFov;     // to turn the guide's depth along the axis into a distance

uniform float saturation;          // 0.0 - 2.0 (default 1.0)

// Adaptive Sampling
uniform sampler2D varianceTex;     // R=sumLum, G=sumSqLum, B=count
uniform int adaptiveSampling;

// An image file's own needs: no background (the accumulation then holds the samples that met
// the scene, its alpha their number), and 16 bits per channel.
uniform int transparentBackground;
uniform int deepColour;

// Lens Effects
uniform sampler2D lensDirtTexture;
uniform int lensEffectsEnabled;
uniform float lensDirtIntensity;
uniform float starburstIntensity;

// ============================================================================
// Lens Effects (Starburst & Lens Dirt)
// ============================================================================

vec3 applyLensEffects(vec3 color, vec3 bloom, vec2 texCoord) {
    // Masque équilibré : le bloom est prioritaire, mais la couleur brute aide si le bloom est faible
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    vec3 highlightMask = max(bloom, vec3(smoothstep(0.7, 1.0, luma) * 0.3));

    // 1. Lens Dirt
    float dirt = texture(lensDirtTexture, texCoord).r;
    vec3 dirtColor = highlightMask * dirt * lensDirtIntensity;
    
    // 2. JJ Abrams Anamorphic Flare / Starburst
    vec2 flareUV = texCoord;
    flareUV.y = (flareUV.y - 0.5) * 50.0 + 0.5;
    float horizontalFlare = texture(lensDirtTexture, vec2(texCoord.x, 0.5)).r;
    horizontalFlare *= smoothstep(0.1, 0.0, abs(texCoord.y - 0.5));
    
    vec2 p = (texCoord - 0.5) * 2.0;
    float angle = atan(p.y, p.x);
    float dist = length(p);
    float star = sin(angle * 6.0) * 0.5 + 0.5;
    star *= sin(angle * 12.0 + 0.5) * 0.5 + 0.5;
    star *= pow(max(0.0, 1.0 - dist), 6.0);
    
    vec3 flareColor = vec3(0.5, 0.7, 1.0) * starburstIntensity * highlightMask;
    
    return color + dirtColor + (flareColor * (star + horizontalFlare * 2.0));
}

// ============================================================================
// Color Grading Algorithms (Procedural LUTs)
// ============================================================================

vec3 liftGammaGain(vec3 color, vec3 lift, vec3 gamma, vec3 gain) {
    color = color * (1.5 - 0.5 * lift) + 0.5 * lift - 0.5;
    color = clamp(color, 0.0, 1.0);
    color = pow(color, 1.0 / gamma);
    return color * gain;
}

vec3 applyColorGrading(vec3 color) {
    vec3 graded = color;
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));

    if (colorGradingMode == 1) { // Cinema (Teal & Orange)
        // Push shadows to Teal, Highlights to Orange
        vec3 shadows = vec3(0.0, 0.1, 0.15); // Teal
        vec3 midtones = vec3(1.0, 0.9, 0.8); // Warm
        vec3 highlights = vec3(1.2, 1.1, 1.0); // Bright warm
        
        graded = mix(shadows, highlights, luma);
        graded = mix(graded, color, 0.5); // Blend with original
        graded *= vec3(1.0, 0.95, 0.9); // Global warm tint
        graded = pow(graded, vec3(1.1)); // Contrast
    } 
    else if (colorGradingMode == 2) { // Vintage (Sepia/Faded)
        vec3 sepia = vec3(1.2, 1.0, 0.8) * luma;
        graded = mix(color, sepia, 0.6);
        graded = pow(graded, vec3(0.9, 1.0, 1.1)); // Lift blacks (blueish shadows)
    }
    else if (colorGradingMode == 3) { // Matrix (Green Tint)
        vec3 green = vec3(0.5, 1.2, 0.5) * luma;
        graded = mix(color, green, 0.7);
        graded *= vec3(0.8, 1.2, 0.8);
    }
    else if (colorGradingMode == 4) { // Neon (High Contrast, Purple/Blue)
        graded = pow(color, vec3(1.2)); // Increase contrast
        graded *= vec3(1.1, 0.8, 1.2); // Purple tint
    }
    else if (colorGradingMode == 5) { // B&W (Noir)
        graded = vec3(luma);
        graded = (graded - 0.5) * 1.3 + 0.5; // High contrast
    }

    return mix(color, graded, colorGradingIntensity);
}

// ============================================================================
// Color Adjustments
// ============================================================================

vec3 adjustSaturation(vec3 color, float sat) {
    float luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));
    return mix(vec3(luminance), color, sat);
}

// ============================================================================
// Tone Mapping Functions
// ============================================================================

// ACES filmic tone mapping (Academy Color Encoding System)
vec3 toneMapACES(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

// Reinhard tone mapping
vec3 toneMapReinhard(vec3 x) {
    return x / (x + vec3(1.0));
}

// Uncharted 2 filmic tone mapping
vec3 uncharted2Tonemap(vec3 x) {
    const float A = 0.15; // Shoulder Strength
    const float B = 0.50; // Linear Strength
    const float C = 0.10; // Linear Angle
    const float D = 0.20; // Toe Strength
    const float E = 0.02; // Toe Numerator
    const float F = 0.30; // Toe Denominator
    return ((x*(A*x+C*B)+D*E)/(x*(A*x+B)+D*F))-E/F;
}

vec3 toneMapFilmic(vec3 color) {
    const float W = 11.2; // White point
    vec3 curr = uncharted2Tonemap(color * 2.0);
    vec3 whiteScale = 1.0 / uncharted2Tonemap(vec3(W));
    return curr * whiteScale;
}

vec3 applyToneMap(vec3 color, int mode) {
    switch (mode) {
        case 0: return toneMapACES(color);
        case 1: return toneMapReinhard(color);
        case 2: return toneMapFilmic(color);
        default: return clamp(color, 0.0, 1.0);
    }
}

// ============================================================================
// Chromatic Aberration
// ============================================================================

vec3 chromaticAberration(sampler2D tex, vec2 texCoord, float intensity) {
    vec2 center = vec2(0.5);
    vec2 dir = texCoord - center;
    float dist = length(dir);

    // Offset increases with distance from center
    vec2 offset = dir * intensity * dist;

    float r = texture(tex, texCoord + offset).r;
    float g = texture(tex, texCoord).g;
    float b = texture(tex, texCoord - offset).b;

    return vec3(r, g, b);
}

// ============================================================================
// Vignette
// ============================================================================

float vignette(vec2 texCoord, float intensity, float softness) {
    vec2 center = vec2(0.5);
    float dist = distance(texCoord, center) * 1.414; // Normalize to corner

    // Smooth falloff
    float vign = 1.0 - smoothstep(1.0 - softness - intensity, 1.0 - softness, dist);
    return mix(1.0, vign, intensity);
}

// ============================================================================
// Film Grain
// ============================================================================

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

vec3 filmGrain(vec3 color, vec2 texCoord, float intensity, float time) {
    float noise = hash(texCoord * resolution + vec2(time * 1000.0));
    noise = (noise - 0.5) * intensity;
    return color + vec3(noise);
}

// ============================================================================
// Sharpening (Unsharp Mask) — evaluated in display-referred space (post tone map)
// ============================================================================

// Map an accumulated HDR sample to display-referred space (exposure + tone map
// + gamma) so the unsharp mask operates on perceptual values. Sharpening raw
// linear HDR over-shoots highlights and crushes shadow detail.
// The scene's own colour under a pixel, whatever part of the pixel it covers: the mean of the
// samples that met it. Where none did, that of the pixel being drawn, so that an effect which
// reads its neighbours does not pull the edge toward black.
vec3 sceneColour(vec2 at) {
    vec4 s = texture(accumTexture, at);
    if (s.a <= 0.0) s = texture(accumTexture, uv);
    return s.a > 0.0 ? s.rgb / s.a : vec3(0.0);
}

vec3 toDisplayReferred(vec2 texCoord, float divisor) {
    vec3 c = transparentBackground != 0 ? sceneColour(texCoord) * exposure
                                        : texture(accumTexture, texCoord).rgb / divisor * exposure;
    c = applyToneMap(c, toneMapMode);
    return pow(c, vec3(1.0 / 2.2));
}

// ============================================================================
// Ordered Dithering (4x4 Bayer)
// ============================================================================

// Returns an ordered threshold in (0,1). The final 8-bit quantization happens on
// the CPU via floor(c*255); adding bayer/255 turns that truncation into spatially
// stable stochastic rounding, replacing gradient banding with an imperceptible
// dot pattern.
float bayerDither(vec2 fragCoord) {
    const float pattern[16] = float[16](
         0.0,  8.0,  2.0, 10.0,
        12.0,  4.0, 14.0,  6.0,
         3.0, 11.0,  1.0,  9.0,
        15.0,  7.0, 13.0,  5.0
    );
    ivec2 p = ivec2(fragCoord) & ivec2(3);
    return (pattern[p.y * 4 + p.x] + 0.5) / 16.0;
}

// ============================================================================
// Engraving
// ============================================================================

// How many samples a pixel of the accumulation holds.
float samplesAt(vec2 at) {
    return adaptiveSampling != 0 ? max(texture(varianceTex, at).b, 1.0) : float(max(sampleCount, 1));
}

// How far the scene is under a pixel: the accumulation's alpha sums the depth of its samples,
// 100 for one that met nothing. An image without background counts there the samples that met
// the scene instead; the relief is then unknown, covered or not is all that is left.
float engraveDepth(vec2 at) {
    if (guidedDepth != 0) {
        vec2 side = (at * 2.0 - 1.0) * vec2(resolution.x / resolution.y, 1.0) * guideTanHalfFov;
        return clamp(texture(guideDepthTex, at).r * sqrt(1.0 + dot(side, side)), 1e-30, 100.0);
    }
    float a = texture(accumTexture, at).a / samplesAt(at);
    return transparentBackground != 0 ? mix(100.0, 1.0, clamp(a, 0.0, 1.0)) : clamp(a, 1e-30, 100.0);
}

// Whether a point is on the image (the framebuffer: a tile, for a large export).
bool engraveInside(vec2 p) { return all(greaterThanEqual(p, vec2(0.0))) && all(lessThanEqual(p, vec2(1.0))); }

// The picture as an engraving. Three families of parallel lines, each wider as the picture gets
// darker and the second and third starting only in the shadows; the lines shift with the
// logarithm of the depth, so they turn around the relief and break where one surface passes in
// front of another, at any scale of scene; a contour where the depth has a crease. Lengths are in
// pixels of an image 1080 high: the drawing keeps its proportions whatever the size, and its
// place in the whole image when it is drawn tile by tile.
vec3 engrave(vec3 color, vec2 at) {
    float unit = (imageHeight > 0.0 ? imageHeight : resolution.y) / 1080.0;
    vec2 px = gl_FragCoord.xy + imageOrigin;
    float pitch = max(engraveSpacing, 2.0) * unit;
    vec2 step1 = max(unit, 1.0) / resolution;

    // Everything read around the pixel is read as two opposite points. Where one falls off the
    // image, which is also the edge of a tile in a large export, it is taken as the other's
    // reflection through the pixel: a slope then stays a slope, and neither the frame nor a tile
    // gets a line or a band of its own.
    float depth = engraveDepth(at), nearest = depth;
    // A crease: where the depth breaks. Along a flat surface and across an edge the lens has blurred
    // it is a slope, which the difference of the two slopes around the pixel does not see.
    float crease = 0.0;
    for (int axis = 0; axis < 2; axis++) {
        vec2 way = axis == 0 ? vec2(step1.x, 0.0) : vec2(0.0, step1.y);
        if (!engraveInside(at - way) || !engraveInside(at + way)) continue;
        float a = engraveDepth(at - way), b = engraveDepth(at + way);
        crease = max(crease, abs(a + b - 2.0 * depth) / min(depth, min(a, b)));
        nearest = min(nearest, min(a, b));
    }
    float outline = smoothstep(0.02, 0.07, crease) * engraveOutline;

    // The depth the lines follow: that of the pixel's own surface, evened over its neighbours. And the
    // nearest depth around: a pixel at an edge holds the mean of the scene's depth and the sky's, so
    // that depth says what part of the pixel is the scene. Only that part is drawn.
    float d0 = log(depth), sum = d0, weight = 1.0;
    for (int i = 0; i < 4; i++) {
        float angle = 0.7853982 * float(i);
        vec2 way = vec2(cos(angle), sin(angle)) * step1;
        bool inA = engraveInside(at + way * 3.0), inB = engraveInside(at - way * 3.0);
        float a = inA ? engraveDepth(at + way * 3.0) : depth, b = inB ? engraveDepth(at - way * 3.0) : depth;
        nearest = min(nearest, min(a, b));
        if ((i & 1) == 0) nearest = min(nearest, min(engraveDepth(at + way * 12.0), engraveDepth(at - way * 12.0)));
        float la = log(a), lb = log(b);
        if (!inA) la = 2.0 * d0 - lb;
        if (!inB) lb = 2.0 * d0 - la;
        float sameA = step(abs(la - d0), 0.2), sameB = step(abs(lb - d0), 0.2);
        sum += la * sameA + lb * sameB; weight += sameA + sameB;
    }
    float bend = engraveRelief * pitch * 6.0 * (sum / weight);
    float cover = clamp((100.0 - depth) / (100.0 - min(nearest, 99.0)), 0.0, 1.0);
    float drawn = mix(engraveSky, 1.0, cover);
    float lum = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
    if (engraveContrast > 0.0) {
        // What makes a relief read once the colour is gone: each tone against that around it.
        const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
        float here = dot(toDisplayReferred(at, samplesAt(at)), LUMA), around = 0.0;
        for (int i = 0; i < 4; i++) {
            float angle = 0.7853982 * float(i) + 0.39;
            vec2 way = vec2(cos(angle), sin(angle)) * step1 * ((i & 1) == 0 ? 20.0 : 10.0);
            bool inA = engraveInside(at + way), inB = engraveInside(at - way);
            float a = inA ? dot(toDisplayReferred(at + way, samplesAt(at + way)), LUMA) : here;
            float b = inB ? dot(toDisplayReferred(at - way, samplesAt(at - way)), LUMA) : here;
            if (!inA) a = 2.0 * here - b;
            if (!inB) b = 2.0 * here - a;
            around += a + b;
        }
        lum = clamp(lum + engraveContrast * (here - around / 8.0), 0.0, 1.0);
    }
    // An ink lighter than its paper (chalk on a board, a blueprint) draws the lights: its lines widen
    // as the picture gets brighter, and the shadows are left to the paper.
    bool chalk = dot(engraveInkColor - engravePaperColor, vec3(0.2126, 0.7152, 0.0722)) > 0.0;
    float inked = clamp((chalk ? pow(lum, 0.8) : 1.0 - pow(lum, 0.6)) * engraveInk, 0.0, 1.0) * drawn;

    const vec3 ANGLE = vec3(0.489, 2.059, 1.274);
    const vec3 START = vec3(0.06, 0.55, 0.82);
    const vec3 GAIN  = vec3(0.80, 0.70, 0.70);
    float ink = 0.0;
    for (int i = 0; i < 3; i++) {
        vec2 dir = vec2(cos(ANGLE[i]), sin(ANGLE[i]));
        float sway = sin(dot(px, vec2(-dir.y, dir.x)) / (pitch * 9.0) + float(i) * 2.1) * pitch * 0.18;
        float across = abs(fract((dot(px, dir) + bend + sway) / pitch) - 0.5) * pitch;
        float width = clamp((inked - START[i]) / (1.0 - START[i]), 0.0, 1.0) * GAIN[i] * pitch * 0.5;
        ink = max(ink, clamp(width - across + 0.6 * unit, 0.0, 1.0) * smoothstep(0.0, 0.5 * unit, width));
    }
    ink = max(ink, outline * mix(max(engraveSky, 0.35), 1.0, cover));

    vec3 paper = engravePaperColor * (1.0 + (hash(floor(px / max(unit, 1.0))) - 0.5) * 0.035);
    vec3 inkColor = engraveInkColor;
    if (engraveTint > 0.0) {
        // The picture's colours: washed over the paper under a dark ink, taken by the ink itself
        // when it is the light one.
        vec3 hue = color / (max(max(color.r, color.g), color.b) + 1e-4);
        if (chalk) inkColor *= 1.0 - engraveTint * (1.0 - hue);
        else paper *= 1.0 - engraveTint * (1.0 - hue) * clamp(inked * 1.4, 0.15, 1.0) * drawn;
    }
    return mix(paper, inkColor, ink * 0.93);
}

// ============================================================================
// Main
// ============================================================================

void main() {
    vec2 texelSize = 1.0 / resolution;

    // AOV modes: pass through raw data without post-processing
    if (renderMode != 0) {
        vec3 color = texture(accumTexture, uv).rgb;
        color /= float(max(sampleCount, 1));
        FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
        return;
    }

    // Read accumulated color
    vec3 color;

    if (chromaticAberrationEnabled != 0 && chromaticAberrationIntensity > 0.0001) {
        color = chromaticAberration(accumTexture, uv, chromaticAberrationIntensity);
    } else {
        color = texture(accumTexture, uv).rgb;
    }

    // Normalize by sample count (per-pixel when adaptive sampling is on)
    float sampleDivisor = (adaptiveSampling != 0)
        ? max(texture(varianceTex, uv).b, 1.0)
        : float(max(sampleCount, 1));
    color /= sampleDivisor;

    if (transparentBackground != 0) {
        color = sceneColour(uv);
        if (chromaticAberrationEnabled != 0 && chromaticAberrationIntensity > 0.0001) {
            vec2 offset = (uv - 0.5) * chromaticAberrationIntensity * length(uv - 0.5);
            color.r = sceneColour(uv + offset).r;
            color.b = sceneColour(uv - offset).b;
        }
    }

    // Apply exposure
    color *= exposure;

    // Add bloom
    vec3 bloom = vec3(0.0);
    if (bloomEnabled != 0 && bloomIntensity > 0.0001) {
        bloom = texture(bloomTexture, uv).rgb;
        color += bloom * bloomIntensity;
    }

    // Apply Lens Effects (Dirt & Starburst)
    if (lensEffectsEnabled != 0 && (lensDirtIntensity > 0.0001 || starburstIntensity > 0.0001)) {
        color = applyLensEffects(color, bloom, uv);
    }

    // Only apply effects for final render mode
    if (renderMode == 0) {
        // Dynamic saturation boost
        float dynamicSat = saturation;
        if (sampleCount > 64) dynamicSat *= 1.0 + min(0.2, (float(sampleCount) - 64.0) / 1000.0);
        color = adjustSaturation(color, dynamicSat);
        
        // --- NEW: Color Grading (Procedural LUTs) ---
        if (colorGradingMode > 0) {
            color = applyColorGrading(color);
        }

        // Tone mapping
        color = applyToneMap(color, toneMapMode);

        // Gamma correction
        color = pow(color, vec3(1.0 / 2.2));

        // Sharpening (unsharp mask in display-referred space, after tone map + gamma)
        if (sharpenEnabled != 0 && sharpenIntensity > 0.0001) {
            vec3 cC = toDisplayReferred(uv, sampleDivisor);
            vec3 blur = toDisplayReferred(uv + vec2(-texelSize.x, 0.0), sampleDivisor)
                      + toDisplayReferred(uv + vec2( texelSize.x, 0.0), sampleDivisor)
                      + toDisplayReferred(uv + vec2(0.0, -texelSize.y), sampleDivisor)
                      + toDisplayReferred(uv + vec2(0.0,  texelSize.y), sampleDivisor);
            color += (cC - blur * 0.25) * sharpenIntensity * 0.5;
        }

        // Engraving: after the picture is the one the screen shows, before the grain and the vignette
        if (engraveEnabled != 0) {
            color = engrave(clamp(color, 0.0, 1.0), uv);
        }

        // Film grain
        if (filmGrainEnabled != 0 && filmGrainIntensity > 0.0001) {
            color = filmGrain(color, uv, filmGrainIntensity, filmGrainTime);
        }

        // Vignette
        if (vignetteEnabled != 0 && vignetteIntensity > 0.0001) {
            color *= vignette(uv, vignetteIntensity, vignetteSoftness);
        }
    }

    // Ordered dithering as the very last step before quantization (CPU floor)
    if (deepColour != 0) color += bayerDither(gl_FragCoord.xy) / 65535.0;
    else color += bayerDither(gl_FragCoord.xy) / 255.0;

    FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
    if (transparentBackground != 0) FragColor.a = clamp(texture(accumTexture, uv).a / sampleDivisor, 0.0, 1.0);
}