package pdk.util.geometry.curve;

import pdk.util.data.Point;
import pdk.util.data.Point2D;

import static java.util.Objects.requireNonNull;

/**
 * A two-dimensional B-spline curve evaluated using de Boor's algorithm.
 *
 * <p>For {@code N} control points and degree {@code p}, the knot vector
 * contains {@code N + p + 1} entries. The parameter domain is
 * {@code [knots[p], knots[N]]}.
 *
 * <p>At an interior knot, evaluation uses the span to its right.
 * At the upper endpoint, evaluation uses the span to its left.
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 09 Dec 2026, 7:25 PM
 */
public final class BSpline {

    private final int degree;
    private final double[] knots;
    private final Point2D[] controlPoints;

    /**
     * Constructs a B-spline curve and copies its knots and control points.
     *
     * @param degree        the polynomial degree, from zero to one less than
     *                      the number of control points
     * @param knots         the finite, nondecreasing knot vector
     * @param controlPoints the control points in curve order
     * @throws NullPointerException     if either array is {@code null}
     * @throws IllegalArgumentException if the degree, knots, or points
     *                                  are invalid, or the parameter domain has zero length
     */
    public BSpline(int degree, double[] knots, Point2D[] controlPoints) {
        requireNonNull(knots, "knots must not be null");
        requireNonNull(controlPoints, "controlPoints must not be null");

        this.degree = degree;
        this.knots = knots.clone();
        this.controlPoints = controlPoints.clone();
        validateDefinition(degree, this.knots, this.controlPoints);

        for (int i = 0; i < this.controlPoints.length; i++) {
            this.controlPoints[i] = this.controlPoints[i].copy();
        }
    }

    /**
     * Evaluates the curve at one parameter.
     *
     * @param u a finite parameter in the closed parameter domain
     * @return the curve point at {@code u}
     * @throws IllegalArgumentException if {@code u} is outside the domain
     *                                  or is not finite
     */
    public Point2D f(double u) {
        return evaluate(u, new double[degree + 1], new double[degree + 1]);
    }

    /**
     * Evaluates the curve at each supplied parameter, in input order.
     *
     * @param us the parameters to evaluate
     * @return the evaluated points, or an empty array for empty input
     * @throws NullPointerException     if {@code us} is {@code null}
     * @throws IllegalArgumentException if any parameter is invalid
     */
    public Point2D[] f(double[] us) {
        requireNonNull(us, "us must not be null");
        Point2D[] result = new Point2D[us.length];
        if (us.length == 0) {
            return result;
        }

        double[] x = new double[degree + 1];
        double[] y = new double[degree + 1];
        for (int i = 0; i < us.length; i++) {
            result[i] = evaluate(us[i], x, y);
        }
        return result;
    }

    /**
     * Evaluates a B-spline at one parameter using de Boor's algorithm.
     *
     * @param u             a finite parameter in the closed parameter domain
     * @param degree        the polynomial degree
     * @param knots         the finite, nondecreasing knot vector
     * @param controlPoints the control points in curve order
     * @return the curve point at {@code u}
     * @throws NullPointerException     if either array is {@code null}
     * @throws IllegalArgumentException if the curve definition or parameter
     *                                  is invalid
     */
    public static Point2D deBoor(
            double u, int degree, double[] knots, Point2D... controlPoints) {
        requireNonNull(knots, "knots must not be null");
        requireNonNull(controlPoints, "controlPoints must not be null");
        validateDefinition(degree, knots, controlPoints);

        return evaluate(u, degree, knots, controlPoints,
                new double[degree + 1], new double[degree + 1]);
    }

    private Point2D evaluate(double u, double[] x, double[] y) {
        return evaluate(u, degree, knots, controlPoints, x, y);
    }

    private static Point2D evaluate(
            double u, int degree, double[] knots, Point2D[] points,
            double[] x, double[] y) {
        int count = points.length;
        if (!Double.isFinite(u) || u < knots[degree] || u > knots[count]) {
            throw new IllegalArgumentException(
                    "u must be finite and in [" + knots[degree]
                            + ", " + knots[count] + "]: " + u);
        }

        int span = findSpan(u, degree, count, knots);
        for (int j = 0; j <= degree; j++) {
            Point2D point = points[span - degree + j];
            x[j] = point.x;
            y[j] = point.y;
        }

        for (int r = 1; r <= degree; r++) {
            // Work backwards so j - 1 still holds its value from the prior round.
            for (int j = degree; j >= r; j--) {
                int i = span - degree + j;
                double left = knots[i];
                double right = knots[i + degree - r + 1];
                double alpha = interpolationWeight(u, left, right);
                double beta = 1.0 - alpha;

                x[j] = beta * x[j - 1] + alpha * x[j];
                y[j] = beta * y[j - 1] + alpha * y[j];
            }
        }
        return Point.of(x[degree], y[degree]);
    }

    private static int findSpan(double u, int degree, int count, double[] knots) {
        boolean atUpperEndpoint = u == knots[count];
        int low = degree;
        int high = count;

        // Find the first knot > u, or the first knot >= u at the upper endpoint.
        while (low < high) {
            int mid = low + (high - low) / 2;
            boolean beforeBoundary = atUpperEndpoint
                    ? knots[mid] < u
                    : knots[mid] <= u;
            if (beforeBoundary) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low - 1;
    }

    private static double interpolationWeight(double u, double left, double right) {
        double width = right - left;
        if (Double.isFinite(width)) {
            return (u - left) / width;
        }

        // Scale first if subtracting two finite knots overflows.
        double scaledLeft = left * 0.5;
        return (u * 0.5 - scaledLeft) / (right * 0.5 - scaledLeft);
    }

    private static void validateDefinition(
            int degree, double[] knots, Point2D[] controlPoints) {
        int count = controlPoints.length;
        if (degree < 0 || degree >= count) {
            throw new IllegalArgumentException(
                    "degree must be non-negative and less than the control-point count");
        }
        if (knots.length != (long) count + degree + 1) {
            throw new IllegalArgumentException(
                    "knot count must equal control-point count + degree + 1");
        }

        int multiplicity = 1;
        for (int i = 0; i < knots.length; i++) {
            double knot = knots[i];
            if (!Double.isFinite(knot) || (i > 0 && knot < knots[i - 1])) {
                throw new IllegalArgumentException("knots must be finite and nondecreasing");
            }

            multiplicity = i > 0 && knot == knots[i - 1] ? multiplicity + 1 : 1;
            if (multiplicity > degree + 1) {
                throw new IllegalArgumentException("knot multiplicity exceeds degree + 1");
            }
        }
        if (knots[degree] >= knots[count]) {
            throw new IllegalArgumentException("parameter domain must have positive length");
        }

        for (int i = 0; i < count; i++) {
            Point2D point = controlPoints[i];
            if (point == null || !Double.isFinite(point.x) || !Double.isFinite(point.y)) {
                throw new IllegalArgumentException(
                        "controlPoints[" + i + "] must have finite coordinates");
            }
        }
    }
}