
/**
 * The depth of field of a reconstructed image (DLSS). The path tracer's own (getCameraRayDOF)
 * shoots its rays through the lens; a denoiser wants every pixel sharp before it, and the blur
 * after. This is that blur: the same lens, from the sharp image and the depth it was drawn with.
 *
 * A point at depth z, seen through the lens point L, lands L * (1/zf - 1/z) away from where the
 * lens's centre sees it, on the plane one unit away: that is its circle of confusion, for any
 * distance and any zoom. zf is the depth of the focal surface along the pixel's ray, a sphere
 * around the camera as in getCameraRayDOF, or the tilted plane.
 *
 * Compiled three times: NEAREST widens what is in front by one sample, TILES writes, per tile,
 * the widest circle that reaches it (what a pixel must search), and without either, the blur.
 * #version and the pass's name are put before this file by the engine.
 */

out vec4 FragColor;

uniform sampler2D depthTex;          // view depth, at the size the sample was drawn at
#ifdef NEAREST

/** The image is finer than its depth, and a bright edge spills over its neighbours: were they
 *  taken for the background, that light would be blurred as the background is, into a halo. */
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy), last = textureSize(depthTex, 0) - 1;
    float z = 1e30;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++)
        z = min(z, texelFetch(depthTex, clamp(p + ivec2(x, y), ivec2(0), last), 0).r);
    FragColor = vec4(z);
}

#else
uniform vec2 jitter;                 // where in its pixel the sample was taken
uniform vec2 outSize;                // the image
uniform float tanHalfFov;
uniform float aperture;
uniform float focalDistance;
uniform int tiltShiftEnabled;
uniform float tiltAngleX;
uniform float tiltAngleY;
uniform float dofChromaticStrength;

const int TILE = 32;
const float TAU = 6.28318530718;

/** Past this the search is too wide for its samples: the blur stops growing. */
float widest() { return outSize.y * 0.12; }

/** Depth of the surface in focus along the ray through p (pixels), for a focal distance f. */
float focalDepth(vec2 p, float f) {
    vec2 s = (p / outSize * 2.0 - 1.0) * vec2(tanHalfFov * outSize.x / outSize.y, tanHalfFov);
    vec3 d = normalize(vec3(s, 1.0));
    float t = f;
    if (tiltShiftEnabled != 0 && (abs(tiltAngleX) > 0.001 || abs(tiltAngleY) > 0.001)) {
        // the camera's own axes: right x, up y, forward z
        const vec3 right = vec3(1.0, 0.0, 0.0), up = vec3(0.0, 1.0, 0.0);
        vec3 pn = vec3(0.0, 0.0, 1.0);
        pn = pn * cos(tiltAngleX) + cross(right, pn) * sin(tiltAngleX) + right * dot(right, pn) * (1.0 - cos(tiltAngleX));
        pn = pn * cos(tiltAngleY) + cross(up, pn) * sin(tiltAngleY) + up * dot(up, pn) * (1.0 - cos(tiltAngleY));
        pn = normalize(pn);
        float denom = dot(d, pn);
        if (abs(denom) > 0.0001) t = max(f * pn.z / denom, f * 0.01);
    }
    return t * d.z;
}

float depthAt(vec2 p) {
    ivec2 size = textureSize(depthTex, 0);
    vec2 at = p / outSize * vec2(size) - jitter;
    return texelFetch(depthTex, clamp(ivec2(floor(at)), ivec2(0), size - 1), 0).r;
}

/** Radius of the circle of confusion in pixels, for the red, green and blue the lens focuses
 *  at different distances. */
vec3 circle(vec2 p, float z) {
    float iz = 1.0 / max(z, 1e-30);
    float k = aperture * outSize.y * 0.5 / tanHalfFov;
    if (dofChromaticStrength <= 0.0001) return vec3(min(abs(1.0 / focalDepth(p, focalDistance) - iz) * k, widest()));
    vec3 c = vec3(1.0 / focalDepth(p, focalDistance * (1.0 - dofChromaticStrength)), 1.0 / focalDepth(p, focalDistance),
                  1.0 / focalDepth(p, focalDistance * (1.0 + dofChromaticStrength)));
    return min(abs(c - iz) * k, vec3(widest()));
}

