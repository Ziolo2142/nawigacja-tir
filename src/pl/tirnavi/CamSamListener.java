package pl.tirnavi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

/**
 * Listens for CamSam / CamSam PLUS notifications and forwards camera
 * alerts to the navigation screen (big banner + voice). When the app is
 * in the background it posts its own high-priority notification instead.
 *
 * Requires the user to grant "Notification access" in system settings.
 */
public class CamSamListener extends NotificationListenerService {

    interface AlertCallback {
        void onCamSamAlert(String title, String text);
    }

    static volatile AlertCallback callback;

    private static final String CHANNEL = "camsam_alerts";
    private String lastText = "";
    private long lastAt = 0;

    static boolean isCamSamPackage(String pkg) {
        return pkg != null && (pkg.equals("com.camsam") || pkg.equals("com.camsam.plus"));
    }

    /** True when the user has granted notification access to this app. */
    static boolean accessGranted(Context c) {
        String enabled = android.provider.Settings.Secure.getString(
                c.getContentResolver(), "enabled_notification_listeners");
        return enabled != null && enabled.contains(c.getPackageName());
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (!isCamSamPackage(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        Bundle extras = n.extras;
        String title = charSeq(extras, Notification.EXTRA_TITLE);
        String text = charSeq(extras, Notification.EXTRA_BIG_TEXT);
        if (text.isEmpty()) text = charSeq(extras, Notification.EXTRA_TEXT);
        if (title.isEmpty() && text.isEmpty()) return;

        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        String combined = (title + " " + text).toLowerCase(Locale.ROOT);
        boolean looksLikeAlert = combined.contains("fotoradar")
                || combined.contains("radar") || combined.contains("blitzer")
                || combined.contains("kamera") || combined.contains("camera")
                || combined.contains("kontrola") || combined.contains("km/h")
                || combined.contains("odcinkow") || combined.contains("czerwon");
        // Skip CamSam's persistent "running in background" notification.
        if (ongoing && !looksLikeAlert) return;

        long now = System.currentTimeMillis();
        String key = title + "|" + text;
        if (key.equals(lastText) && now - lastAt < 20000) return;
        lastText = key;
        lastAt = now;

        Prefs.get(this).edit()
                .putString("last_camsam_title", title)
                .putString("last_camsam_text", text)
                .putLong("last_camsam_at", now)
                .apply();

        vibrate();
        AlertCallback cb = callback;
        if (cb != null) {
            cb.onCamSamAlert(title, text);
        } else {
            postOwnNotification(title, text);
        }
    }

    private String charSeq(Bundle extras, String key) {
        if (extras == null) return "";
        CharSequence cs = extras.getCharSequence(key);
        return cs == null ? "" : cs.toString().trim();
    }

    private void vibrate() {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null && v.hasVibrator()) {
            v.vibrate(VibrationEffect.createWaveform(new long[]{0, 250, 120, 250}, -1));
        }
    }

    private void postOwnNotification(String title, String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL, "Alerty CamSam", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Ostrzeżenia o fotoradarach z CamSam");
        nm.createNotificationChannel(channel);

        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 7, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("📷 " + (title.isEmpty() ? "CamSam" : title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(2001, notif);
    }

    @Override
    public void onListenerConnected() {
        // Nothing to do; alerts arrive via onNotificationPosted.
    }
}
