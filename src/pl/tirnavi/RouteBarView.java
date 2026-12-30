package pl.tirnavi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * TomTom-style route bar: whole route as a horizontal strip with the
 * driven part filled, current position, destination flag and markers
 * for fuel stations / parkings along the route.
 */
final class RouteBarView extends View {
    static final class Marker {
        float fraction;      // 0..1 along the route
        boolean fuel;        // true = fuel station, false = parking
        boolean passed;
        int kmAhead = -1;    // distance from current position, km
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Marker> markers = new ArrayList<>();
    /** Traffic segments: [fromFraction, toFraction, level]. */
    private final List<float[]> traffic = new ArrayList<>();
    private float progress = 0f;
    private boolean hasRoute = false;

    RouteBarView(Context c) {
        super(c);
    }

    void setRoute(boolean hasRoute, float progress, List<Marker> markers) {
        setRoute(hasRoute, progress, markers, null);
    }

    void setRoute(boolean hasRoute, float progress, List<Marker> markers,
                  List<float[]> trafficSegments) {
        this.hasRoute = hasRoute;
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.markers.clear();
        if (markers != null) this.markers.addAll(markers);
        this.traffic.clear();
        if (trafficSegments != null) this.traffic.addAll(trafficSegments);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float pad = Ui.dp(getContext(), 14);
        float y = h * 0.62f;
        float x0 = pad;
        float x1 = w - pad;

        // track
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Ui.dp(getContext(), 7));
        paint.setColor(Color.argb(90, 154, 163, 181));
        canvas.drawLine(x0, y, x1, y, paint);

        if (!hasRoute) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.MUTED);
            paint.setTextSize(Ui.dp(getContext(), 11));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Pasek trasy: parkingi i stacje paliw pojawią się po wyznaczeniu trasy",
                    w / 2f, y - Ui.dp(getContext(), 10), paint);
            return;
        }

        // driven part
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Ui.GREEN);
        canvas.drawLine(x0, y, x0 + (x1 - x0) * progress, y, paint);

        // traffic segments ahead: yellow / orange / red / burgundy,
        // closed road = red-white stripes + no-entry sign
        for (float[] seg : traffic) {
            float sx = x0 + (x1 - x0) * Math.max(0f, Math.min(1f, seg[0]));
            float ex = x0 + (x1 - x0) * Math.max(0f, Math.min(1f, seg[1]));
            if (ex < sx + Ui.dp(getContext(), 4)) ex = sx + Ui.dp(getContext(), 4);
            int level = (int) seg[2];
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(Ui.dp(getContext(), 9));
            if (level == 5) {
                float stripe = Ui.dp(getContext(), 7);
                boolean red = true;
                for (float x = sx; x < ex; x += stripe) {
                    paint.setColor(red ? Color.rgb(232, 17, 45) : Color.WHITE);
                    canvas.drawLine(x, y, Math.min(ex, x + stripe), y, paint);
                    red = !red;
                }
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(Ui.dp(getContext(), 15));
                canvas.drawText("⛔", sx, y - Ui.dp(getContext(), 9), paint);
            } else {
                paint.setColor(level == 1 ? Color.rgb(255, 210, 31)
                        : level == 2 ? Color.rgb(255, 138, 30)
                        : level == 3 ? Color.rgb(255, 46, 46)
                        : Color.rgb(122, 12, 30));
                canvas.drawLine(sx, y, ex, y, paint);
            }
        }
        paint.setStrokeCap(Paint.Cap.ROUND);

        // POI markers
        for (Marker m : markers) {
            float x = x0 + (x1 - x0) * Math.max(0f, Math.min(1f, m.fraction));
            float r = Ui.dp(getContext(), 11);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(m.passed
                    ? Color.argb(120, 90, 100, 120)
                    : (m.fuel ? Ui.AMBER : Ui.ACCENT));
            canvas.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(getContext(), 2));
            paint.setColor(Color.WHITE);
            canvas.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Ui.dp(getContext(), 11));
            canvas.drawText(m.fuel ? "⛽" : "🅿", x, y + Ui.dp(getContext(), 4), paint);
            if (!m.passed && m.kmAhead >= 0) {
                paint.setColor(Color.WHITE);
                paint.setTextSize(Ui.dp(getContext(), 12));
                canvas.drawText(String.valueOf(m.kmAhead), x,
                        y - Ui.dp(getContext(), 16), paint);
            }
        }

        // current position
        float px = x0 + (x1 - x0) * progress;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(px, y, Ui.dp(getContext(), 7), paint);
        paint.setColor(Ui.GREEN);
        canvas.drawCircle(px, y, Ui.dp(getContext(), 4), paint);

        // destination flag
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Ui.dp(getContext(), 15));
        canvas.drawText("🏁", x1, y - Ui.dp(getContext(), 8), paint);
    }
}
