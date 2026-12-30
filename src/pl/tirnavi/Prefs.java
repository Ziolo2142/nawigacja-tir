package pl.tirnavi;

import android.content.Context;
import android.content.SharedPreferences;

/** Vehicle profile and app settings. Defaults = Jakub's rig. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("tir_navi", Context.MODE_PRIVATE);
    }

    static float height(Context c) { return get(c).getFloat("height", 4.0f); }
    static float width(Context c) { return get(c).getFloat("width", 2.55f); }
    static float length(Context c) { return get(c).getFloat("length", 16.5f); }
    static float weight(Context c) { return get(c).getFloat("weight", 40.0f); }
    static float axleLoad(Context c) { return get(c).getFloat("axle_load", 11.5f); }
    static String tomtomKey(Context c) {
        return get(c).getString("tomtom_key", "").trim();
    }
    static void setTomtomKey(Context c, String key) {
        get(c).edit().putString("tomtom_key", key == null ? "" : key.trim()).apply();
    }
    static boolean hasTomtom(Context c) { return !tomtomKey(c).isEmpty(); }

    static boolean hazmat(Context c) { return get(c).getBoolean("hazmat", false); }
    static boolean avoidTolls(Context c) { return get(c).getBoolean("avoid_tolls", false); }
    static int maxSpeed(Context c) { return get(c).getInt("max_speed", 90); }

    static void saveProfile(Context c, float h, float w, float l, float weight,
                            float axle, boolean hazmat, boolean avoidTolls, int maxSpeed) {
        get(c).edit()
                .putFloat("height", h).putFloat("width", w).putFloat("length", l)
                .putFloat("weight", weight).putFloat("axle_load", axle)
                .putBoolean("hazmat", hazmat).putBoolean("avoid_tolls", avoidTolls)
                .putInt("max_speed", maxSpeed)
                .apply();
    }

    static String profileSummary(Context c) {
        return String.format(java.util.Locale.getDefault(),
                "%.2f × %.2f × %.1f m • %.0f t%s",
                height(c), width(c), length(c), weight(c),
                hazmat(c) ? " • ADR" : "");
    }
}
