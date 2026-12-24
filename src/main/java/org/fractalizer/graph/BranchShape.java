package org.fractalizer.graph;

import java.util.Random;

/**
 * What the Branches step needs to know of its shape, worked out once for the shader.
 *
 * The shape is a stem two units high, from (0, -1, 0) to its tip at (0, 1, 0), with whorls of
 * branches on it, each branch being the whole shape again, smaller. Seen from the tip, with the
 * root at P = (0, -1, 0), one similarity S carries every whorl to the next: it shrinks by the
 * spacing and turns by the curl and the twist. The stem is therefore the curve S^k P, a straight
 * line when nothing curls, a logarithmic spiral when something does.
 */
final class BranchShape {

    /** Axis of the turn from a whorl to the next, and its angle in radians. */
    final float[] turn;
    /** Direction of the stem at its root, and the length of stem per whorl there. */
    final float[] stem;
    /** Direction the first branch leaves in, and 1 when the stem curls. */
    final float[] side;
    /** log(spacing), size of a branch, cosine and sine of its lean. */
    final float[] limb;
    /** Cosine and sine of the angle between two branches, first whorl with branches, thickness. */
    final float[] whorl;
    /** What holds the whole shape: its half widths across the plane of its branches and through it,
     *  at the root and at the tip. */
    final float[] hull;
    /** How the middle of the hull bends (constant, slope, square), and how many whorls to look at. */
    final float[] bend;

    private static final double[] ROOT = {0, -1, 0};

    BranchShape(HybridNode.Step st) {
        double q = Math.max(0.3, Math.min(0.96, st.getFoldLimit())), lq = Math.log(q);
        double size = Math.max(0.05, Math.min(0.9, st.getScale()));
        double lean = Math.toRadians(st.getRotZ()), thick = st.getMinRadius() * 0.5;
        int n = st.getCount();
        double bare = Math.ceil(Math.log(1 - Math.max(0, Math.min(0.9, st.getDist()))) / lq - 1e-6);

        // Twist about the stem, then curl about X: one rotation, by its quaternion.
        double a = Math.toRadians(st.getRotX()) / 2, b = Math.toRadians(st.getRotY()) / 2;
        double w = Math.cos(a) * Math.cos(b);
        double[] v = {Math.sin(a) * Math.cos(b), Math.cos(a) * Math.sin(b), Math.sin(a) * Math.sin(b)};
        if (w < 0) { w = -w; for (int i = 0; i < 3; i++) v[i] = -v[i]; }
        double len = Math.sqrt(dot(v, v)), angle = 2 * Math.atan2(len, w);
        double[] u = len < 1e-9 ? new double[]{0, 1, 0} : new double[]{v[0] / len, v[1] / len, v[2] / len};

        double[] around = cross(u, ROOT), t = new double[3];
        for (int i = 0; i < 3; i++) t[i] = lq * ROOT[i] + angle * around[i];
        double speed = Math.sqrt(dot(t, t));
        for (int i = 0; i < 3; i++) t[i] /= speed;
        double[] e = Math.abs(t[0]) < 0.9 ? new double[]{1, 0, 0} : new double[]{0, 0, 1};
        double along = dot(e, t);
        for (int i = 0; i < 3; i++) e[i] -= along * t[i];
        double l = Math.sqrt(dot(e, e));
        for (int i = 0; i < 3; i++) e[i] /= l;
        boolean curled = angle * Math.sqrt(dot(around, around)) > 1e-3;

        turn = floats(u, angle);
        stem = floats(t, speed);
        side = floats(e, curled ? 1 : 0);
        limb = new float[]{(float) lq, (float) size, (float) Math.cos(lean), (float) Math.sin(lean)};
        whorl = new float[]{(float) Math.cos(2 * Math.PI / n), (float) Math.sin(2 * Math.PI / n), (float) bare, (float) thick};

        double[][] cloud = sample(u, angle, lq, t, e, size, lean, n, (int) bare);
        double[] mid = spine(cloud);
        double[] h = new double[cloud.length], dx = new double[cloud.length], dz = new double[cloud.length];
        for (int i = 0; i < cloud.length; i++) {
            double[] p = cloud[i];
            h[i] = Math.max(0, Math.min(1, p[1] + 1));
            double y = p[1] + 1 - h[i], z = p[2] - (mid[0] + h[i] * (mid[1] + h[i] * mid[2]));
            dx[i] = Math.hypot(p[0], y);
            dz[i] = Math.hypot(z, y);
        }
        double[] x = widths(h, dx), z = widths(h, dz);
        double margin = 1.04, root = thick, tip = 0.5 * thick + 0.01;
        hull = new float[]{(float) (x[0] * margin + root), (float) (x[1] * margin + tip),
                (float) (z[0] * margin + root), (float) (z[1] * margin + tip)};
        // A branch may reach over this many of its neighbours: the wider and the closer, the more.
        double near = 1 + Math.ceil(2 * size * Math.max(Math.max(hull[0], hull[1]), Math.max(hull[2], hull[3])) / (1 - q));
        bend = new float[]{(float) mid[0], (float) mid[1], (float) mid[2], (float) Math.max(3, Math.min(8, near))};
    }

