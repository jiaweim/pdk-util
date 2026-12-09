package pdk.util.geometry.curve;

import pdk.chart.LineChart;
import pdk.chart.annotations.XYTextAnnotation;
import pdk.chart.data.xy.XYSeries;
import pdk.chart.data.xy.XYSeriesCollection;
import pdk.chart.renderer.xy.XYLineAndShapeRenderer;
import pdk.chart.swing.ChartPanel;
import pdk.util.data.Point;
import pdk.util.data.Point2D;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.util.Locale;

public final class BezierChartDemo {

    private static final int SLIDER_STEPS = 300;

    static void main() {
        SwingUtilities.invokeLater(BezierChartDemo::show);
    }

    private static void show() {
        Point2D[] controls = {
                Point.of(-16.0, 0.0),
                Point.of(0.0, 20.0),
                Point.of(16.0, 20.0),
                Point.of(16.0, 0.0)
        };
        BezierCurve bezier = new BezierCurve(controls);

        // 保留数据插入顺序，并允许竖直线段上的点具有相同的 x。
        XYSeries<String> polygon = new XYSeries<>("Control polygon", false, true);
        XYSeries<String> curve = new XYSeries<>("Bezier curve", false, true);
        XYSeries<String> first = new XYSeries<>("Level 1", false, true);
        XYSeries<String> second = new XYSeries<>("Level 2", false, true);
        XYSeries<String> result = new XYSeries<>("B(t)", false, true);

        setPoints(polygon, controls);

        double[] ts = new double[301];
        for (int i = 0; i < ts.length; i++) {
            ts[i] = (double) i / (ts.length - 1);
        }
        setPoints(curve, bezier.f(ts));

        XYSeriesCollection<String> dataset = new XYSeriesCollection<>();
        dataset.addSeries(polygon);
        dataset.addSeries(curve);
        dataset.addSeries(first);
        dataset.addSeries(second);
        dataset.addSeries(result);

        LineChart chart = new LineChart(dataset);
        chart.withBackgroundPaint(Color.WHITE)
                .withDomainGridlinePaint(Color.LIGHT_GRAY)
                .withRangeGridlinePaint(Color.LIGHT_GRAY);
        chart.getDomainAxisAsNumber()
                .withRange(-20.0, 20.0);
        chart.getRangeAxisAsNumber()
                .withRange(-3.0, 25.0);

        Color[] colors = {
                new Color(0x64748B),
                new Color(0x1D4ED8),
                new Color(0xC2410C),
                new Color(0x7E22CE),
                new Color(0x15803D)
        };

        XYLineAndShapeRenderer renderer = chart.getRenderer();
        renderer.setDefaultShapesVisible(true);

        for (int i = 0; i < colors.length; i++) {
            renderer.setSeriesPaint(i, colors[i]);
            renderer.setSeriesStroke(i, new BasicStroke(i == 1 ? 3.0f : 1.8f));
            renderer.setSeriesShape(i, new Ellipse2D.Double(-4, -4, 8, 8));
        }
        renderer.setSeriesShapesVisible(1, false);
        renderer.setSeriesLinesVisible(4, false);
        renderer.setSeriesShape(4, new Ellipse2D.Double(-6, -6, 12, 12));

        for (int i = 0; i < controls.length; i++) {
            Point2D p = controls[i];
            chart.addAnnotation(new XYTextAnnotation("P" + i, p.x, p.y + 1.2));
        }

        JSlider slider = new JSlider(0, SLIDER_STEPS, SLIDER_STEPS / 3);
        JLabel readout = new JLabel();

        Runnable update = () -> {
            double t = (double) slider.getValue() / SLIDER_STEPS;
            Point2D[] level1 = interpolateLevel(controls, t);
            Point2D[] level2 = interpolateLevel(level1, t);
            Point2D point = bezier.f(t);

            setPoints(first, level1);
            setPoints(second, level2);
            setPoints(result, point);
            readout.setText(String.format(Locale.ROOT,
                    "t = %.4f    B(t) = (%.4f, %.4f)", t, point.x, point.y));
        };
        slider.addChangeListener(event -> update.run());
        update.run();

        ChartPanel chartPanel = new ChartPanel(chart);
        chartPanel.setPreferredSize(new Dimension(860, 560));

        JPanel sliderPanel = new JPanel(new BorderLayout(12, 0));
        sliderPanel.add(slider, BorderLayout.CENTER);
        sliderPanel.add(readout, BorderLayout.EAST);

        JFrame frame = new JFrame("Bezier Curve");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.add(chartPanel, BorderLayout.CENTER);
        frame.add(sliderPanel, BorderLayout.SOUTH);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static Point2D[] interpolateLevel(Point2D[] points, double t) {
        Point2D[] next = new Point2D[points.length - 1];
        double u = 1.0 - t;
        for (int i = 0; i < next.length; i++) {
            Point2D a = points[i];
            Point2D b = points[i + 1];
            next[i] = Point.of(u * a.x + t * b.x, u * a.y + t * b.y);
        }
        return next;
    }

    private static void setPoints(XYSeries series, Point2D... points) {
        series.setNotify(false);
        try {
            series.clear();
            for (Point2D point : points) {
                series.add(point.x, point.y);
            }
        } finally {
            series.setNotify(true);
        }
    }
}