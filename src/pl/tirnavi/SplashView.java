package pl.tirnavi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Animated splash: three trucks driving towards the viewer. */
public class SplashView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = System.currentTimeMillis();
    public float progress = 0f;
    public String status = "Uruchamiam nawigację...";

    public SplashView(Context context) {
        super(context);
        setBackgroundColor(Color.rgb(8, 13, 26));
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        float t = (System.currentTimeMillis() - start) / 1000f;

        // Sky gradient
        paint.setShader(new LinearGradient(0, 0, 0, h,
                Color.rgb(10, 18, 40), Color.rgb(8, 13, 26),
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        // Road
        float horizon = h * 0.62f;
        paint.setColor(Color.rgb(22, 28, 44));
        android.graphics.Path road = new android.graphics.Path();
        road.moveTo(w * 0.42f, horizon);
        road.lineTo(w * 0.58f, horizon);
        road.lineTo(w * 0.98f, h);
        road.lineTo(w * 0.02f, h);
        road.close();
        c.drawPath(road, paint);
        // Lane dashes moving towards viewer
        paint.setColor(Color.rgb(240, 200, 80));
        for (int i = 0; i < 6; i++) {
            float p = ((t * 0.55f + i / 6f) % 1f);
            float y = horizon + (h - horizon) * p * p;
            float dashH = 3 + 26 * p * p;
            float dashW = 2 + 7 * p;
            c.drawRect(w / 2f - dashW / 2, y, w / 2f + dashW / 2,
                    y + dashH, paint);
        }

        // Trucks: MAN left, DAF center (biggest), Scania right.
        // They grow slightly and bob, as if driving towards the viewer.
        float grow = 1f + 0.05f * (float) Math.sin(t * 1.6f);
        drawTruck(c, w * 0.20f, horizon + h * 0.10f, w * 0.20f * grow,
                Color.rgb(46, 110, 190), "MAN", t, 0);
        drawTruck(c, w * 0.80f, horizon + h * 0.10f, w * 0.20f * grow,
                Color.rgb(200, 60, 60), "SCANIA", t, 2);
        drawTruck(c, w * 0.50f, horizon + h * 0.16f, w * 0.30f * grow,
                Color.rgb(20, 160, 140), "DAF", t, 1);

        // Title
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setTextSize(h * 0.055f);
        c.drawText("Nawigacja TIR", w / 2f, h * 0.16f, paint);
        paint.setFakeBoldText(false);
        paint.setTextSize(h * 0.026f);
        paint.setColor(Color.rgb(154, 163, 181));
        c.drawText("trasy dla zestawów 16,5 m • ruch na żywo • CamSam",
                w / 2f, h * 0.16f + h * 0.045f, paint);

        // Progress bar
        float barW = w * 0.62f, barX = (w - barW) / 2f;
        float barY = h * 0.90f, barH = Math.max(8f, h * 0.014f);
        paint.setColor(Color.rgb(32, 42, 66));
        c.drawRoundRect(new RectF(barX, barY, barX + barW, barY + barH),
                barH / 2, barH / 2, paint);
        paint.setColor(Color.rgb(52, 199, 123));
        float fill = barW * Math.max(0f, Math.min(1f, progress));
        if (fill > barH) {
            c.drawRoundRect(new RectF(barX, barY, barX + fill, barY + barH),
                    barH / 2, barH / 2, paint);
        }
        paint.setColor(Color.rgb(200, 208, 224));
        paint.setTextSize(h * 0.024f);
        c.drawText(status, w / 2f, barY - h * 0.022f, paint);

        postInvalidateDelayed(33);
    }

    private void drawTruck(Canvas c, float cx, float baseY, float width,
                           int color, String name, float t, int phase) {
        float bob = (float) Math.sin(t * 7f + phase * 2.1f) * width * 0.008f;
        float height = width * 0.92f;
        float left = cx - width / 2f;
        float top = baseY - height + bob;
        float r = width * 0.07f;

        // Cab body
        paint.setColor(color);
        c.drawRoundRect(new RectF(left, top, left + width, baseY + bob),
                r, r, paint);
        // Darker lower part / bumper
        paint.setColor(darken(color));
        c.drawRoundRect(new RectF(left, baseY - height * 0.20f + bob,
                left + width, baseY + bob), r, r, paint);
        // Windshield
        paint.setColor(Color.rgb(16, 26, 44));
        c.drawRoundRect(new RectF(left + width * 0.08f, top + height * 0.10f,
                left + width * 0.92f, top + height * 0.42f), r, r, paint);
        paint.setColor(Color.argb(70, 160, 200, 255));
        c.drawRoundRect(new RectF(left + width * 0.12f, top + height * 0.13f,
                left + width * 0.45f, top + height * 0.39f), r, r, paint);
        // Grille
        paint.setColor(Color.rgb(18, 22, 34));
        c.drawRoundRect(new RectF(left + width * 0.24f,
                top + height * 0.52f, left + width * 0.76f,
                top + height * 0.76f), r, r, paint);
        paint.setColor(Color.argb(120, 255, 255, 255));
        for (int i = 0; i < 3; i++) {
            float gy = top + height * (0.58f + i * 0.07f);
            c.drawRect(left + width * 0.28f, gy,
                    left + width * 0.72f, gy + height * 0.018f, paint);
        }
        // Brand name
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setTextSize(width * 0.11f);
        c.drawText(name, cx, top + height * 0.51f, paint);
        paint.setFakeBoldText(false);
        // Mirrors
        paint.setColor(darken(color));
        c.drawRoundRect(new RectF(left - width * 0.07f, top + height * 0.14f,
                left - width * 0.01f, top + height * 0.34f), r / 2, r / 2, paint);
        c.drawRoundRect(new RectF(left + width * 1.01f, top + height * 0.14f,
                left + width * 1.07f, top + height * 0.34f), r / 2, r / 2, paint);
        // Wheels
        paint.setColor(Color.rgb(10, 12, 18));
        c.drawRoundRect(new RectF(left + width * 0.04f, baseY - height * 0.06f + bob,
                left + width * 0.20f, baseY + height * 0.05f + bob), r / 2, r / 2, paint);
        c.drawRoundRect(new RectF(left + width * 0.80f, baseY - height * 0.06f + bob,
                left + width * 0.96f, baseY + height * 0.05f + bob), r / 2, r / 2, paint);

        // Headlights flashing alternately (left/right)
        boolean leftOn = ((int) (t * 2.4f) + phase) % 2 == 0;
        drawLight(c, left + width * 0.14f, top + height * 0.68f,
                width * 0.055f, leftOn);
        drawLight(c, left + width * 0.86f, top + height * 0.68f,
                width * 0.055f, !leftOn);
    }

    private void drawLight(Canvas c, float x, float y, float radius,
                           boolean on) {
        if (on) {
            paint.setColor(Color.argb(90, 255, 230, 150));
            c.drawCircle(x, y, radius * 2.6f, paint);
            paint.setColor(Color.rgb(255, 240, 190));
        } else {
            paint.setColor(Color.rgb(120, 125, 140));
        }
        c.drawCircle(x, y, radius, paint);
    }

    private int darken(int color) {
        return Color.rgb((int) (Color.red(color) * 0.62f),
                (int) (Color.green(color) * 0.62f),
                (int) (Color.blue(color) * 0.62f));
    }
}