    /** The value of one of the step's uniforms, by its name. */
    float[] value(String name) {
        return switch (name) {
            case "turn" -> turn;
            case "stem" -> stem;
            case "side" -> side;
            case "limb" -> limb;
            case "whorl" -> whorl;
            case "hull" -> hull;
            case "bend" -> bend;
            default -> throw new IllegalStateException("no value for branches uniform " + name);
        };
    }

    /** Points of the shape: a point of the stem, carried by up to three of its maps drawn at random. */
    private static double[][] sample(double[] u, double angle, double lq, double[] t, double[] e,
                                     double size, double lean, int n, int bare) {
        Random rnd = new Random(1);
        double[][] out = new double[2000][];
        double[] bin = cross(e, t);
        double ca = Math.cos(lean), sa = Math.sin(lean);
        for (int i = 0; i < out.length; i++) {
            double on = 12 * rnd.nextDouble();
            double[] p = scaled(rotate(ROOT, u, on * angle), Math.exp(on * lq));
            for (int depth = (i % 5 + 1) / 2; depth > 0; depth--) {   // 0, 1, 1, 2, 2
                int k = bare + (int) Math.min(12, -2.5 * Math.log(1 - rnd.nextDouble()));
                double x = size * p[0], y = size * (p[1] + 1), z = size * p[2];
                double up = ca * y - sa * x, off = sa * y + ca * x;
                int j = rnd.nextInt(n);
                double phi = n == 2 ? 0 : 2 * Math.PI * j / n, cp = Math.cos(phi), sp = Math.sin(phi);
                double mirror = n == 2 && j == 1 ? -1 : 1;             // a pair is a shape and its image
                double[] at = new double[3];
                for (int c = 0; c < 3; c++) {
                    at[c] = ROOT[c] + up * t[c] + mirror * (off * cp - z * sp) * e[c] + (off * sp + z * cp) * bin[c];
                }
                p = scaled(rotate(at, u, k * angle), Math.exp(k * lq));
            }
            out[i] = p;
        }
        return out;
    }

    /** The parabola through the middle of the points, along the shape: where it bends to. */
    private static double[] spine(double[][] cloud) {
        int bins = 12;
        double[] lo = new double[bins], hi = new double[bins];
        java.util.Arrays.fill(lo, 1e9);
        java.util.Arrays.fill(hi, -1e9);
        for (double[] p : cloud) {
            int i = (int) Math.max(0, Math.min(bins - 1, (p[1] + 1) * bins));
            lo[i] = Math.min(lo[i], p[2]);
            hi[i] = Math.max(hi[i], p[2]);
        }
        double[][] m = new double[3][4];
        for (int i = 0; i < bins; i++) {
            if (hi[i] < lo[i]) continue;
            double x = (i + 0.5) / bins, y = 0.5 * (lo[i] + hi[i]);
            double[] f = {1, x, x * x, y};
            for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) m[r][c] += f[r] * f[c];
        }
        for (int r = 0; r < 3; r++) {
            m[r][r] += 1e-6;
            for (int o = 0; o < 3; o++) {
                if (o == r) continue;
                double k = m[o][r] / m[r][r];
                for (int c = r; c < 4; c++) m[o][c] -= k * m[r][c];
            }
        }
        return new double[]{m[0][3] / m[0][0], m[1][3] / m[1][1], m[2][3] / m[2][2]};
    }

    /** The two ends of the thinnest cone, r1 at h = 0 and r2 at h = 1, that holds points d from its axis. */
    private static double[] widths(double[] h, double[] d) {
        double most = 0;
        for (double v : d) most = Math.max(most, v);
        double[] best = {most, most};
        for (int s = 0; s <= 24; s++) {
            double r2 = most * s / 24, r1 = 0;
            for (int i = 0; i < h.length; i++) {
                double left = d[i] - r2 * h[i];
                if (left > 0) r1 = h[i] > 0.999 ? 1e9 : Math.max(r1, left / (1 - h[i]));
            }
            if (r1 * r1 + r1 * r2 + r2 * r2 < best[0] * best[0] + best[0] * best[1] + best[1] * best[1]) best = new double[]{r1, r2};
        }
        return best;
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] scaled(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }

    private static double[] rotate(double[] p, double[] u, double a) {
        double c = Math.cos(a), s = Math.sin(a), k = dot(u, p) * (1 - c);
        double[] x = cross(u, p);
        return new double[]{p[0] * c + x[0] * s + u[0] * k, p[1] * c + x[1] * s + u[1] * k, p[2] * c + x[2] * s + u[2] * k};
    }

    private static float[] floats(double[] v, double w) {
        return new float[]{(float) v[0], (float) v[1], (float) v[2], (float) w};
    }
}
