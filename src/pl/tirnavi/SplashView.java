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
    public String version = "";

    private android.graphics.Bitmap photo;

    public SplashView(Context context) {
        super(context);
        setBackgroundColor(Color.rgb(8, 13, 26));
        try (java.io.InputStream in = context.getAssets().open("splash.jpg")) {
            photo = android.graphics.BitmapFactory.decodeStream(in);
        } catch (Exception ignored) { }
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

        if (photo != null) {
            // Photorealistic trucks with a slow zoom-in (driving closer)
            float zoom = 1.04f + Math.min(0.10f, t * 0.035f);
            boolean portrait = h > w;
            float dw, dh, dx, dy;
            paint.setShader(null);
            if (portrait) {
                // Tall phone (e.g. S22 Ultra): blurred dark fill behind,
                // whole photo fitted to width so no truck is cropped.
                float bgScale = Math.max(w / (float) photo.getWidth(),
                        h / (float) photo.getHeight());
                float bw = photo.getWidth() * bgScale;
                float bh = photo.getHeight() * bgScale;
                paint.setAlpha(70);
                c.drawBitmap(photo, null, new RectF((w - bw) / 2f,
                        (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f), paint);
                paint.setAlpha(255);
                dw = w * zoom;
                dh = dw * photo.getHeight() / (float) photo.getWidth();
                dx = (w - dw) / 2f;
                dy = h * 0.30f;
            } else {
                float scale = Math.max(w / (float) photo.getWidth(),
                        h / (float) photo.getHeight()) * zoom;
                dw = photo.getWidth() * scale;
                dh = photo.getHeight() * scale;
                dx = (w - dw) / 2f;
                dy = (h - dh) / 2f;
            }
            c.drawBitmap(photo, null,
                    new RectF(dx, dy, dx + dw, dy + dh), paint);
            // Headlights: dipped beams always on; high beams flash
            // one truck at a time: DAF, then Scania, then MAN.
            float[][][] truckLights = {
                    {{0.216f, 0.666f}, {0.332f, 0.666f}},   // MAN
                    {{0.433f, 0.672f}, {0.564f, 0.672f}},   // DAF
                    {{0.664f, 0.675f}, {0.780f, 0.675f}}};  // Scania
            int[] order = {1, 2, 0}; // DAF -> Scania -> MAN
            float cycle = t % 3.9f;
            int flashing = cycle < 3.3f ? order[(int) (cycle / 1.1f)] : -1;
            float flashPhase = cycle % 1.1f;
            float flashStrength = flashing >= 0
                    ? (float) Math.sin(Math.min(1f, flashPhase / 0.55f) * Math.PI)
                    : 0f;
            for (int truck = 0; truck < 3; truck++) {
                for (int side = 0; side < 2; side++) {
                    float lx = dx + dw * truckLights[truck][side][0];
                    float ly = dy + dh * truckLights[truck][side][1];
                    // Dipped beam glow, always on
                    paint.setColor(Color.argb(46, 255, 238, 190));
                    c.drawCircle(lx, ly, h * 0.030f, paint);
                    paint.setColor(Color.argb(80, 255, 246, 215));
                    c.drawCircle(lx, ly, h * 0.014f, paint);
                    if (truck == flashing && flashStrength > 0.03f) {
                        int a = (int) (150 * flashStrength);
                        paint.setColor(Color.argb(a, 255, 240, 200));
                        c.drawCircle(lx, ly, h * 0.075f, paint);
                        paint.setColor(Color.argb(Math.min(255, a + 70),
                                255, 250, 225));
                        c.drawCircle(lx, ly, h * 0.034f, paint);
                        // Light spill on the wet road below
                        paint.setColor(Color.argb((int) (60 * flashStrength),
                                255, 238, 190));
                        c.drawOval(new RectF(lx - h * 0.05f, ly + h * 0.02f,
                                lx + h * 0.05f, ly + h * 0.16f), paint);
                    }
                }
            }
            // Darken top and bottom for title and progress bar
            paint.setShader(new LinearGradient(0, 0, 0, h * 0.34f,
                    Color.argb(190, 5, 8, 18), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.34f, paint);
            paint.setShader(new LinearGradient(0, h * 0.78f, 0, h,
                    Color.TRANSPARENT, Color.argb(215, 5, 8, 18),
                    Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.78f, w, h, paint);
            paint.setShader(null);
        } else {
            float grow = 1f + 0.05f * (float) Math.sin(t * 1.6f);
            drawTruck(c, w * 0.20f, horizon + h * 0.10f, w * 0.20f * grow,
                    Color.rgb(46, 110, 190), "MAN", t, 0);
            drawTruck(c, w * 0.80f, horizon + h * 0.10f, w * 0.20f * grow,
                    Color.rgb(200, 60, 60), "SCANIA", t, 2);
            drawTruck(c, w * 0.50f, horizon + h * 0.16f, w * 0.30f * grow,
                    Color.rgb(20, 160, 140), "DAF", t, 1);
        }

        // Title
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setTextSize(Math.min(w, h) * 0.085f);
        c.drawText("Kuba Truck", w / 2f, h * 0.16f, paint);
        paint.setFakeBoldText(false);
        paint.setTextSize(Math.min(w, h) * 0.034f);
        paint.setColor(Color.rgb(154, 163, 181));
        c.drawText("Nawigacja TIR • trasy dla zestawów 16,5 m • ruch na żywo",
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
        paint.setColor(Color.rgb(130, 140, 160));
        paint.setTextSize(h * 0.021f);
        c.drawText(version, w / 2f, barY + barH + h * 0.038f, paint);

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
