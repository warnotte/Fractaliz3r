// DLSS Ray Reconstruction for the viewport: NGX on CUDA, reading the renderer's OpenGL
// textures and writing another, on the GL thread. Java side: RayReconstruction.java.
// This software contains source code provided by NVIDIA Corporation.
//
// Every entry returns 0, or an error code with its text in err (512 bytes).
#include <windows.h>
#include <GL/gl.h>
#include <cuda.h>
#include <cudaGL.h>
#include <cstdio>
#include <cstring>
#include "nvsdk_ngx.h"
#include "nvsdk_ngx_helpers.h"
#include "nvsdk_ngx_helpers_dlssd_cuda.h"

#define API extern "C" __declspec(dllexport)
enum { COLOR, NORMAL, DIFFUSE, SPECULAR, DEPTH, MOTION, OUTPUT, COUNT };
static const unsigned GL_TEX_2D = 0x0DE1;

static CUcontext ctx; static CUstream stream;
static NVSDK_NGX_Parameter* params; static NVSDK_NGX_Handle* feature;
static CUgraphicsResource res[COUNT]; static CUarray arr[COUNT];
static CUtexObject tex[COUNT]; static CUsurfObject surf;
static int inW, inH;
static bool started;

static int fail(char* err, const char* what, const char* why) {
    _snprintf_s(err, 512, _TRUNCATE, "%s: %s", what, why ? why : "?");
    return 1;
}
static int cu(CUresult r, const char* what, char* err) {
    if (r == CUDA_SUCCESS) return 0;
    const char* s = nullptr; cuGetErrorString(r, &s);
    return fail(err, what, s);
}
static int ngx(NVSDK_NGX_Result r, const char* what, char* err) {
    if (!NVSDK_NGX_FAILED(r)) return 0;
    char s[200]; _snprintf_s(s, sizeof s, _TRUNCATE, "0x%08x %ls", (unsigned)r, GetNGXResultAsString(r));
    return fail(err, what, s);
}
#define CU(x, what)  if (cu(x, what, err)) return 1
#define NGX(x, what) if (ngx(x, what, err)) return 2

static void releaseFeature() {
    if (feature) { cuCtxSynchronize(); NVSDK_NGX_CUDA_ReleaseFeature(feature); feature = nullptr; }
    if (surf) { cuSurfObjectDestroy(surf); surf = 0; }
    for (int i = 0; i < COUNT; i++) {
        if (tex[i]) { cuTexObjectDestroy(tex[i]); tex[i] = 0; }
        if (res[i]) { cuGraphicsUnregisterResource(res[i]); res[i] = nullptr; }
        arr[i] = nullptr;
    }
}

/** Start NGX on the GPU of the current OpenGL context. dir: where nvngx_dlssd.dll is; data: a writable folder. */
API int fz_open(const wchar_t* dir, const wchar_t* data, char* err) {
    if (started) return 0;
    CU(cuInit(0), "CUDA");
    CUdevice dev; unsigned n = 0;
    CU(cuGLGetDevices(&n, &dev, 1, CU_GL_DEVICE_LIST_ALL), "OpenGL's GPU in CUDA");
    if (!n) return fail(err, "CUDA", "OpenGL does not run on an NVIDIA GPU");
    CU(cuDevicePrimaryCtxRetain(&ctx, dev), "context");
    CU(cuCtxSetCurrent(ctx), "context");
    CU(cuStreamCreate(&stream, 0), "stream");
    const wchar_t* paths[] = {dir};
    NVSDK_NGX_FeatureCommonInfo info{}; info.PathListInfo.Path = paths; info.PathListInfo.Length = 1;
    info.LoggingInfo.MinimumLoggingLevel = NVSDK_NGX_LOGGING_LEVEL_OFF;
    NGX(NVSDK_NGX_CUDA_Init_with_ProjectID("7c1b7e0a-52d4-4c0e-9d0f-3f0f6c1d9a51", NVSDK_NGX_ENGINE_TYPE_CUSTOM, "1.0", data, &info), "NGX");
    NGX(NVSDK_NGX_CUDA_GetCapabilityParameters(&params), "NGX capabilities");
    int ok = 0, why = 0;
    NVSDK_NGX_Parameter_GetI(params, NVSDK_NGX_Parameter_SuperSamplingDenoising_Available, &ok);
    NVSDK_NGX_Parameter_GetI(params, NVSDK_NGX_Parameter_SuperSamplingDenoising_FeatureInitResult, &why);
    if (!ok) {
        char s[200]; _snprintf_s(s, sizeof s, _TRUNCATE, "not available on this GPU or driver (0x%08x)", (unsigned)why);
        return fail(err, "Ray Reconstruction", s);
    }
    started = true;
    return 0;
}