float largest(vec3 v) { return max(v.x, max(v.y, v.z)); }

#ifdef TILES

void main() {
    vec2 a = floor(gl_FragCoord.xy) * float(TILE), b = a + float(TILE);
    vec2 texel = outSize / vec2(textureSize(depthTex, 0));
    float reach = widest() + texel.y, found = 0.0;
    // every other sample is enough outside the tile: a circle that matters is wider than that
    for (float y = max(a.y - reach, 0.0); y < min(b.y + reach, outSize.y); ) {
        for (float x = max(a.x - reach, 0.0); x < min(b.x + reach, outSize.x); ) {
            vec2 p = vec2(x, y) + 0.5 * texel;
            vec2 away = max(max(a - p, p - b), 0.0);
            float c = largest(circle(p, depthAt(p)));
            if (c + texel.x + 1.0 >= length(away)) found = max(found, c);
            x += (x < a.x || x > b.x) ? 2.0 * texel.x : texel.x;
        }
        y += (y < a.y || y > b.y) ? 2.0 * texel.y : texel.y;
    }
    FragColor = vec4(found);
}

#else

uniform sampler2D image;             // the sharp image, with its mipmaps
uniform sampler2D tiles;
uniform int bokehBlades;
uniform float bokehRotation;
uniform float anamorphicRatio;
uniform float opticalVignettingStrength;

/** A point of the unit disc put on the lens: its blades, its squeeze, its cat's eye. */
vec2 lens(vec2 d, vec2 screen) {
    if (bokehBlades >= 3) {
        float r = length(d);
        if (r > 0.0001) {
            float theta = atan(d.y, d.x) + bokehRotation, n = float(bokehBlades), half_ = 0.5 * TAU / n;
            r *= cos(half_) / cos(mod(theta + half_, TAU / n) - half_);
            d = r * vec2(cos(theta), sin(theta));
        }
    }
    d.y *= anamorphicRatio;
    if (opticalVignettingStrength > 0.001) {
        float far = length(screen);
        vec2 rad = far > 0.001 ? screen / far : vec2(1.0, 0.0), tang = vec2(-rad.y, rad.x);
        d = rad * dot(d, rad) * max(1.0 - opticalVignettingStrength * far * far, 0.1) + tang * dot(d, tang);
    }
    return d;
}

void main() {
    vec2 p = gl_FragCoord.xy;
    vec4 sharp = texelFetch(image, ivec2(p), 0);
    float R = texelFetch(tiles, ivec2(p) / TILE, 0).r;
    if (R < 0.5) { FragColor = sharp; return; }

    float z = depthAt(p);
    vec3 own = circle(p, z);
    vec2 screen = p / outSize * 2.0 - 1.0;
    // A spiral over the widest circle around. What lies there counts when its own circle
    // reaches this pixel; what is behind this pixel cannot spread over it more than it is
    // blurred itself. A sample that does not count adds the average so far, so that the
    // edges of the blur stay smooth.
    int n = clamp(int(R * R * 1.5), 12, 160);
    float lod = max(0.0, log2(R * sqrt(3.14159 / float(n))));
    vec3 sum = sharp.rgb;
    float total = 1.0;
    for (int i = 0; i < n; i++) {
        float r = sqrt((float(i) + 0.5) / float(n)), a = float(i) * 2.39996323;
        vec2 q = p + lens(r * vec2(cos(a), sin(a)), screen) * R;
        if (any(lessThan(q, vec2(0.0))) || any(greaterThanEqual(q, outSize))) continue;
        float zq = depthAt(q);
        vec3 c = circle(q, zq);
        if (zq > z) c = min(c, own * 2.0);
        vec3 covers = smoothstep(vec3(r * R - 0.5), vec3(r * R + 0.5), c);
        // no wider a mipmap than the sample's own blur: what is in focus must not smear
        vec3 light = textureLod(image, q / outSize, min(lod, log2(max(largest(c), 1.0)))).rgb;
        sum += mix(sum / total, light, covers);
        total += 1.0;
    }
    FragColor = vec4(sum / total, sharp.a);
}

#endif
#endif
