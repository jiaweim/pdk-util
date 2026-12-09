package pdk.util.geometry.surface;

import pdk.util.data.Point3D;

import static java.util.Objects.requireNonNull;


/**
 * A tensor-product Bézier surface defined by a rectangular control net.
 *
 * <p>The control point {@code controlPoints[i][j]} has index {@code i}
 * in the {@code u} direction and index {@code j} in the {@code v} direction.
 * <p>
 * Both parameters range over the closed interval {@code [0, 1]}.
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 09 Dec 2026, 4:07 PM
 */
public final class BezierSurface {

    private final Point3D[][] controlPoints;

    /**
     * Constructs a surface from a rectangular control net.
     *
     * <p>The outer array and each row are copied. The point values are immutable.
     *
     * @param controlPoints the control net indexed by {@code [uIndex][vIndex]}
     * @throws NullPointerException     if {@code controlPoints} is {@code null}
     * @throws IllegalArgumentException if the net is empty or not rectangular,
     *                                  a row or point is {@code null}, or any coordinate is non-finite
     */
    public BezierSurface(Point3D[][] controlPoints) {
        requireNonNull(controlPoints, "controlPoints must not be null");
        validateControlNet(controlPoints);

        this.controlPoints = new Point3D[controlPoints.length][];
        for (int i = 0; i < controlPoints.length; i++) {
            this.controlPoints[i] = controlPoints[i].clone();
        }
    }

    /**
     * Evaluates the surface at one parameter pair.
     *
     * @param u the parameter in the first control-net direction
     * @param v the parameter in the second control-net direction
     * @return the surface point at {@code (u, v)}
     * @throws IllegalArgumentException if either parameter is non-finite
     *                                  or outside {@code [0, 1]}
     */
    public Point3D f(double u, double v) {
        validateParameter(u, "u");
        validateParameter(v, "v");

        return evaluate(u, v, controlPoints,
                new Point3D[controlPoints.length],
                new Point3D[controlPoints[0].length]);
    }

    /**
     * Evaluates paired parameters in input order.
     *
     * <p>Result {@code i} corresponds to {@code (us[i], vs[i])}.
     * Two empty arrays yield an empty result.
     *
     * @param us the parameters in the first control-net direction
     * @param vs the parameters in the second control-net direction
     * @return the evaluated points in input order
     * @throws NullPointerException     if either array is {@code null}
     * @throws IllegalArgumentException if the array lengths differ or any
     *                                  parameter is non-finite or outside {@code [0, 1]}
     */
    public Point3D[] f(double[] us, double[] vs) {
        requireNonNull(us, "us must not be null");
        requireNonNull(vs, "vs must not be null");

        if (us.length != vs.length) {
            throw new IllegalArgumentException("us and vs must have the same length");
        }

        Point3D[] result = new Point3D[us.length];
        if (result.length == 0) {
            return result;
        }

        Point3D[] alongU = new Point3D[controlPoints.length];
        Point3D[] alongV = new Point3D[controlPoints[0].length];

        for (int i = 0; i < result.length; i++) {
            double u = us[i];
            double v = vs[i];
            validateParameter(u, "u");
            validateParameter(v, "v");
            result[i] = evaluate(u, v, controlPoints, alongU, alongV);
        }
        return result;
    }

    /**
     * Evaluates a control net using de Casteljau's algorithm in both directions.
     *
     * @param u             the parameter in the first control-net direction
     * @param v             the parameter in the second control-net direction
     * @param controlPoints the control net indexed by {@code [uIndex][vIndex]}
     * @return the surface point at {@code (u, v)}
     * @throws IllegalArgumentException if either parameter is non-finite or
     *                                  outside {@code [0, 1]}, or the control net is invalid
     */
    public static Point3D deCasteljau(
            double u, double v, Point3D[][] controlPoints) {
        validateParameter(u, "u");
        validateParameter(v, "v");
        validateControlNet(controlPoints);

        return evaluate(u, v, controlPoints,
                new Point3D[controlPoints.length],
                new Point3D[controlPoints[0].length]);
    }

    private static Point3D evaluate(
            double u, double v, Point3D[][] net,
            Point3D[] alongU, Point3D[] alongV) {

        for (int j = 0; j < alongV.length; j++) {
            for (int i = 0; i < alongU.length; i++) {
                alongU[i] = net[i][j];
            }
            alongV[j] = reduce(alongU, u);
        }
        return reduce(alongV, v);
    }

    private static Point3D reduce(Point3D[] work, double t) {
        if (t == 0.0) {
            return work[0];
        }
        if (t == 1.0) {
            return work[work.length - 1];
        }

        double s = 1.0 - t;
        for (int remaining = work.length - 1; remaining > 0; remaining--) {
            for (int i = 0; i < remaining; i++) {
                Point3D a = work[i];
                Point3D b = work[i + 1];
                work[i] = new Point3D(
                        s * a.x + t * b.x,
                        s * a.y + t * b.y,
                        s * a.z + t * b.z);
            }
        }
        return work[0];
    }

    private static void validateParameter(double t, String name) {
        if (!Double.isFinite(t) || t < 0.0 || t > 1.0) {
            throw new IllegalArgumentException(
                    name + " must be finite and in [0, 1]: " + t);
        }
    }

    private static void validateControlNet(Point3D[][] net) {
        if (net == null || net.length == 0
                || net[0] == null || net[0].length == 0) {
            throw new IllegalArgumentException("controlPoints must be a non-empty grid");
        }

        int vCount = net[0].length;
        for (int i = 0; i < net.length; i++) {
            Point3D[] row = net[i];
            if (row == null || row.length != vCount) {
                throw new IllegalArgumentException(
                        "controlPoints[" + i + "] must contain " + vCount + " points");
            }

            for (int j = 0; j < vCount; j++) {
                Point3D p = row[j];
                if (p == null || !Double.isFinite(p.x)
                        || !Double.isFinite(p.y) || !Double.isFinite(p.z)) {
                    throw new IllegalArgumentException(
                            "controlPoints[" + i + "][" + j
                                    + "] must be a point with finite coordinates");
                }
            }
        }
    }
}