/** cfg: input w h, output W H, then the GL textures in the order of the enum. Replaces the feature before it. */
API int fz_create(const int* cfg, char* err) {
    if (!started) return fail(err, "Ray Reconstruction", "not started");
    CU(cuCtxSetCurrent(ctx), "context");
    releaseFeature();
    inW = cfg[0]; inH = cfg[1];
    int W = cfg[2], H = cfg[3];
    for (int i = 0; i < COUNT; i++)
        CU(cuGraphicsGLRegisterImage(&res[i], (GLuint)cfg[4 + i], GL_TEX_2D,
            i == OUTPUT ? CU_GRAPHICS_REGISTER_FLAGS_SURFACE_LDST : CU_GRAPHICS_REGISTER_FLAGS_READ_ONLY), "sharing a texture");
    NVSDK_NGX_CUDA_DLSSD_Create_Params c{};
    c.Feature.InDenoiseMode = NVSDK_NGX_DLSS_Denoise_Mode_DLUnified;
    c.Feature.InRoughnessMode = NVSDK_NGX_DLSS_Roughness_Mode_Packed;
    c.Feature.InUseHWDepth = NVSDK_NGX_DLSS_Depth_Type_Linear;
    c.Feature.InWidth = inW; c.Feature.InHeight = inH; c.Feature.InTargetWidth = W; c.Feature.InTargetHeight = H;
    double ratio = (double)W / inW;
    c.Feature.InPerfQualityValue = ratio < 1.05 ? NVSDK_NGX_PerfQuality_Value_DLAA
        : ratio > 2.5 ? NVSDK_NGX_PerfQuality_Value_UltraPerformance
        : ratio > 1.85 ? NVSDK_NGX_PerfQuality_Value_MaxPerf
        : ratio > 1.6 ? NVSDK_NGX_PerfQuality_Value_Balanced : NVSDK_NGX_PerfQuality_Value_MaxQuality;
    c.Feature.InFeatureCreateFlags = NVSDK_NGX_DLSS_Feature_Flags_IsHDR | NVSDK_NGX_DLSS_Feature_Flags_MVLowRes;
    c.InCUContext = ctx; c.InCUStream = stream;
    NGX(NGX_CUDA_CREATE_DLSSD_EXT(&feature, params, &c), "creating Ray Reconstruction");
    return 0;
}

/** The CUDA views of the mapped textures, made again only when a texture's memory moved. */
static int views(char* err) {
    for (int i = 0; i < COUNT; i++) {
        CUarray a; CU(cuGraphicsSubResourceGetMappedArray(&a, res[i], 0, 0), "mapped texture");
        if (a == arr[i]) continue;
        CUDA_RESOURCE_DESC r{}; r.resType = CU_RESOURCE_TYPE_ARRAY; r.res.array.hArray = a;
        if (i == OUTPUT) {
            if (surf) { cuSurfObjectDestroy(surf); surf = 0; }
            CU(cuSurfObjectCreate(&surf, &r), "surface");
        } else {
            if (tex[i]) { cuTexObjectDestroy(tex[i]); tex[i] = 0; }
            CUDA_TEXTURE_DESC t{};
            t.addressMode[0] = t.addressMode[1] = t.addressMode[2] = CU_TR_ADDRESS_MODE_CLAMP;
            t.filterMode = CU_TR_FILTER_MODE_POINT;
            CU(cuTexObjectCreate(&tex[i], &r, &t, nullptr), "texture");
        }
        arr[i] = a;
    }
    return 0;
}

static int evaluate(const float* f, char* err) {
    if (views(err)) return 1;
    NVSDK_NGX_CUDA_DLSSD_Eval_Params e{};
    e.pInColor = &tex[COLOR]; e.pInDepth = &tex[DEPTH]; e.pInNormals = &tex[NORMAL];
    e.pInDiffuseAlbedo = &tex[DIFFUSE]; e.pInSpecularAlbedo = &tex[SPECULAR];
    e.pInMotionVectors = &tex[MOTION]; e.pInOutput = &surf;
    // the sign that brings detail back, measured on a still camera (Fractal-Next/dlss-trial)
    e.InJitterOffsetX = -f[0]; e.InJitterOffsetY = -f[1];
    e.InMVScaleX = 1; e.InMVScaleY = 1;
    e.InRenderSubrectDimensions = {(unsigned)inW, (unsigned)inH};
    e.InReset = f[2] != 0; e.InFrameTimeDeltaInMsec = f[3];
    NGX(NGX_CUDA_EVALUATE_DLSSD_EXT(feature, params, &e), "Ray Reconstruction");
    return 0;
}

/** f: jitter x y in input pixels (y along the texture's rows), reset, milliseconds since the last frame. */
API int fz_evaluate(const float* f, char* err) {
    if (!feature) return fail(err, "Ray Reconstruction", "no feature");
    CU(cuCtxSetCurrent(ctx), "context");
    CU(cuGraphicsMapResources(COUNT, res, stream), "map");
    int r = evaluate(f, err);
    char ignored[512];
    int u = cu(cuGraphicsUnmapResources(COUNT, res, stream), "unmap", r ? ignored : err);
    return r ? r : u;
}

/** Before the textures given to fz_create are deleted. */
API void fz_release() {
    if (started && cuCtxSetCurrent(ctx) == CUDA_SUCCESS) releaseFeature();
}

API void fz_close() {
    if (!started) return;
    fz_release();
    NVSDK_NGX_CUDA_DestroyParameters(params); NVSDK_NGX_CUDA_Shutdown();
    cuStreamDestroy(stream);
    started = false;
}
