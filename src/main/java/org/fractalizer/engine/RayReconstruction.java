package org.fractalizer.engine;

import org.fractalizer.config.DataDirs;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.APIUtil;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * DLSS Ray Reconstruction (NVIDIA RTX): turns one noisy sample per pixel and its guides
 * into a clean image, larger, using the frames before it. The work is in the native library
 * {@code dlss/fzdlss.dll} (native/dlss), which reads the OpenGL textures through CUDA; the
 * folder is optional, and without it, or without an RTX GPU, {@link #open} says why not.
 *
 * <p>GL thread only, but for {@link #installed}.
 */
public final class RayReconstruction {

    private static final String LIBRARY = "fzdlss.dll", NVIDIA_LIBRARY = "nvngx_dlssd.dll";
    private static final int ERROR_BYTES = 512;

    private SharedLibrary library;
    private long create, evaluate, release, close;
    private GLSLEngine.GuidedBuffers buffers;

    private RayReconstruction() {}

    /** Whether the two libraries are there: cheap, says nothing of the GPU. */
    public static boolean installed() {
        File dir = DataDirs.of("dlss");
        return System.getProperty("os.name", "").startsWith("Windows")
                && new File(dir, LIBRARY).isFile() && new File(dir, NVIDIA_LIBRARY).isFile();
    }

    /** @throws RuntimeException saying why it is not available */
    static RayReconstruction open() {
        if (!installed()) throw new RuntimeException("the dlss folder is not there");
        RayReconstruction r = new RayReconstruction();
        File dir = DataDirs.of("dlss").getAbsoluteFile();
        try {
            r.library = APIUtil.apiCreateLibrary(new File(dir, LIBRARY).getPath());
        } catch (UnsatisfiedLinkError e) {        // nvcuda.dll missing: no NVIDIA driver
            throw new RuntimeException("no NVIDIA driver, or one without CUDA", e);
        }
        r.create = r.address("fz_create"); r.evaluate = r.address("fz_evaluate");
        r.release = r.address("fz_release"); r.close = r.address("fz_close");
        File data = new File(System.getProperty("java.io.tmpdir"), "fractalizer-dlss");
        data.mkdirs();
        try (MemoryStack s = MemoryStack.stackPush()) {
            ByteBuffer err = s.calloc(ERROR_BYTES);
            check(JNI.invokePPPI(MemoryUtil.memAddress(s.UTF16(dir.getPath())), MemoryUtil.memAddress(s.UTF16(data.getPath())),
                    MemoryUtil.memAddress(err), r.address("fz_open")), err);
        }
        return r;
    }

    private long address(String name) {
        long a = library.getFunctionAddress(name);
        if (a == 0) throw new RuntimeException(LIBRARY + " has no " + name);
        return a;
    }

    private static void check(int result, ByteBuffer err) {
        if (result != 0) throw new RuntimeException(MemoryUtil.memASCII(MemoryUtil.memAddress(err)));
    }

    /** Work from now on with these buffers, whose sizes it takes. Costs a moment, and the history. */
    void use(GLSLEngine.GuidedBuffers b) {
        try (MemoryStack s = MemoryStack.stackPush()) {
            ByteBuffer err = s.calloc(ERROR_BYTES);
            var cfg = s.mallocInt(4 + b.textures.length);
            cfg.put(b.width).put(b.height).put(b.outWidth).put(b.outHeight).put(b.textures).flip();
            check(JNI.invokePPI(MemoryUtil.memAddress(cfg), MemoryUtil.memAddress(err), create), err);
            buffers = b;
        }
    }

    /** Whether it works with these buffers: another may have taken it since. */
    public boolean uses(GLSLEngine.GuidedBuffers b) { return b != null && buffers == b; }

    /** One frame, from the guided sample in the buffers to their last texture.
     *  @param reset forget the frames before: another scene, or one that changed */
    public void evaluate(float jitterX, float jitterY, boolean reset, float elapsedMs) {
        if (buffers == null) throw new IllegalStateException("no buffers");
        try (MemoryStack s = MemoryStack.stackPush()) {
            ByteBuffer err = s.calloc(ERROR_BYTES);
            check(JNI.invokePPI(MemoryUtil.memAddress(s.floats(jitterX, jitterY, reset ? 1f : 0f, elapsedMs)),
                    MemoryUtil.memAddress(err), evaluate), err);
        }
    }

    /** Let go of the buffers, before they are deleted. */
    void release() {
        if (buffers != null) { JNI.invokeV(release); buffers = null; }
    }

    void close() { JNI.invokeV(close); buffers = null; }
}
