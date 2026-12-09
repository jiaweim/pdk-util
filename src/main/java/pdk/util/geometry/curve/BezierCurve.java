package pdk.util.geometry.curve;

import pdk.util.data.Point;
import pdk.util.data.Point2D;

import static java.util.Objects.requireNonNull;

/**
 * A two-dimensional Bézier curve defined by an ordered set of control points.
 *
 * <p>A curve with {@code n} control points has degree at most {@code n - 1}.
 * A single control point defines a constant curve.
 *
 * <p>The parameter domain is the closed interval {@code [0, 1]}.
 * The curve starts at the first control point at {@code t = 0}
 * and ends at the last control point at {@code t = 1}.
 * <p>
 * Curve points are evaluated using de Casteljau's algorithm.
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 09 Dec 2026, 2:02 PM
 */
public final class BezierCurve {

    private final Point2D[] controlPoints;

    /**
     * Constructs a Bézier curve from the supplied control points.
     *
     * <p>Each control point is copied during construction. Subsequent changes
     * to the supplied array or its points do not affect this curve.
     *
     * @param controlPoints the control points in order from the start of the
     *                      curve to the end, with at least one point
     * @throws NullPointerException     if {@code controlPoints} is {@code null}
     * @throws IllegalArgumentException if the array is empty, any control point
     *                                  is {@code null}, or any coordinate is non-finite
     */
    public BezierCurve(Point2D[] controlPoints) {
        requireNonNull(controlPoints, "controlPoints must not be null");
        if (controlPoints.length == 0) {
            throw new IllegalArgumentException("controlPoints must not be empty");
        }

        this.controlPoints = new Point2D[controlPoints.length];

        for (int i = 0; i < controlPoints.length; i++) {
            Point2D point = controlPoints[i];
            validateControlPoint(point, i);

            this.controlPoints[i] = point.copy();
        }
    }

    /**
     * Evaluates this curve at the specified parameter.
     *
     * <p>At {@code t = 0} or {@code t = 1}, this method returns a copy of the
     * corresponding endpoint. For a constant curve, it returns a copy of the
     * sole control point for every valid parameter.
     *
     * @param t the curve parameter, which must be finite and in {@code [0, 1]}
     * @return the point on the curve at {@code t}
     * @throws IllegalArgumentException if {@code t} is non-finite or outside
     *                                  {@code [0, 1]}
     */
    public Point2D f(double t) {
        validateParameter(t);

        int count = controlPoints.length;
        return evaluate(t, controlPoints, new double[count], new double[count]);
    }

    /**
     * Evaluates this curve at each supplied parameter, in input order.
     *
     * <p>The returned array has the same length as {@code ts}, and the point
     * at index {@code i} corresponds to {@code ts[i]}. Parameters may be
     * repeated or supplied in any order. An empty input yields an empty array.
     *
     * @param ts the curve parameters, each finite and in {@code [0, 1]}
     * @return the evaluated points in input order
     * @throws NullPointerException     if {@code ts} is {@code null}
     * @throws IllegalArgumentException if any parameter is non-finite or outside
     *                                  {@code [0, 1]}
     * @see #f(double)
     */
    public Point2D[] f(double[] ts) {
        requireNonNull(ts, "ts must not be null");
        Point2D[] result = new Point2D[ts.length];
        if (ts.length == 0) {
            return result;
        }

        int count = controlPoints.length;
        double[] x = new double[count];
        double[] y = new double[count];

        for (int i = 0; i < ts.length; i++) {
            double t = ts[i];
            validateParameter(t);
            result[i] = evaluate(t, controlPoints, x, y);
        }
        return result;
    }

    /**
     * Evaluates the Bézier curve defined by the supplied control points using
     * de Casteljau's algorithm.
     *
     * <p>Each round replaces adjacent points {@code A} and {@code B} with their
     * linear interpolation {@code (1 - t) * A + t * B}. The rounds continue
     * until a single point remains. The input control points are not modified.
     *
     * <p>For {@code n} control points, evaluation takes O(n²) time and uses
     * O(n) auxiliary space.
     *
     * @param t             the curve parameter, which must be finite and in {@code [0, 1]}
     * @param controlPoints the control points in order from the start of the
     *                      curve to the end, with at least one point
     * @return the point on the curve at {@code t}
     * @throws IllegalArgumentException if {@code t} is non-finite or outside
     *                                  {@code [0, 1]}, the control-point array
     *                                  is {@code null} or empty, any control point
     *                                  is {@code null}, or any coordinate is non-finite
     */
    public static Point2D deCasteljau(double t, Point2D... controlPoints) {
        validateParameter(t);
        if (controlPoints == null || controlPoints.length == 0) {
            throw new IllegalArgumentException(
                    "controlPoints must not be null or empty");
        }

        int count = controlPoints.length;
        for (int i = 0; i < count; i++) {
            validateControlPoint(controlPoints[i], i);
        }

        return evaluate(t, controlPoints, new double[count], new double[count]);
    }

    private static Point2D evaluate(double t, Point2D[] controlPoints, double[] x, double[] y) {
        int count = controlPoints.length;

        if (t == 0.0 || count == 1) {
            return controlPoints[0].copy();
        }
        if (t == 1.0) {
            return controlPoints[count - 1].copy();
        }

        for (int i = 0; i < count; i++) {
            x[i] = controlPoints[i].x;
            y[i] = controlPoints[i].y;
        }

        double u = 1.0 - t;
        for (int remaining = count - 1; remaining > 0; remaining--) {
            for (int i = 0; i < remaining; i++) {
                x[i] = u * x[i] + t * x[i + 1];
                y[i] = u * y[i] + t * y[i + 1];
            }
        }

        return Point.of(x[0], y[0]);
    }


    private static void validateParameter(double t) {
        if (!Double.isFinite(t) || t < 0.0 || t > 1.0) {
            throw new IllegalArgumentException("t must be finite and in [0, 1]: " + t);
        }
    }

    private static void validateControlPoint(Point2D point, int index) {
        if (point == null) {
            throw new IllegalArgumentException("controlPoints[" + index + "] must not be null");
        }
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y)) {
            throw new IllegalArgumentException(
                    "controlPoints[" + index + "] must have finite coordinates");
        }
    }
}