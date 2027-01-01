package pl.tirnavi;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Nawigacja TIR v0.1 — truck navigation prototype.
 * Map: OpenStreetMap (CARTO dark tiles). Routing: Valhalla truck profile.
 * Speed-camera alerts: forwarded from CamSam notifications.
 */
public class MainActivity extends Activity implements LocationListener {

    private WebView webView;
    private boolean pageLoaded = false;
    private TextView maneuverView;
    private TextView maneuverDistView;
    private TextView camSamBanner;
    private TextView speedView;
    private TextView summaryView;
    private TextView statusView;
    private TextView gpsPill;
    private TextView camSamPill;
    private EditText destEdit;
    private Button followBtn;
    private LinearLayout searchPanel;
    private LinearLayout maneuverCard;
    private TextView maneuverArrowView;
    private TextView maneuverNextView;
    private TextView etaView;
    private TextView speedLimitView;
    private RouteBarView routeBar;
    private final List<Router.Poi> routePois = new ArrayList<>();
    private LinearLayout suggestionsPanel;
    private final Runnable suggestionTask = this::fetchSuggestions;
    private boolean suppressSuggestions = false;
    private LinearLayout topPanel;
    private LinearLayout bottomPanel;
    private LinearLayout pillsRow;
    private View bottomActionsScroll;
    private LinearLayout speedBox;
    private LinearLayout previewPanel;
    private LinearLayout previewCards;
    private List<Router.Route> previewRoutes = new ArrayList<>();
    private int previewSelected = 0;
    private boolean drivingView = true;
    private TextView weatherBanner;
    private TextView cameraBanner;
    private String weatherSummary = "";
    private long lastWeatherCheckAt = 0;
    private final android.os.Handler trafficHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private long lastTrafficWarnAt = 0;
    private boolean trafficFlowOn = true;

    private LocationManager locationManager;
    private Location currentLocation;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Router.Route route;
    private List<Router.Route> routeAlternatives = new ArrayList<>();
    private double[] cumulative; // meters along shape
    private int nearestIndex = 0;
    private Router.Place destination;
    private boolean follow = true;
    private long lastRecalcAt = 0;
    private final Set<String> announced = new HashSet<>();

    // ------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                error.printStackTrace(new java.io.PrintWriter(sw));
                getSharedPreferences("tirnavi", MODE_PRIVATE).edit()
                        .putString("last_crash", sw.toString()).apply();
            } catch (Exception ignored) { }
            if (previous != null) previous.uncaughtException(thread, error);
        });
        String lastCrash = getSharedPreferences("tirnavi", MODE_PRIVATE)
                .getString("last_crash", null);
        if (lastCrash != null) {
            getSharedPreferences("tirnavi", MODE_PRIVATE).edit()
                    .remove("last_crash").apply();
            handler.postDelayed(() -> new AlertDialog.Builder(this)
                    .setTitle("Poprzednia awaria aplikacji")
                    .setMessage(lastCrash.length() > 700
                            ? lastCrash.substring(0, 700) + "\n..." : lastCrash)
                    .setPositiveButton("OK", null).show(), 6500);
        }
        try {
            buildUi();
        } catch (Throwable t) {
            showError(t);
            return;
        }
        hideSystemBars();
        initTts();
        // Notify about a ready update; download only via menu button.
        handler.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) checkForUpdates(false); }, 6500);
        requestPermissionsIfNeeded();
        startLocation();
    }

    /** Fullscreen: hide status and navigation bars (immersive). */
    private void hideSystemBars() {
        try {
            android.view.WindowInsetsController c =
                    getWindow().getInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController
                        .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        CamSamListener.callback = this::onCamSamAlert;
        try { applyResponsiveLayout(); } catch (Throwable ignored) { }
        updateStatus();
    }

    @Override
    protected void onPause() {
        CamSamListener.callback = null;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        trafficHandler.removeCallbacksAndMessages(null);
        if (webView != null) webView.destroy();
        if (locationManager != null) locationManager.removeUpdates(this);
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }

    private void showError(Throwable t) {
        TextView tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(Ui.BG);
        tv.setPadding(dp(20), dp(20), dp(20), dp(20));
        tv.setText("Nawigacja TIR — błąd uruchamiania\n\n"
                + android.util.Log.getStackTraceString(t));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        setContentView(scroll);
    }

    // ------------------------------------------------------------------- UI

    @SuppressLint("SetJavaScriptEnabled")
    private void buildUi() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setUserAgentString(ws.getUserAgentString() + " NawigacjaTIR/0.1");
        webView.addJavascriptInterface(new JsBridge(), "Android");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                applyMapProvider();
                setDrivingView(drivingView, false);
                if (currentLocation != null) pushPosition(currentLocation);
            }
        });
        webView.loadUrl("file:///android_asset/map.html");
        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Top panel: destination search + actions
        LinearLayout top = new LinearLayout(this);
        topPanel = top;
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(12), dp(42), dp(12), 0);

        searchPanel = new LinearLayout(this);
        searchPanel.setOrientation(LinearLayout.VERTICAL);
        top.addView(searchPanel);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setBackground(Ui.roundedStroke(this, Color.argb(242, 21, 25, 35), 24, Ui.STROKE));
        searchRow.setPadding(dp(8), dp(6), dp(6), dp(6));
        searchRow.setElevation(dp(6));

        TextView searchIcon = Ui.text(this, "🔍", 17, Ui.MUTED, false);
        searchIcon.setPadding(dp(10), 0, 0, 0);
        searchRow.addView(searchIcon);

        destEdit = new EditText(this);
        destEdit.setHint("Dokąd? Firma, magazyn, adres, miasto…");
        destEdit.setHintTextColor(Ui.MUTED);
        destEdit.setTextColor(Ui.TEXT);
        destEdit.setTextSize(15);
        destEdit.setSingleLine(true);
        destEdit.setBackgroundColor(Color.TRANSPARENT);
        destEdit.setPadding(dp(10), dp(8), dp(6), dp(8));
        searchRow.addView(destEdit, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button searchBtn = smallButton("Szukaj", true);
        searchBtn.setOnClickListener(v -> searchDestination());
        searchRow.addView(searchBtn);
        searchPanel.addView(searchRow);

        suggestionsPanel = new LinearLayout(this);
        suggestionsPanel.setOrientation(LinearLayout.VERTICAL);
        suggestionsPanel.setBackground(Ui.roundedStroke(this,
                Color.argb(245, 16, 24, 43), 20, Ui.STROKE));
        suggestionsPanel.setPadding(dp(6), dp(6), dp(6), dp(6));
        suggestionsPanel.setElevation(dp(8));
        LinearLayout.LayoutParams sugLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sugLp.topMargin = dp(8);
        suggestionsPanel.setLayoutParams(sugLp);
        suggestionsPanel.setVisibility(View.GONE);
        searchPanel.addView(suggestionsPanel);

        destEdit.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) {
                handler.removeCallbacks(suggestionTask);
                if (t.toString().trim().length() >= 3 && route == null && !suppressSuggestions) {
                    handler.postDelayed(suggestionTask, 650);
                } else {
                    suggestionsPanel.setVisibility(View.GONE);
                }
            }
            @Override public void afterTextChanged(android.text.Editable t) {}
        });

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);

        Button recentBtn = chipButton("🕘  Ostatnie cele");
        recentBtn.setOnClickListener(v -> showRecentDestinations());
        actions.addView(recentBtn);

        android.widget.HorizontalScrollView actionsScroll =
                new android.widget.HorizontalScrollView(this);
        actionsScroll.setHorizontalScrollBarEnabled(false);
        actionsScroll.addView(actions);
        searchPanel.addView(actionsScroll);

        TextView hint = Ui.text(this,
                "💡 Przytrzymaj palec na mapie, aby wskazać cel podróży",
                12, Ui.MUTED, false);
        hint.setBackground(Ui.rounded(this, Color.argb(200, 21, 25, 35), 999));
        hint.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(8);
        hint.setLayoutParams(hintLp);
        searchPanel.addView(hint);

        // Maneuver banner (TomTom/iGO style: big arrow tile + distance)
        maneuverCard = new LinearLayout(this);
        maneuverCard.setOrientation(LinearLayout.HORIZONTAL);
        maneuverCard.setGravity(Gravity.CENTER_VERTICAL);
        maneuverCard.setBackground(Ui.gradient(this, Ui.NAVY, Ui.SURFACE_2, 24));
        maneuverCard.setPadding(dp(10), dp(10), dp(16), dp(10));
        maneuverCard.setElevation(dp(8));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mLp.gravity = Gravity.START;
        mLp.topMargin = dp(4);
        maneuverCard.setLayoutParams(mLp);
        maneuverCard.setVisibility(View.GONE);
        maneuverCard.setId(1002);

        maneuverArrowView = Ui.text(this, "⬆", 36, Color.WHITE, true);
        maneuverArrowView.setGravity(Gravity.CENTER);
        maneuverArrowView.setBackground(Ui.gradient(this, Color.rgb(0, 176, 80),
                Color.rgb(0, 128, 64), 18));
        maneuverArrowView.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(72)));
        maneuverCard.addView(maneuverArrowView);

        LinearLayout maneuverTexts = new LinearLayout(this);
        maneuverTexts.setOrientation(LinearLayout.VERTICAL);
        maneuverTexts.setGravity(Gravity.START);
        maneuverTexts.setPadding(dp(16), 0, dp(16), 0);
        maneuverDistView = Ui.text(this, "", 30, Color.WHITE, true);
        maneuverDistView.setGravity(Gravity.START);
        maneuverTexts.addView(maneuverDistView);
        maneuverView = Ui.text(this, "", 16, Ui.TEXT, true);
        maneuverView.setGravity(Gravity.START);
        maneuverTexts.addView(maneuverView);
        maneuverNextView = Ui.text(this, "", 13, Ui.MUTED, false);
        maneuverNextView.setGravity(Gravity.START);
        maneuverTexts.addView(maneuverNextView);
        maneuverCard.addView(maneuverTexts, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        top.addView(maneuverCard);

        // CamSam alert banner
        camSamBanner = Ui.text(this, "", 17, Color.WHITE, true);
        camSamBanner.setBackground(Ui.gradient(this, Ui.CORAL, Ui.ORANGE, 20));
        camSamBanner.setPadding(dp(16), dp(14), dp(16), dp(14));
        camSamBanner.setElevation(dp(8));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                dp(330), LinearLayout.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(10);
        cLp.gravity = Gravity.END;
        camSamBanner.setLayoutParams(cLp);
        camSamBanner.setVisibility(View.GONE);
        camSamBanner.setOnClickListener(v -> camSamBanner.setVisibility(View.GONE));
        top.addView(camSamBanner);

        // Weather warning banner (snow / ice / freezing rain / strong wind)
        weatherBanner = Ui.text(this, "", 15, Color.WHITE, true);
        weatherBanner.setBackground(Ui.gradient(this, Ui.AMBER, Ui.ORANGE, 20));
        weatherBanner.setPadding(dp(16), dp(12), dp(16), dp(12));
        weatherBanner.setElevation(dp(8));
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wLp.topMargin = dp(10);
        weatherBanner.setLayoutParams(wLp);
        weatherBanner.setVisibility(View.GONE);
        weatherBanner.setOnClickListener(v -> weatherBanner.setVisibility(View.GONE));
        top.addView(weatherBanner);

        cameraBanner = Ui.text(this, "", 17, Color.WHITE, true);
        cameraBanner.setBackground(Ui.gradient(this,
                Color.rgb(17, 24, 39), Color.rgb(55, 65, 81), 20));
        cameraBanner.setPadding(dp(16), dp(14), dp(16), dp(14));
        cameraBanner.setElevation(dp(8));
        LinearLayout.LayoutParams camLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        camLp.topMargin = dp(10);
        cameraBanner.setLayoutParams(camLp);
        cameraBanner.setVisibility(View.GONE);
        cameraBanner.setOnClickListener(v -> cameraBanner.setVisibility(View.GONE));
        top.addView(cameraBanner);

        root.addView(top, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Bottom panel (TomTom style: route bar, speed, limit sign, ETA)
        LinearLayout bottom = new LinearLayout(this);
        bottomPanel = bottom;
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 28));
        bottom.setPadding(dp(18), dp(10), dp(18), dp(14));
        bottom.setElevation(dp(8));


        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        speedBox = new LinearLayout(this);
        speedBox.setOrientation(LinearLayout.VERTICAL);
        speedBox.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable ring =
                new android.graphics.drawable.GradientDrawable();
        ring.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        ring.setColor(Color.argb(190, 8, 13, 26));
        ring.setStroke(dp(3), Ui.GREEN);
        speedBox.setBackground(ring);
        speedBox.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(84)));
        speedView = Ui.text(this, "0", 34, Ui.TEXT, true);
        speedView.setGravity(Gravity.CENTER);
        speedBox.addView(speedView);
        TextView kmh = Ui.text(this, "km/h", 11, Ui.MUTED, false);
        kmh.setGravity(Gravity.CENTER);
        speedBox.addView(kmh);
        row.addView(speedBox);

        // Speed-limit sign (white circle, red border) like in TomTom/iGO
        speedLimitView = Ui.text(this, "–", 22, Color.BLACK, true);
        speedLimitView.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable sign =
                new android.graphics.drawable.GradientDrawable();
        sign.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        sign.setColor(Color.WHITE);
        sign.setStroke(dp(6), Ui.TOMTOM_RED);
        speedLimitView.setBackground(sign);
        LinearLayout.LayoutParams signLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        signLp.leftMargin = dp(12);
        speedLimitView.setLayoutParams(signLp);
        row.addView(speedLimitView);

        LinearLayout summaryCol = new LinearLayout(this);
        summaryCol.setOrientation(LinearLayout.VERTICAL);
        summaryCol.setPadding(dp(16), 0, dp(8), 0);
        etaView = Ui.text(this, "", 24, Color.WHITE, true);
        summaryCol.addView(etaView);
        summaryView = Ui.text(this, "Wpisz cel i naciśnij Szukaj.", 13, Ui.MUTED, false);
        summaryView.setMaxLines(2);
        summaryView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        summaryCol.addView(summaryView);
        row.addView(summaryCol, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button endRouteBtn = smallButton("ZAKOŃCZ", false);
        endRouteBtn.setTextColor(Ui.TOMTOM_RED);
        endRouteBtn.setOnClickListener(v -> endRoute());
        row.addView(endRouteBtn);
        bottom.addView(row);

        LinearLayout pills = new LinearLayout(this);
        pillsRow = pills;
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setPadding(0, dp(10), 0, 0);
        gpsPill = statusPill("GPS");
        camSamPill = statusPill("CamSam");
        pills.addView(gpsPill);
        pills.addView(camSamPill);
        bottom.addView(pills);

        statusView = Ui.text(this, "", 12, Ui.MUTED, false);
        statusView.setPadding(0, dp(8), 0, 0);
        bottom.addView(statusView);

        LinearLayout bottomActions = new LinearLayout(this);
        bottomActions.setOrientation(LinearLayout.HORIZONTAL);
        Button poisBtn = chipButton("⛽🅿  Stacje i parkingi");
        poisBtn.setOnClickListener(v -> showRoutePois());
        bottomActions.addView(poisBtn);
        Button altBtn = chipButton("🔀  Inna trasa");
        altBtn.setOnClickListener(v -> chooseAnotherRoute());
        bottomActions.addView(altBtn);
        Button maneuversBtn = chipButton("☰  Manewry");
        maneuversBtn.setOnClickListener(v -> showManeuvers());
        bottomActions.addView(maneuversBtn);
        Button endBtn = chipButton("✕  Zakończ trasę");
        endBtn.setOnClickListener(v -> endRoute());
        bottomActions.addView(endBtn);
        android.widget.HorizontalScrollView bottomScroll =
                new android.widget.HorizontalScrollView(this);
        bottomActionsScroll = bottomScroll;
        bottomScroll.setHorizontalScrollBarEnabled(false);
        bottomScroll.addView(bottomActions);
        bottom.addView(bottomScroll);

        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        bLp.setMargins(dp(12), 0, dp(12), dp(52));
        root.addView(bottom, bLp);

        // Route bar: thin strip at the very bottom, below the panel
        routeBar = new RouteBarView(this);
        routeBar.setBackgroundColor(Color.argb(235, 10, 22, 48));
        routeBar.setOnClickListener(v -> showRoutePois());
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM);
        root.addView(routeBar, barLp);

        // Side round buttons (iGO style): follow, zoom, menu
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.addView(roundButton("◎", v -> setFollow(!follow)));
        side.addView(roundButton("🧭", v -> setDrivingView(!drivingView, true)));
        side.addView(roundButton("+", v -> zoomMap(1)));
        side.addView(roundButton("−", v -> zoomMap(-1)));
        side.addView(roundButton("🔀", v -> chooseAnotherRoute()));
        side.addView(roundButton("☰", v -> showMainMenu()));
        FrameLayout.LayoutParams sideLp = new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.TOP);
        sideLp.rightMargin = dp(12);
        sideLp.topMargin = dp(70);
        root.addView(side, sideLp);

        // Route preview panel: variant cards over the map + "Jedź"
        previewPanel = new LinearLayout(this);
        previewPanel.setOrientation(LinearLayout.VERTICAL);
        previewPanel.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 28));
        previewPanel.setPadding(dp(16), dp(12), dp(16), dp(14));
        previewPanel.setElevation(dp(10));
        TextView previewTitle = Ui.text(this,
                "🗺️ Podgląd tras — stuknij wariant, potem Jedź", 15, Color.WHITE, true);
        previewPanel.addView(previewTitle);
        previewCards = new LinearLayout(this);
        previewCards.setOrientation(LinearLayout.HORIZONTAL);
        previewCards.setPadding(0, dp(10), 0, dp(4));
        android.widget.HorizontalScrollView previewScroll =
                new android.widget.HorizontalScrollView(this);
        previewScroll.setHorizontalScrollBarEnabled(false);
        previewScroll.addView(previewCards);
        previewPanel.addView(previewScroll);
        LinearLayout previewActions = new LinearLayout(this);
        previewActions.setOrientation(LinearLayout.HORIZONTAL);
        Button goBtn = smallButton("▶  Jedź tą trasą", true);
        goBtn.setOnClickListener(v -> confirmPreviewRoute());
        previewActions.addView(goBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button cancelPreviewBtn = smallButton("Anuluj", false);
        cancelPreviewBtn.setOnClickListener(v -> cancelPreviewRoute());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cancelLp.leftMargin = dp(10);
        previewActions.addView(cancelPreviewBtn, cancelLp);
        previewPanel.addView(previewActions);
        previewPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams previewLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        previewLp.setMargins(dp(12), 0, dp(12), dp(52));
        root.addView(previewPanel, previewLp);

        // Animated splash with loading progress
        SplashView splash = new SplashView(this);
        splash.setElevation(100f);
        try {
            splash.version = "Wersja " + getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        root.addView(splash, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        String[] steps = {"Odpalam silnik...", "Wczytuję mapę...",
                "Łączę z GPS...", "Sprawdzam ruch na żywo...",
                "Gotowe. Szerokiej drogi, Kuba!"};
        // Diesel V8 start sound
        try {
            java.io.File engineFile = new java.io.File(getCacheDir(), "engine.mp3");
            try (java.io.InputStream in = getAssets().open("engine.mp3");
                 java.io.FileOutputStream out =
                         new java.io.FileOutputStream(engineFile)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
            }
            android.media.MediaPlayer engine = new android.media.MediaPlayer();
            engine.setDataSource(engineFile.getAbsolutePath());
            engine.prepare();
            engine.start();
            engine.setOnCompletionListener(android.media.MediaPlayer::release);
        } catch (Exception ignored) { }
        for (int i = 0; i < steps.length; i++) {
            final int idx = i;
            handler.postDelayed(() -> {
                splash.progress = (idx + 1) / (float) steps.length;
                splash.status = steps[idx];
                splash.invalidate();
            }, 950L * i);
        }
        handler.postDelayed(() -> {
            splash.animate().alpha(0f).setDuration(500)
                    .withEndAction(() -> root.removeView(splash)).start();
        }, 950L * steps.length + 500);
        setContentView(root);
        splash.bringToFront();
        applyResponsiveLayout();
        updateStatus();
    }

    private Button smallButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(primary ? Color.WHITE : Ui.TEXT);
        b.setBackground(primary
                ? Ui.gradient(this, Color.rgb(32, 180, 140), Ui.GREEN, 999)
                : Ui.roundedStroke(this, Ui.SURFACE_2, 999, Ui.STROKE));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        b.setMinHeight(dp(44));
        return b;
    }

    private Button chipButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Ui.TEXT);
        b.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.SURFACE, 999));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setSingleLine(true);
        b.setMinHeight(dp(44));
        b.setElevation(dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout();
    }

    /** Compact panels in landscape so the map and maneuver banner stay visible. */
    private void applyResponsiveLayout() {
        if (bottomPanel == null) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean landscape = dm.widthPixels > dm.heightPixels;
        // Slim panel in both orientations: only route bar + speed/ETA.
        if (pillsRow != null) pillsRow.setVisibility(View.GONE);
        if (statusView != null) statusView.setVisibility(View.GONE);
        if (bottomActionsScroll != null) bottomActionsScroll.setVisibility(View.GONE);
        if (routeBar != null) {
            routeBar.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    dp(landscape ? 54 : 58), Gravity.BOTTOM));
        }
        if (speedBox != null) {
            int size = dp(landscape ? 50 : 72);
            speedBox.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        }
        if (speedView != null) speedView.setTextSize(landscape ? 20 : 28);
        if (speedLimitView != null) { int ls = dp(landscape ? 46 : 58); LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ls, ls); llp.leftMargin = dp(10); speedLimitView.setLayoutParams(llp); speedLimitView.setTextSize(landscape ? 18 : 22); }
        if (summaryView != null) summaryView.setTextSize(landscape ? 12 : 13);
        if (etaView != null) etaView.setTextSize(landscape ? 20 : 26);
        if (maneuverArrowView != null) {
            int size = dp(landscape ? 52 : 72);
            maneuverArrowView.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            maneuverArrowView.setTextSize(landscape ? 26 : 36);
        }
        if (maneuverDistView != null) maneuverDistView.setTextSize(landscape ? 22 : 30);
        if (topPanel != null) {
            topPanel.setPadding(dp(12), dp(landscape ? 24 : 42), dp(12), 0);
        }
        if (bottomPanel != null) {
            bottomPanel.setPadding(dp(12), dp(6), dp(12), dp(6));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM);
            lp.setMargins(dp(10), 0, dp(10), dp(landscape ? 56 : 60));
            bottomPanel.setLayoutParams(lp);
        }
    }

    private Button roundButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        b.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 999));
        b.setElevation(dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(46));
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    /** 2D driving view: heading up, close zoom, position low on screen. */
    private void setDrivingView(boolean enabled, boolean announce) {
        drivingView = enabled;
        if (enabled) setFollow(true);
        if (pageLoaded) {
            webView.evaluateJavascript("setDrivingView(" + enabled + ")", null);
            if (enabled && currentLocation != null) pushPosition(currentLocation);
        }
        if (announce) {
            toast(enabled ? "🧭 Widok jazdy 3D zza pleców"
                    : "🗺️ Widok mapy (północ do góry)");
        }
    }

    private void zoomMap(int delta) {
        if (pageLoaded) {
            String js = drivingView ? "zoomDriving(" + delta + ")"
                    : delta > 0 ? "map.zoomIn()" : "map.zoomOut()";
            webView.evaluateJavascript(js, null);
        }
    }


    private static final String UPDATE_URL =
            "https://raw.githubusercontent.com/Ziolo2142/nawigacja-tir"
                    + "/main/version.json";
    private long updateDownloadId = -1;

    /** Check GitHub for a newer version on every launch. */
    private void checkForUpdates(boolean force) {
        if (force) toast("Sprawdzam aktualizacje...");
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(UPDATE_URL).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "NawigacjaTIR");
                if (conn.getResponseCode() != 200) {
                    if (force) runOnUiThread(() -> toast(
                            "Nie udało się sprawdzić aktualizacji"));
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(conn.getInputStream(),
                                java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONObject info = new JSONObject(sb.toString());
                int remoteCode = info.optInt("versionCode", 0);
                String remoteName = info.optString("versionName", "");
                String apkUrl = info.optString("apkUrl", "");
                int currentCode0 = 0;
                try {
                    currentCode0 = (int) getPackageManager()
                            .getPackageInfo(getPackageName(), 0)
                            .getLongVersionCode();
                } catch (Exception ignored) { }
                if (!force && remoteCode > currentCode0 && !apkUrl.isEmpty()) {
                    // Notify only when the APK is actually downloadable.
                    try {
                        java.net.HttpURLConnection head =
                                (java.net.HttpURLConnection)
                                        new java.net.URL(apkUrl).openConnection();
                        head.setRequestMethod("HEAD");
                        head.setInstanceFollowRedirects(true);
                        head.setConnectTimeout(10000);
                        head.setRequestProperty("User-Agent", "KubaTruck");
                        if (head.getResponseCode() == 200) {
                            runOnUiThread(() -> toast("⬆️ Dostępna aktualizacja v"
                                    + remoteName
                                    + " — menu ☰ → Aktualizuj"));
                        }
                    } catch (Exception ignored) { }
                    return;
                }
                runOnUiThread(() -> {
                    int currentCode = 0;
                    try {
                        currentCode = (int) getPackageManager()
                                .getPackageInfo(getPackageName(), 0)
                                .getLongVersionCode();
                    } catch (Exception ignored) { }
                    if (remoteCode > currentCode && !apkUrl.isEmpty()) {
                        toast("⬆️ Pobieram aktualizację v" + remoteName + "...");
                        downloadAndInstallUpdate(apkUrl, remoteName);
                    } else if (force) {
                        toast("Masz najnowszą wersję ✅");
                    }
                });
            } catch (Exception e) {
                if (force) runOnUiThread(() -> toast(
                        "Nie udało się sprawdzić aktualizacji"));
            }
        }).start();
    }

    private final StringBuilder updateLog = new StringBuilder();

    private void showUpdateLog(String title) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(updateLog.toString())
                .setPositiveButton("Udostępnij log", (d, w) -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_TEXT,
                            "Log aktualizacji Kuba Truck:\n" + updateLog);
                    startActivity(Intent.createChooser(share, "Wyślij log"));
                })
                .setNegativeButton("Zamknij", null)
                .show();
    }

    private void downloadAndInstallUpdate(String apkUrl, String versionName) {
        updateLog.setLength(0);
        updateLog.append("Wersja docelowa: ").append(versionName).append("\n");
        updateLog.append("URL: ").append(apkUrl).append("\n");
        toast("Pobieram aktualizację v" + versionName + "...");
        new Thread(() -> {
            try {
                java.io.File out = new java.io.File(getCacheDir(), "update.apk");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(apkUrl).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "KubaTruck");
                int code = conn.getResponseCode();
                updateLog.append("HTTP: ").append(code).append("\n");
                // version.json appears before GitHub finishes building the
                // APK, so retry a 404 for up to ~90 seconds.
                for (int attempt = 0; code == 404 && attempt < 9; attempt++) {
                    conn.disconnect();
                    runOnUiThread(() -> toast(
                            "Nowa wersja jeszcze się przygotowuje, czekam..."));
                    Thread.sleep(10000);
                    conn = (java.net.HttpURLConnection)
                            new java.net.URL(apkUrl).openConnection();
                    conn.setInstanceFollowRedirects(true);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(60000);
                    conn.setRequestProperty("User-Agent", "KubaTruck");
                    code = conn.getResponseCode();
                }
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.FileOutputStream fos =
                             new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[16384];
                    int len;
                    while ((len = in.read(buf)) > 0) fos.write(buf, 0, len);
                }
                updateLog.append("Pobrano bajtów: ")
                        .append(out.length()).append("\n");
                if (out.length() < 50000) {
                    throw new java.io.IOException("plik za mały");
                }
                runOnUiThread(() -> {
                    if (!getPackageManager().canRequestPackageInstalls()) {
                        toast("Zezwól na instalowanie aplikacji z Nawigacji TIR, "
                                + "potem stuknij Aktualizuj jeszcze raz");
                        startActivity(new android.content.Intent(
                                android.provider.Settings
                                        .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse(
                                        "package:" + getPackageName())));
                        return;
                    }
                    android.net.Uri uri = android.net.Uri.parse(
                            "content://pl.tirnavi.apkprovider/update.apk");
                    android.content.Intent install = new android.content.Intent(
                            android.content.Intent.ACTION_VIEW);
                    install.setDataAndType(uri,
                            "application/vnd.android.package-archive");
                    install.addFlags(android.content.Intent
                            .FLAG_GRANT_READ_URI_PERMISSION);
                    install.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    updateLog.append("Otwieram instalator\n");
                    startActivity(install);
                    handler.postDelayed(() -> moveTaskToBack(true), 800);
                });
            } catch (Exception e) {
                updateLog.append("BŁĄD: ").append(e).append("\n");
                runOnUiThread(() -> showUpdateLog(
                        "Pobieranie nie powiodło się"));
            }
        }).start();
    }

    private void showMainMenu() {
        boolean tomtom = Prefs.hasTomtom(this);
        boolean camSamAccess = CamSamListener.accessGranted(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(14), dp(18), dp(18));
        root.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 24));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, "Nawigacja TIR", 22, Color.WHITE, true);
        headerRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        View powerBtn = new View(this) {
            private final android.graphics.Paint pp =
                    new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                float r = Math.min(cx, cy);
                pp.setStyle(android.graphics.Paint.Style.FILL);
                pp.setShader(new android.graphics.LinearGradient(0, 0, 0,
                        getHeight(), Ui.TOMTOM_RED, Ui.CORAL,
                        android.graphics.Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, r, pp);
                pp.setShader(null);
                pp.setStyle(android.graphics.Paint.Style.STROKE);
                pp.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                pp.setColor(Color.WHITE);
                pp.setStrokeWidth(r * 0.16f);
                float arcR = r * 0.52f;
                // Open circle (gap at the top) - power symbol
                c.drawArc(new android.graphics.RectF(cx - arcR, cy - arcR + r * 0.10f,
                        cx + arcR, cy + arcR + r * 0.10f),
                        -55f, 290f, false, pp);
                // Vertical line entering the gap
                c.drawLine(cx, cy - r * 0.62f, cx, cy - r * 0.05f, pp);
            }
        };
        powerBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        powerBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Wyłączyć nawigację?")
                .setMessage("Czy na pewno chcesz wyjść z aplikacji? CamSam w tle też zostanie wyłączony.")
                .setPositiveButton("Tak", (d, w) -> {
                    try {
                        android.app.ActivityManager am =
                                (android.app.ActivityManager)
                                        getSystemService(ACTIVITY_SERVICE);
                        am.killBackgroundProcesses("com.camsam.plus");
                        am.killBackgroundProcesses("com.camsam");
                    } catch (Exception ignored) { }
                    finishAffinity();
                })
                .setNegativeButton("Nie", null)
                .show());
        headerRow.addView(powerBtn);
        root.addView(headerRow);
                                                                                                                                                                                                                                                                                                                                                                                                                TextView subtitle = Ui.text(this, "v5.11 - " + Prefs.profileSummary(this),
                13, Ui.MUTED, false);
        root.addView(subtitle);

        // Status cards: TomTom + CamSam at a glance
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setPadding(0, dp(14), 0, 0);
        statusRow.addView(statusCard(
                tomtom ? "🗺️ TomTom" : "🗺️ OpenStreetMap",
                tomtom ? "✅ Mapy i trasy TomTom\nruch na żywo aktywny"
                        : "⚠️ Brak klucza TomTom\nstuknij, aby dodać",
                tomtom ? Ui.GREEN : Ui.AMBER,
                v -> showTomTomDialog()), weightLp(0));
        statusRow.addView(statusCard(
                "📷 CamSam",
                camSamAccess
                        ? "✅ Alerty będą widoczne\nCamSam musi działać w tle"
                        : "⚠️ Brak dostępu do powiadomień\nstuknij, aby włączyć",
                camSamAccess ? Ui.GREEN : Ui.RED,
                v -> showCamSamDialog()), weightLp(dp(10)));
        root.addView(statusRow);

        TextView camSamNote = Ui.text(this,
                camSamAccess
                        ? "ℹ️ Alerty CamSam pokażą się tutaj jako baner, ale sama "
                                + "aplikacja CamSam musi być uruchomiona i działać w tle."
                        : "ℹ️ Bez dostępu do powiadomień alerty CamSam nie pokażą się "
                                + "w nawigacji. Włącz dostęp i uruchom CamSam w tle.",
                12, Ui.MUTED, false);
        camSamNote.setPadding(0, dp(10), 0, 0);
        root.addView(camSamNote);

        // Action grid (2 columns)
        String[][] actions = {
                {"🔀", "Inna trasa"}, {"⛽🅿", "Stacje i parkingi"},
                {"🚛", "Profil pojazdu"}, {"☰", "Lista manewrów"},
                {"🧭", drivingView ? "Widok mapy" : "Widok jazdy 3D"},
                {"🚦", trafficFlowOn ? "Ruch: włączony" : "Ruch: wyłączony"},
                {"⬆️", "Aktualizuj"}, {"🔑", "Klucz TomTom"},
                {"⭐", "Ulubione miejsca"}, {"🕘", "Ostatnie cele"},
        };
        Runnable[] handlers = {
                this::chooseAnotherRoute, this::showRoutePois,
                this::showProfileDialog, this::showManeuvers,
                () -> setDrivingView(!drivingView, true), () -> {
                    trafficFlowOn = !trafficFlowOn;
                    if (pageLoaded) {
                        webView.evaluateJavascript(
                                "setTrafficFlow(" + trafficFlowOn + ")", null);
                    }
                    toast(trafficFlowOn ? "🚦 Natężenie ruchu włączone"
                            : "🚦 Natężenie ruchu wyłączone");
                },
                () -> checkForUpdates(true), this::showTomTomDialog,
                this::showFavorites, this::showRecentDestinations,
        };
        for (int row = 0; row < actions.length; row += 2) {
            LinearLayout gridRow = new LinearLayout(this);
            gridRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRow.setPadding(0, dp(10), 0, 0);
            for (int col = 0; col < 2 && row + col < actions.length; col++) {
                int idx = row + col;
                gridRow.addView(menuCard(actions[idx][0], actions[idx][1],
                        handlers[idx]), weightLp(col == 0 ? 0 : dp(10)));
            }
            root.addView(gridRow);
        }

        Button endBtn = new Button(this);
        endBtn.setText("✕  Zakończ trasę");
        endBtn.setAllCaps(false);
        endBtn.setTextSize(15);
        endBtn.setTextColor(Color.WHITE);
        boolean hasRoute = route != null;
        endBtn.setEnabled(hasRoute);
        endBtn.setTextColor(hasRoute ? Color.WHITE : Ui.MUTED);
        endBtn.setBackground(hasRoute
                ? Ui.gradient(this, Ui.TOMTOM_RED, Ui.CORAL, 18)
                : Ui.rounded(this, Color.argb(160, 60, 68, 86), 18));
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        endLp.topMargin = dp(14);
        endBtn.setLayoutParams(endLp);
        root.addView(endBtn);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(root);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(scroll)
                .create();
        endBtn.setOnClickListener(v -> {
            dialog.dismiss();
            endRoute();
        });
        // Menu actions close the menu first.
        for (int i = 0; i < root.getChildCount(); i++) {
            // (cards handle their own clicks via menuCard/statusCard wrappers below)
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            try {
                android.view.WindowInsetsController c =
                        dialog.getWindow().getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(android.view.WindowInsetsController
                            .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } catch (Throwable ignored) { }
        }
        hideSystemBars();
        menuDialog = dialog;
    }

    private AlertDialog menuDialog;

    private LinearLayout.LayoutParams weightLp(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private View statusCard(String title, String body, int accent,
                            View.OnClickListener listener) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundedStroke(this,
                Color.argb(160, 8, 13, 26), 18, accent));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.addView(Ui.text(this, title, 16, Color.WHITE, true));
        TextView bodyView = Ui.text(this, body, 12, Ui.MUTED, false);
        bodyView.setPadding(0, dp(4), 0, 0);
        card.addView(bodyView);
        card.setOnClickListener(v -> {
            if (menuDialog != null) menuDialog.dismiss();
            listener.onClick(v);
        });
        return card;
    }

    private View menuCard(String icon, String label, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.SURFACE, 18));
        card.setPadding(dp(10), dp(16), dp(10), dp(16));
        card.setElevation(dp(4));
        TextView iconView = Ui.text(this, icon, 26, Color.WHITE, true);
        iconView.setGravity(Gravity.CENTER);
        card.addView(iconView);
        TextView labelView = Ui.text(this, label, 14, Ui.TEXT, true);
        labelView.setGravity(Gravity.CENTER);
        labelView.setPadding(0, dp(6), 0, 0);
        card.addView(labelView);
        card.setOnClickListener(v -> {
            if (menuDialog != null) menuDialog.dismiss();
            action.run();
        });
        return card;
    }


    /**
     * Weather warnings along the route (Open-Meteo, no key needed):
     * snow, freezing rain/drizzle, ice risk near 0 C with precipitation,
     * strong wind gusts. Samples points along the route at the expected
     * arrival hour for each point.
     */
    private void checkRouteWeather(Router.Route r, boolean announce) {
        if (r == null || r.shape == null || r.shape.size() < 2) return;
        long now = System.currentTimeMillis();
        if (now - lastWeatherCheckAt < 10 * 60 * 1000 && !weatherSummary.isEmpty()) {
            showWeatherBanner();
            return;
        }
        lastWeatherCheckAt = now;
        final List<double[]> shape = r.shape;
        final double totalKm = r.lengthKm;
        final long travelSec = (long) r.timeSec;
        new Thread(() -> {
            try {
                int samples = 7;
                StringBuilder lats = new StringBuilder();
                StringBuilder lons = new StringBuilder();
                double[] fracs = new double[samples];
                for (int i = 0; i < samples; i++) {
                    double frac = (double) i / (samples - 1);
                    fracs[i] = frac;
                    double[] pt = shape.get((int) (frac * (shape.size() - 1)));
                    if (i > 0) { lats.append(','); lons.append(','); }
                    lats.append(String.format(Locale.US, "%.4f", pt[0]));
                    lons.append(String.format(Locale.US, "%.4f", pt[1]));
                }
                String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lats
                        + "&longitude=" + lons
                        + "&hourly=temperature_2m,precipitation,snowfall,"
                        + "weather_code,wind_gusts_10m"
                        + "&forecast_days=3&timezone=Europe%2FBerlin";
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                StringBuilder body = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(conn.getInputStream(),
                                java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) body.append(line);
                }
                JSONArray places = new JSONArray(body.toString());
                java.util.Calendar cal = java.util.Calendar.getInstance();
                int nowHour = cal.get(java.util.Calendar.HOUR_OF_DAY);
                List<String> warnings = new ArrayList<>();
                for (int i = 0; i < places.length() && i < samples; i++) {
                    JSONObject hourly = places.getJSONObject(i).getJSONObject("hourly");
                    JSONArray temps = hourly.getJSONArray("temperature_2m");
                    JSONArray precs = hourly.getJSONArray("precipitation");
                    JSONArray snows = hourly.getJSONArray("snowfall");
                    JSONArray codes = hourly.getJSONArray("weather_code");
                    JSONArray gusts = hourly.getJSONArray("wind_gusts_10m");
                    long etaSec = (long) (travelSec * fracs[i]);
                    int idx = nowHour + (int) (etaSec / 3600);
                    if (idx >= temps.length()) idx = temps.length() - 1;
                    double temp = temps.optDouble(idx, 99);
                    double prec = precs.optDouble(idx, 0);
                    double snow = snows.optDouble(idx, 0);
                    int code = codes.optInt(idx, 0);
                    double gust = gusts.optDouble(idx, 0);
                    int km = (int) Math.round(totalKm * fracs[i]);
                    String where = i == 0 ? "w okolicy startu"
                            : i == samples - 1 ? "przy celu"
                            : "ok. " + km + " km trasy";
                    if (code == 56 || code == 57 || code == 66 || code == 67) {
                        warnings.add("marznący deszcz " + where);
                    } else if (snow > 0.1 || code == 71 || code == 73 || code == 75
                            || code == 77 || code == 85 || code == 86) {
                        warnings.add("opady śniegu " + where
                                + " (" + String.format(Locale.US, "%.0f", temp) + " C)");
                    } else if (temp <= 1.0 && prec > 0.05) {
                        warnings.add("ryzyko gołoledzi " + where
                                + " (" + String.format(Locale.US, "%.0f", temp) + " C)");
                    } else if (temp <= -2.0) {
                        warnings.add("silny mróz " + where
                                + " (" + String.format(Locale.US, "%.0f", temp) + " C)");
                    }
                    if (gust >= 70) {
                        warnings.add("silny wiatr " + where + " (porywy "
                                + Math.round(gust) + " km/h)");
                    }
                    if (code == 95 || code == 96 || code == 99) {
                        warnings.add("burza " + where);
                    }
                }
                // dedupe keeping order, max 3
                List<String> uniq = new ArrayList<>();
                for (String w : warnings) {
                    String kind = w.split(" ")[0] + w.split(" ")[1];
                    boolean seen = false;
                    for (String u : uniq) {
                        if (u.startsWith(w.split(" ")[0])) { seen = true; break; }
                    }
                    if (!seen) uniq.add(w);
                    if (uniq.size() >= 3) break;
                }
                final String summary = uniq.isEmpty() ? ""
                        : String.join("; ", uniq);
                runOnUiThread(() -> {
                    weatherSummary = summary;
                    showWeatherBanner();
                    if (announce && !summary.isEmpty()) {
                        speak("Uwaga, trudne warunki na trasie: " + summary);
                    }
                });
            } catch (Exception ignored) {
                // weather is best-effort; never block navigation
            }
        }).start();
    }

    private void showWeatherBanner() {
        if (weatherBanner == null) return;
        if (weatherSummary == null || weatherSummary.isEmpty()) {
            weatherBanner.setVisibility(View.GONE);
            return;
        }
        weatherBanner.setText("🌨️ Pogoda na trasie: " + weatherSummary
                + "  (stuknij, aby ukryć)");
        weatherBanner.setVisibility(View.VISIBLE);
    }

    /** Fetch fuel stations + parkings along the route and put them on the route bar. */
    private void fetchRoutePois() {
        routePois.clear();
        updateRouteBar();
        if (route == null) return;
        Router.poisAlongRoute(this, route.shape, new Router.PoisCallback() {
            @Override public void onPois(List<Router.Poi> pois) {
                runOnUiThread(() -> {
                    if (route == null || cumulative == null) return;
                    for (Router.Poi poi : pois) {
                        int best = 0;
                        double bestDist = Double.MAX_VALUE;
                        for (int i = 0; i < route.shape.size(); i++) {
                            double d = distanceMeters(route.shape.get(i),
                                    new double[]{poi.lat, poi.lon});
                            if (d < bestDist) { bestDist = d; best = i; }
                        }
                        poi.alongMeters = cumulative[best];
                        if (bestDist < 4000) routePois.add(poi);
                    }
                    routePois.sort((a, b) -> Double.compare(a.alongMeters, b.alongMeters));
                    updateRouteBar();
                    if (!routePois.isEmpty()) {
                        toast("Na pasku trasy: " + routePois.size()
                                + " stacji i parkingów ⛽🅿");
                    }
                });
            }
            @Override public void onError(String message) {
                // Route bar simply stays without POI markers.
            }
        });
    }

    private void updateRouteBar() {
        if (routeBar == null) return;
        if (route == null || cumulative == null || cumulative.length == 0) {
            routeBar.setRoute(false, 0f, null);
            return;
        }
        double total = cumulative[cumulative.length - 1];
        double done = cumulative[Math.min(nearestIndex, cumulative.length - 1)];
        List<RouteBarView.Marker> markers = new ArrayList<>();
        float lastFraction = -1f;
        for (Router.Poi poi : routePois) {
            float fraction = total > 0 ? (float) (poi.alongMeters / total) : 0f;
            // Thin clustered markers so they don't overlap on the bar;
            // the full list stays available after tapping the bar.
            if (fraction - lastFraction < 0.07f || markers.size() >= 12) continue;
            lastFraction = fraction;
            RouteBarView.Marker m = new RouteBarView.Marker();
            m.fraction = fraction;
            m.fuel = poi.fuel;
            m.passed = poi.alongMeters < done;
            m.kmAhead = (int) Math.round(
                    Math.max(0, poi.alongMeters - done) / 1000.0);
            markers.add(m);
        }
        List<float[]> trafficSegs = new ArrayList<>();
        if (total > 0) {
            for (int[] sec : route.trafficSections) {
                int a = Math.max(0, Math.min(sec[0], cumulative.length - 1));
                int b = Math.max(0, Math.min(sec[1], cumulative.length - 1));
                trafficSegs.add(new float[]{
                        (float) (cumulative[a] / total),
                        (float) (cumulative[b] / total), sec[2]});
            }
        }
        routeBar.setRoute(true, total > 0 ? (float) (done / total) : 0f,
                markers, trafficSegs);
    }

    /** List of fuel stations / parkings ahead, tap to navigate there. */
    private void showRoutePois() {
        if (route == null) {
            toast("Najpierw wyznacz trasę — parkingi i stacje pokażą się na pasku trasy");
            return;
        }
        double done = cumulative != null
                ? cumulative[Math.min(nearestIndex, cumulative.length - 1)] : 0;
        List<Router.Poi> ahead = new ArrayList<>();
        for (Router.Poi poi : routePois) {
            if (poi.alongMeters >= done - 500) ahead.add(poi);
        }
        if (ahead.isEmpty()) {
            toast(Prefs.hasTomtom(this)
                    ? "Szukam stacji i parkingów wzdłuż trasy… spróbuj za chwilę"
                    : "Stacje i parkingi na trasie wymagają klucza TomTom (przycisk 🔑)");
            if (Prefs.hasTomtom(this)) fetchRoutePois();
            return;
        }
        String[] labels = new String[ahead.size()];
        for (int i = 0; i < ahead.size(); i++) {
            Router.Poi poi = ahead.get(i);
            labels[i] = (poi.fuel ? "⛽ " : "🅿 ") + poi.name
                    + "\nza " + formatDistance(Math.max(0, poi.alongMeters - done))
                    + (poi.detourSec > 60
                            ? "  •  zjazd +" + Math.round(poi.detourSec / 60.0) + " min"
                            : "  •  przy trasie");
        }
        new AlertDialog.Builder(this)
                .setTitle("⛽🅿 Stacje i parkingi na trasie")
                .setItems(labels, (d, which) -> {
                    Router.Poi poi = ahead.get(which);
                    new AlertDialog.Builder(this)
                            .setTitle((poi.fuel ? "⛽ " : "🅿 ") + poi.name)
                            .setMessage("Wyznaczyć trasę do tego miejsca? "
                                    + "Zastąpi to obecny cel podróży.")
                            .setPositiveButton("Jedź tam", (dd, w) -> {
                                destination = new Router.Place(poi.name, poi.lat, poi.lon);
                                destEdit.setText(shortName(poi.name));
                                showDestinationMarker(destination);
                                calculateRoute();
                            })
                            .setNegativeButton("Anuluj", null)
                            .show();
                })
                .setNegativeButton("Zamknij", null)
                .show();
    }

    private TextView statusPill(String label) {
        TextView pill = Ui.text(this, "● " + label, 12, Ui.MUTED, true);
        pill.setBackground(Ui.rounded(this, Color.argb(120, 11, 14, 20), 999));
        pill.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        pill.setLayoutParams(lp);
        return pill;
    }

    private void updateStatus() {
        if (statusView == null) return;
        boolean gps = currentLocation != null;
        boolean camSamAccess = CamSamListener.accessGranted(this);
        if (gpsPill != null) {
            gpsPill.setText(gps ? "● GPS OK" : "● GPS: czekam");
            gpsPill.setTextColor(gps ? Ui.GREEN : Ui.RED);
        }
        if (camSamPill != null) {
            camSamPill.setText(camSamAccess ? "● CamSam OK" : "● CamSam: włącz dostęp");
            camSamPill.setTextColor(camSamAccess ? Ui.GREEN : Ui.RED);
        }
        statusView.setText((Prefs.hasTomtom(this)
                        ? "🗺️ Mapy i trasy: TomTom (ruch na żywo)"
                        : "🗺️ Mapy i trasy: OpenStreetMap (dodaj klucz TomTom)")
                + "\nProfil: " + Prefs.profileSummary(this)
                + "  •  max " + Prefs.maxSpeed(this) + " km/h"
                + (Prefs.avoidTolls(this) ? "  •  bez płatnych" : ""));
    }

    // --------------------------------------------------------------- search

    private void searchDestination() {
        String query = destEdit.getText().toString().trim();
        if (query.isEmpty()) {
            toast("Wpisz cel podróży — adres albo nazwę firmy");
            return;
        }
        suggestionsPanel.setVisibility(View.GONE);
        toast("Szukam: " + query);
        double biasLat = currentLocation != null ? currentLocation.getLatitude() : 0;
        double biasLon = currentLocation != null ? currentLocation.getLongitude() : 0;
        Router.searchPlaces(this, query, biasLat, biasLon, new Router.PlacesCallback() {
            @Override public void onPlaces(List<Router.Place> places) {
                runOnUiThread(() -> {
                    if (places.isEmpty()) {
                        toast("Nic nie znaleziono. Spróbuj nazwy firmy z miastem, "
                                + "np. \"Amazon Poznań\"");
                        return;
                    }
                    String[] names = new String[places.size()];
                    for (int i = 0; i < places.size(); i++) {
                        names[i] = placeLabel(places.get(i));
                    }
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Wybierz cel")
                            .setItems(names, (d, which) -> selectPlace(places.get(which)))
                            .show();
                });
            }
            @Override public void onError(String message) {
                runOnUiThread(() -> toast(message));
            }
        });
    }

    private String placeLabel(Router.Place place) {
        StringBuilder sb = new StringBuilder(place.isPoi ? "🏢 " : "📍 ");
        sb.append(place.name);
        if (place.category != null && !place.category.isEmpty()) {
            sb.append("\n").append(place.category);
        }
        if (place.distanceM > 0) {
            sb.append(place.category != null && !place.category.isEmpty() ? "  •  " : "\n");
            sb.append("ok. ").append(formatDistance(place.distanceM)).append(" stąd");
        }
        return sb.toString();
    }


    /** Last 10 destinations, newest first, no duplicates. */
    private void saveRecentDestination(Router.Place place) {
        try {
            android.content.SharedPreferences prefs =
                    getSharedPreferences("tirnavi", MODE_PRIVATE);
            org.json.JSONArray old = new org.json.JSONArray(
                    prefs.getString("recent_destinations", "[]"));
            org.json.JSONArray out = new org.json.JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("name", place.name);
            entry.put("lat", place.lat);
            entry.put("lon", place.lon);
            out.put(entry);
            for (int i = 0; i < old.length() && out.length() < 10; i++) {
                JSONObject o = old.optJSONObject(i);
                if (o == null) continue;
                if (Math.abs(o.optDouble("lat") - place.lat) < 0.0005
                        && Math.abs(o.optDouble("lon") - place.lon) < 0.0005) {
                    continue;
                }
                out.put(o);
            }
            prefs.edit().putString("recent_destinations", out.toString()).apply();
        } catch (Exception ignored) { }
    }


    private void addFavorite(Router.Place place) {
        try {
            android.content.SharedPreferences prefs =
                    getSharedPreferences("tirnavi", MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(
                    prefs.getString("favorites", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (Math.abs(o.optDouble("lat") - place.lat) < 0.0005
                        && Math.abs(o.optDouble("lon") - place.lon) < 0.0005) {
                    toast("⭐ To miejsce jest już w ulubionych");
                    return;
                }
            }
            JSONObject o = new JSONObject();
            o.put("name", place.name);
            o.put("lat", place.lat);
            o.put("lon", place.lon);
            arr.put(o);
            prefs.edit().putString("favorites", arr.toString()).apply();
            toast("⭐ Dodano do ulubionych: " + shortName(place.name));
        } catch (Exception ignored) { }
    }

    private void showFavorites() {
        try {
            android.content.SharedPreferences prefs =
                    getSharedPreferences("tirnavi", MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(
                    prefs.getString("favorites", "[]"));
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(18), dp(16), dp(18), dp(14));
            root.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 24));
            root.addView(Ui.text(this, "⭐  Ulubione miejsca",
                    20, Color.WHITE, true));
            TextView sub = Ui.text(this, arr.length() == 0
                    ? "Brak ulubionych. Dodaj gwiazdką przy ostatnim celu."
                    : "Stuknij miejsce, aby wyznaczyć trasę. "
                            + "Przytrzymaj, aby usunąć.",
                    13, Ui.MUTED, false);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(4);
            subLp.bottomMargin = dp(12);
            root.addView(sub, subLp);
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            AlertDialog[] holder = new AlertDialog[1];
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Router.Place place = new Router.Place(o.optString("name"),
                        o.optDouble("lat"), o.optDouble("lon"));
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(14), dp(12), dp(14), dp(12));
                card.setBackground(Ui.rounded(this,
                        Color.argb(235, 27, 34, 52), 16));
                card.addView(Ui.text(this, String.valueOf(i + 1),
                        18, Ui.AMBER, true));
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, 0, 0);
                TextView name = Ui.text(this, shortName(place.name),
                        16, Color.WHITE, true);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(name);
                String rest = place.name.contains(",")
                        ? place.name.substring(place.name.indexOf(',') + 1).trim()
                        : "";
                if (!rest.isEmpty()) {
                    TextView addr = Ui.text(this, rest, 12, Ui.MUTED, false);
                    addr.setMaxLines(1);
                    addr.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    texts.addView(addr);
                }
                card.addView(texts, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(Ui.text(this, "›", 24, Ui.MUTED, true));
                card.setOnClickListener(v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    selectPlace(place);
                });
                final int index = i;
                card.setOnLongClickListener(v -> {
                    try {
                        org.json.JSONArray cur = new org.json.JSONArray(
                                prefs.getString("favorites", "[]"));
                        cur.remove(index);
                        prefs.edit().putString("favorites",
                                cur.toString()).apply();
                        toast("Usunięto z ulubionych");
                        if (holder[0] != null) holder[0].dismiss();
                        showFavorites();
                    } catch (Exception ignored) { }
                    return true;
                });
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                cardLp.bottomMargin = dp(10);
                list.addView(card, cardLp);
            }
            scroll.addView(list);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(380)));
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setView(root).create();
            holder[0] = dialog;
            dialog.show();
            hideSystemBars();
        } catch (Exception ignored) { }
    }

    private void showRecentDestinations() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    getSharedPreferences("tirnavi", MODE_PRIVATE)
                            .getString("recent_destinations", "[]"));
            if (arr.length() == 0) {
                toast("Brak ostatnich celów podróży");
                return;
            }
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(18), dp(16), dp(18), dp(14));
            root.setBackground(Ui.gradient(this, Ui.SURFACE_2, Ui.NAVY, 24));
            TextView title = Ui.text(this, "🕘  Ostatnie cele podróży",
                    20, Color.WHITE, true);
            root.addView(title);
            TextView sub = Ui.text(this,
                    "Stuknij cel, aby wyznaczyć trasę", 13, Ui.MUTED, false);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(4);
            subLp.bottomMargin = dp(12);
            root.addView(sub, subLp);

            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            AlertDialog[] dialogHolder = new AlertDialog[1];
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Router.Place place = new Router.Place(o.optString("name"),
                        o.optDouble("lat"), o.optDouble("lon"));
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(14), dp(12), dp(14), dp(12));
                card.setBackground(Ui.rounded(this,
                        Color.argb(235, 27, 34, 52), 16));
                TextView icon = Ui.text(this, "🏁", 20, Color.WHITE, false);
                card.addView(icon);
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, 0, 0);
                TextView name = Ui.text(this, shortName(place.name),
                        16, Color.WHITE, true);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(name);
                String rest = place.name.contains(",")
                        ? place.name.substring(place.name.indexOf(',') + 1).trim()
                        : "";
                if (!rest.isEmpty()) {
                    TextView addr = Ui.text(this, rest, 12, Ui.MUTED, false);
                    addr.setMaxLines(1);
                    addr.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    texts.addView(addr);
                }
                card.addView(texts, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView star = Ui.text(this, "⭐", 20, Color.WHITE, false);
                star.setPadding(dp(8), dp(4), dp(8), dp(4));
                star.setOnClickListener(v -> addFavorite(place));
                card.addView(star);
                TextView arrow = Ui.text(this, "›", 24, Ui.MUTED, true);
                card.addView(arrow);
                card.setOnClickListener(v -> {
                    if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                    selectPlace(place);
                });
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                cardLp.bottomMargin = dp(10);
                list.addView(card, cardLp);
            }
            scroll.addView(list);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(380)));
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setView(root).create();
            dialogHolder[0] = dialog;
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(
                                Color.TRANSPARENT));
            }
            dialog.show();
            hideSystemBars();
        } catch (Exception e) {
            toast("Brak ostatnich celów podróży");
        }
    }

    private void selectPlace(Router.Place place) {
        destination = place;
        saveRecentDestination(place);
        handler.removeCallbacks(suggestionTask);
        suggestionsPanel.setVisibility(View.GONE);
        suppressSuggestions = true;
        destEdit.setText(shortName(place.name));
        suppressSuggestions = false;
        showDestinationMarker(place);
        calculateRoute();
    }

    /** Google-like live suggestions while typing a company/address. */
    private void fetchSuggestions() {
        String query = destEdit.getText().toString().trim();
        if (query.length() < 3 || route != null) return;
        double biasLat = currentLocation != null ? currentLocation.getLatitude() : 0;
        double biasLon = currentLocation != null ? currentLocation.getLongitude() : 0;
        Router.searchPlaces(this, query, biasLat, biasLon, new Router.PlacesCallback() {
            @Override public void onPlaces(List<Router.Place> places) {
                runOnUiThread(() -> {
                    if (!query.equals(destEdit.getText().toString().trim())
                            || places.isEmpty()) {
                        suggestionsPanel.setVisibility(View.GONE);
                        return;
                    }
                    suggestionsPanel.removeAllViews();
                    int count = Math.min(6, places.size());
                    for (int i = 0; i < count; i++) {
                        Router.Place place = places.get(i);
                        TextView row = Ui.text(MainActivity.this,
                                placeLabel(place), 14, Ui.TEXT, false);
                        row.setPadding(dp(14), dp(10), dp(14), dp(10));
                        row.setBackground(Ui.rounded(MainActivity.this,
                                Color.argb(40, 255, 255, 255), 14));
                        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        rowLp.topMargin = dp(4);
                        row.setLayoutParams(rowLp);
                        row.setOnClickListener(v -> selectPlace(place));
                        suggestionsPanel.addView(row);
                    }
                    suggestionsPanel.setVisibility(View.VISIBLE);
                });
            }
            @Override public void onError(String message) {
                runOnUiThread(() -> suggestionsPanel.setVisibility(View.GONE));
            }
        });
    }

    private String shortName(String name) {
        String[] parts = name.split(",");
        return parts.length > 1 ? parts[0] + "," + parts[1] : name;
    }

    private void calculateRoute() {
        calculateRoute(0);
    }

    /**
     * @param mode 0 = show route preview (fastest + alternatives),
     *             1 = preview forced by "Inna trasa" while driving,
     *             2 = silent recalculation (off route), fastest only.
     */
    private void calculateRoute(int mode) {
        if (destination == null) return;
        if (currentLocation == null) {
            toast("Czekam na sygnał GPS…");
            return;
        }
        summaryView.setText("Wyznaczam trasę dla zestawu "
                + Prefs.profileSummary(this) + "…");
        Router.route(this,
                currentLocation.getLatitude(), currentLocation.getLongitude(),
                destination.lat, destination.lon,
                new Router.RouteCallback() {
                    @Override public void onRoutes(List<Router.Route> routes) {
                        runOnUiThread(() -> {
                            routeAlternatives = routes;
                            if (routes.size() > 1 && mode != 2) {
                                showRoutePreview(routes);
                            } else {
                                onRouteReady(routes.get(0));
                                if (mode == 1) {
                                    toast("Brak innej sensownej trasy — "
                                            + "to jedyny wariant dla Twojego zestawu");
                                }
                            }
                        });
                    }
                    @Override public void onError(String message) {
                        runOnUiThread(() -> {
                            summaryView.setText(message);
                            speak("Nie udało się wyznaczyć trasy.");
                        });
                    }
                });
    }

    private String routeVariantLabel(Router.Route r, int index, Router.Route main) {
        String eta = new SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new Date(System.currentTimeMillis() + (long) r.timeSec * 1000));
        StringBuilder sb = new StringBuilder();
        sb.append(index == 0 ? "⭐ Główna" : "🔀 Wariant " + (index + 1));
        if (r == route) sb.append(" (obecna)");
        sb.append("\n").append(formatDuration(r.timeSec))
                .append("  •  ").append(formatKm(r.lengthKm))
                .append("  •  dojazd ").append(eta);
        if (r.trafficDelaySec >= 120) {
            sb.append("\n🚦 opóźnienie +")
                    .append(Math.round(r.trafficDelaySec / 60)).append(" min");
        } else {
            sb.append("\n✅ bez większych opóźnień");
        }
        if (index > 0 && main != null) {
            long diffMin = Math.round((r.timeSec - main.timeSec) / 60.0);
            if (diffMin > 0) sb.append("  •  o ").append(diffMin).append(" min dłużej");
            else if (diffMin < 0) sb.append("  •  o ").append(-diffMin).append(" min szybciej");
        }
        sb.append(breakNote(r.timeSec));
        sb.append(banNote(r.timeSec));
        if (r.hasToll) sb.append("\n💶 odcinki płatne");
        return sb.toString();
    }

    /** Map preview: fastest route highlighted, alternatives dashed grey. */
    private void showRoutePreview(List<Router.Route> routes) {
        setDrivingView(false, false);
        previewRoutes = routes;
        previewSelected = 0;
        maneuverCard.setVisibility(View.GONE);
        searchPanel.setVisibility(View.GONE);
        bottomPanel.setVisibility(View.GONE);
        previewPanel.setVisibility(View.VISIBLE);
        if (destination != null) showDestinationMarker(destination);
        refreshPreviewCards();
        drawPreviewOnMap();
        Router.Route main = routes.get(0);
        if (main.trafficDelaySec >= 300) {
            speak("Uwaga, główna trasa ma opóźnienia. "
                    + "Wybierz wariant trasy na podglądzie.");
        }
    }

    private void refreshPreviewCards() {
        previewCards.removeAllViews();
        for (int i = 0; i < previewRoutes.size(); i++) {
            final int index = i;
            Router.Route r = previewRoutes.get(i);
            Button card = new Button(this);
            card.setAllCaps(false);
            card.setTextSize(13);
            card.setTextColor(Color.WHITE);
            card.setText(routeVariantLabel(r, i, previewRoutes.get(0)));
            card.setBackground(index == previewSelected
                    ? Ui.gradient(this, Ui.ACCENT, Color.rgb(13, 71, 161), 18)
                    : Ui.roundedStroke(this, Ui.SURFACE_2, 18, Ui.STROKE));
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(230), LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(10);
            card.setLayoutParams(lp);
            card.setOnClickListener(v -> {
                previewSelected = index;
                refreshPreviewCards();
                drawPreviewOnMap();
            });
            previewCards.addView(card);
        }
    }

    private void drawPreviewOnMap() {
        if (!pageLoaded) return;
        StringBuilder sb = new StringBuilder("drawPreviewRoutes(")
                .append(previewSelected).append(",[");
        for (Router.Route r : previewRoutes) {
            sb.append("[");
            int step = Math.max(1, r.shape.size() / 800);
            for (int i = 0; i < r.shape.size(); i += step) {
                double[] pt = r.shape.get(i);
                sb.append(String.format(Locale.US, "[%f,%f],", pt[0], pt[1]));
            }
            double[] last = r.shape.get(r.shape.size() - 1);
            sb.append(String.format(Locale.US, "[%f,%f]],", last[0], last[1]));
        }
        sb.append("])");
        webView.evaluateJavascript(sb.toString(), null);
        if (!previewRoutes.isEmpty()) {
            drawTrafficOnMap(previewRoutes.get(
                    Math.min(previewSelected, previewRoutes.size() - 1)));
        }
    }

    /** Colored traffic segments over the route line on the map. */
    private void drawTrafficOnMap(Router.Route r) {
        if (!pageLoaded || r == null) return;
        StringBuilder sb = new StringBuilder("drawTraffic([");
        for (int[] sec : r.trafficSections) {
            int a = Math.max(0, Math.min(sec[0], r.shape.size() - 1));
            int b = Math.max(a, Math.min(sec[1], r.shape.size() - 1));
            sb.append("{level:").append(sec[2]).append(",coords:[");
            int step = Math.max(1, (b - a) / 200);
            for (int i = a; i <= b; i += step) {
                double[] pt = r.shape.get(i);
                sb.append(String.format(Locale.US, "[%f,%f],", pt[0], pt[1]));
            }
            double[] last = r.shape.get(b);
            sb.append(String.format(Locale.US, "[%f,%f]]},", last[0], last[1]));
        }
        sb.append("])");
        webView.evaluateJavascript(sb.toString(), null);
    }

    private boolean hasClosureAhead(Router.Route r) {
        for (int[] sec : r.trafficSections) {
            if (sec[2] == 5 && sec[1] >= nearestIndex) return true;
        }
        return false;
    }

    private void warnTrafficAndOfferDetour(String message) {
        long now = System.currentTimeMillis();
        if (now - lastTrafficWarnAt < 10 * 60 * 1000) return;
        lastTrafficWarnAt = now;
        speak(message);
        new AlertDialog.Builder(this)
                .setTitle("⚠️ Utrudnienia na trasie")
                .setMessage(message + "\n\nWyznaczyć objazd?")
                .setPositiveButton("🔀 Pokaż objazd",
                        (d, w) -> chooseAnotherRoute())
                .setNegativeButton("Jedź dalej", null)
                .show();
    }

    /** Re-check traffic every 5 minutes while navigating. */
    private final Runnable trafficMonitor = new Runnable() {
        @Override public void run() {
            if (route == null || destination == null
                    || currentLocation == null) return;
            final double oldDelay = route.trafficDelaySec;
            Router.route(MainActivity.this,
                    currentLocation.getLatitude(), currentLocation.getLongitude(),
                    destination.lat, destination.lon, new Router.RouteCallback() {
                        @Override public void onRoutes(List<Router.Route> routes) {
                            runOnUiThread(() -> {
                                if (route == null || routes.isEmpty()) return;
                                Router.Route fresh = routes.get(0);
                                if (hasClosureAhead(fresh)) {
                                    warnTrafficAndOfferDetour(
                                            "Uwaga! Na trasie jest zamknięty odcinek drogi.");
                                } else if (fresh.trafficDelaySec - oldDelay >= 600) {
                                    warnTrafficAndOfferDetour(
                                            "Uwaga! Opóźnienia na trasie wzrosły o około "
                                                    + Math.round((fresh.trafficDelaySec
                                                            - oldDelay) / 60.0)
                                                    + " minut.");
                                }
                            });
                        }
                        @Override public void onError(String message) { }
                    });
            trafficHandler.postDelayed(this, 5 * 60 * 1000);
        }
    };

    private void confirmPreviewRoute() {
        if (previewRoutes.isEmpty()) return;
        int idx = Math.max(0, Math.min(previewSelected,
                previewRoutes.size() - 1));
        Router.Route chosen = previewRoutes.get(idx);
        previewPanel.setVisibility(View.GONE);
        bottomPanel.setVisibility(View.VISIBLE);
        if (pageLoaded) webView.evaluateJavascript("clearPreview()", null);
        onRouteReady(chosen);
    }

    private void cancelPreviewRoute() {
        previewPanel.setVisibility(View.GONE);
        bottomPanel.setVisibility(View.VISIBLE);
        if (pageLoaded) webView.evaluateJavascript("clearPreview()", null);
        if (route != null) {
            maneuverCard.setVisibility(View.VISIBLE);
            drawRouteOnMap();
        } else {
            searchPanel.setVisibility(View.VISIBLE);
        }
    }

    /** Driver asks for another route while driving. */
    private void chooseAnotherRoute() {
        if (destination == null) {
            toast("Najpierw wyznacz trasę");
            return;
        }
        toast("Szukam innych wariantów trasy…");
        calculateRoute(1);
    }

    private void onRouteReady(Router.Route r) {
        route = r;
        nearestIndex = 0;
        announced.clear();
        cumulative = new double[r.shape.size()];
        double acc = 0;
        for (int i = 1; i < r.shape.size(); i++) {
            acc += distanceMeters(r.shape.get(i - 1), r.shape.get(i));
            cumulative[i] = acc;
        }
        drawRouteOnMap();
        if (destination != null) showDestinationMarker(destination);
        setFollow(true);
        maneuverCard.setVisibility(View.VISIBLE);
        searchPanel.setVisibility(View.GONE);
        updateSummary();
        fetchRoutePois();
        checkRouteWeather(route, true);
        drawTrafficOnMap(route);
        cameraAnnounced.clear();
        projectCamerasOnRoute();
        for (int i = 0; i < route.shape.size();
             i += Math.max(1, route.shape.size() / 16)) {
            double[] pt = route.shape.get(i);
            fetchSpeedCameras(pt[0], pt[1], 12000);
            fetchBannedRoads(pt[0], pt[1]);
        }
        trafficHandler.removeCallbacks(trafficMonitor);
        trafficHandler.postDelayed(trafficMonitor, 5 * 60 * 1000);
        setDrivingView(true, false);
        if (hasClosureAhead(route)) {
            warnTrafficAndOfferDetour(
                    "Uwaga! Na wyznaczonej trasie jest zamknięty odcinek drogi.");
        }
        updateManeuverBanner();
        String msg = "Trasa wyznaczona: " + formatKm(r.lengthKm)
                + ", około " + formatDuration(r.timeSec) + ".";
        speak(msg);
        toast(msg);
    }

    private void endRoute() {
        trafficHandler.removeCallbacks(trafficMonitor);
        setDrivingView(false, false);
        route = null;
        routeAlternatives = new ArrayList<>();
        destination = null;
        destEdit.setText("");
        maneuverCard.setVisibility(View.GONE);
        searchPanel.setVisibility(View.VISIBLE);
        etaView.setText("");
        speedLimitView.setText("–");
        routePois.clear();
        updateRouteBar();
        summaryView.setText("Wpisz cel i naciśnij Szukaj.");
        if (pageLoaded) webView.evaluateJavascript("clearRoute()", null);
    }

    private void showManeuvers() {
        if (route == null) {
            toast("Najpierw wyznacz trasę");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Router.Maneuver m : route.maneuvers) {
            sb.append("• ").append(m.instruction);
            if (m.lengthKm > 0.05) {
                sb.append("  (").append(formatKm(m.lengthKm)).append(")");
            }
            sb.append("\n\n");
        }
        TextView tv = new TextView(this);
        tv.setText(sb.toString());
        tv.setPadding(dp(20), dp(16), dp(20), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Manewry na trasie")
                .setView(scroll)
                .setPositiveButton("Zamknij", null)
                .show();
    }

    // -------------------------------------------------------------- profile

    private void showProfileDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText height = numberField(form, "Wysokość [m]", Prefs.height(this));
        EditText width = numberField(form, "Szerokość [m]", Prefs.width(this));
        EditText length = numberField(form, "Długość zestawu [m]", Prefs.length(this));
        EditText weight = numberField(form, "Masa całkowita [t]", Prefs.weight(this));
        EditText axle = numberField(form, "Nacisk na oś [t]", Prefs.axleLoad(this));
        EditText maxSpeed = numberField(form, "Prędkość maksymalna [km/h]",
                Prefs.maxSpeed(this));

        CheckBox hazmat = new CheckBox(this);
        hazmat.setText("ADR (materiały niebezpieczne)");
        hazmat.setChecked(Prefs.hazmat(this));
        form.addView(hazmat);

        CheckBox avoidTolls = new CheckBox(this);
        avoidTolls.setText("Unikaj dróg płatnych");
        avoidTolls.setChecked(Prefs.avoidTolls(this));
        form.addView(avoidTolls);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);

        new AlertDialog.Builder(this)
                .setTitle("🚛 Profil pojazdu")
                .setView(scroll)
                .setPositiveButton("Zapisz", (d, w) -> {
                    Prefs.saveProfile(this,
                            parseFloat(height, 4.0f), parseFloat(width, 2.55f),
                            parseFloat(length, 16.5f), parseFloat(weight, 40f),
                            parseFloat(axle, 11.5f), hazmat.isChecked(),
                            avoidTolls.isChecked(),
                            (int) parseFloat(maxSpeed, 90f));
                    Button profileBtn = findViewById(1001);
                    if (profileBtn != null) {
                        }
                    updateStatus();
                    toast("Profil zapisany: " + Prefs.profileSummary(this));
                    if (destination != null) calculateRoute();
                })
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private EditText numberField(LinearLayout parent, String label, float value) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setPadding(0, dp(10), 0, dp(2));
        parent.addView(tv);
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setText(String.format(Locale.US, "%s",
                value == Math.floor(value) ? String.valueOf((int) value)
                        : String.valueOf(value)));
        et.setSingleLine(true);
        parent.addView(et);
        return et;
    }

    private float parseFloat(EditText et, float fallback) {
        try {
            return Float.parseFloat(et.getText().toString().replace(',', '.'));
        } catch (Exception e) {
            return fallback;
        }
    }

    // --------------------------------------------------------------- CamSam

    private void showCamSamDialog() {
        boolean granted = CamSamListener.accessGranted(this);
        String lastTitle = Prefs.get(this).getString("last_camsam_title", "");
        String lastText = Prefs.get(this).getString("last_camsam_text", "");
        String message = (granted
                ? "✅ Dostęp do powiadomień jest włączony. Alerty z CamSam będą "
                        + "pokazywać się jako duży baner na mapie z komunikatem głosowym."
                : "❌ Brak dostępu do powiadomień.\n\nAby alerty CamSam pokazywały się "
                        + "w nawigacji, włącz dostęp dla aplikacji Nawigacja TIR "
                        + "w ustawieniach systemowych (przycisk poniżej).")
                + "\n\nJeśli okienko CamSam wyświetla się nad nawigacją: "
                + "w CamSam otwórz Ustawienia → Widżet i wyłącz "
                + "„Tryb widżetu” / „Uruchamiaj w trybie widżetu”, "
                + "a włącz tryb ukryty / priorytetowy tryb w tle. "
                + "Alerty pokaże wtedy nasza nawigacja."
                + (lastText.isEmpty() ? ""
                        : "\n\nOstatni alert: " + lastTitle + " " + lastText);

        new AlertDialog.Builder(this)
                .setTitle("📷 Alerty CamSam")
                .setMessage(message)
                .setPositiveButton(granted ? "Ustawienia dostępu" : "Włącz dostęp",
                        (d, w) -> {
                            try {
                                startActivity(new Intent(
                                        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                            } catch (RuntimeException e) {
                                toast("Otwórz: Ustawienia → Powiadomienia → Dostęp do powiadomień");
                            }
                        })
                .setNeutralButton("▶ Uruchom CamSam w tle", (d, w) -> launchCamSamInBackground())
                .setNegativeButton("Zamknij", null)
                .show();
    }

    /** Starts CamSam, then brings the navigation back to the front. */
    private void launchCamSamInBackground() {
        String[] packages = {"com.camsam.plus", "com.camsam"};
        for (String pkg : packages) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                toast("Uruchamiam CamSam w tle...");
                startActivity(launch);
                handler.postDelayed(() -> {
                    Intent back = new Intent(this, MainActivity.class);
                    back.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(back);
                    toast("CamSam działa w tle ✅");
                }, 3500);
                return;
            }
        }
        toast("Nie znaleziono aplikacji CamSam");
    }

    private void openCamSam() {
        String[] packages = {"com.camsam.plus", "com.camsam"};
        for (String pkg : packages) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                startActivity(launch);
                return;
            }
        }
        toast("Nie znaleziono aplikacji CamSam na telefonie");
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.camsam.plus")));
        } catch (RuntimeException ignored) {}
    }

    private void onCamSamAlert(String title, String text) {
        runOnUiThread(() -> {
            String shown = "📷 " + (title.isEmpty() ? "CamSam" : title)
                    + (text.isEmpty() ? "" : "\n" + text);
            camSamBanner.setText(shown);
            camSamBanner.setVisibility(View.VISIBLE);
            handler.removeCallbacksAndMessages("camsam");
            handler.postDelayed(() -> camSamBanner.setVisibility(View.GONE), 15000);
            beep();
            speak("Uwaga, CamSam. " + title + ". " + text);
            updateStatus();
        });
    }

    private void beep() {
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_ALARM, 90);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 350);
            handler.postDelayed(tone::release, 600);
        } catch (RuntimeException ignored) {}
    }

    // -------------------------------------------------------------- location

    private void requestPermissionsIfNeeded() {
        List<String> perms = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!perms.isEmpty()) requestPermissions(perms.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        startLocation();
    }

    private void startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            updateStatus();
            return;
        }
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (locationManager == null) return;
        locationManager.removeUpdates(this);
        try {
            Location last = locationManager.getLastKnownLocation(
                    LocationManager.GPS_PROVIDER);
            if (last == null) {
                last = locationManager.getLastKnownLocation(
                        LocationManager.NETWORK_PROVIDER);
            }
            if (last != null) onLocationChanged(last);
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 500, 0, this);
            locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 5000, 20, this);
        } catch (SecurityException | IllegalArgumentException ignored) {}
    }

    private long lastNearbyFetchAt = 0;
    private long offRouteSince = 0;

    private long lastGpsAt = 0;

    @Override
    public void onLocationChanged(Location location) {
        boolean isGps = LocationManager.GPS_PROVIDER
                .equals(location.getProvider());
        if (isGps) lastGpsAt = System.currentTimeMillis();
        else if (System.currentTimeMillis() - lastGpsAt < 10000) return;
        if (location.hasAccuracy() && location.getAccuracy() > 60
                && currentLocation != null) return;
        currentLocation = location;
        pushPosition(location);
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastNearbyFetchAt > 45000) {
            lastNearbyFetchAt = nowMs;
            fetchHeightLimits(location.getLatitude(),
                    location.getLongitude(), 3500);
            fetchSpeedCameras(location.getLatitude(),
                    location.getLongitude(), 12000);
            fetchBannedRoads(location.getLatitude(),
                    location.getLongitude());
        }
        int kmh = location.hasSpeed() ? Math.round(location.getSpeed() * 3.6f) : 0;
        speedView.setText(String.valueOf(kmh));
        speedView.setTextColor(kmh > Prefs.maxSpeed(this) ? Ui.RED : Ui.TEXT);
        updateStatus();
        if (route != null) updateProgress(location);
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

    private void updateProgress(Location location) {
        if (route.shape.isEmpty()) return;
        int from = Math.max(0, nearestIndex - 30);
        int to = Math.min(route.shape.size() - 1, nearestIndex + 800);
        int best = nearestIndex;
        double bestDist = Double.MAX_VALUE;
        for (int i = from; i <= to; i++) {
            double d = distanceMeters(location.getLatitude(), location.getLongitude(),
                    route.shape.get(i)[0], route.shape.get(i)[1]);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        nearestIndex = best;
        checkCameraWarnings();

        // Off route -> recalculate only on sustained deviation, so a
        // shortcut or parallel road does not flip the route back and forth.
        long now = System.currentTimeMillis();
        if (bestDist > 150) {
            if (offRouteSince == 0) offRouteSince = now;
        } else {
            offRouteSince = 0;
        }
        if (offRouteSince > 0 && now - offRouteSince > 8000
                && destination != null && now - lastRecalcAt > 60000) {
            lastRecalcAt = now;
            offRouteSince = 0;
            speak("Przeliczam trasę.");
            calculateRoute(2);
            return;
        }
        updateSummary();
        updateManeuverBanner();
        announceIfNeeded();
    }

    private Router.Maneuver nextManeuver() {
        if (route == null) return null;
        for (Router.Maneuver m : route.maneuvers) {
            if (m.beginIndex > nearestIndex + 2) return m;
        }
        return null;
    }

    private double distanceToManeuver(Router.Maneuver m) {
        if (m == null || cumulative == null) return -1;
        int idx = Math.min(m.beginIndex, cumulative.length - 1);
        return Math.max(0, cumulative[idx] - cumulative[nearestIndex]);
    }

    private void updateManeuverBanner() {
        Router.Maneuver next = nextManeuver();
        if (next == null) {
            maneuverArrowView.setText("🏁");
            maneuverDistView.setText("Cel");
            maneuverView.setText(destination != null
                    ? shortName(destination.name) : "Koniec trasy");
            maneuverNextView.setText("");
            return;
        }
        maneuverArrowView.setText(arrowFor(next.type));
        maneuverDistView.setText(formatDistance(distanceToManeuver(next)));
        maneuverView.setText(next.instruction);
        Router.Maneuver after = null;
        boolean seen = false;
        if (route != null) {
            for (Router.Maneuver m : route.maneuvers) {
                if (seen && m.beginIndex > next.beginIndex + 2) { after = m; break; }
                if (m == next) seen = true;
            }
        }
        maneuverNextView.setText(after != null
                ? "Potem: " + arrowFor(after.type) + " " + after.instruction : "");
    }

    private void announceIfNeeded() {
        Router.Maneuver next = nextManeuver();
        if (next == null) return;
        double dist = distanceToManeuver(next);
        int[] thresholds = {1000, 500, 200, 60};
        for (int t : thresholds) {
            String key = next.beginIndex + ":" + t;
            if (dist <= t && dist > t - 120 && !announced.contains(key)) {
                announced.add(key);
                String prefix = t >= 1000 ? "Za kilometr. "
                        : t >= 500 ? "Za pięćset metrów. "
                        : t >= 200 ? "Za dwieście metrów. " : "";
                speak(prefix + next.verbal);
            }
        }
    }

    private void updateSummary() {
        if (route == null) return;
        double totalM = cumulative != null && cumulative.length > 0
                ? cumulative[cumulative.length - 1] : route.lengthKm * 1000;
        double doneM = cumulative != null ? cumulative[nearestIndex] : 0;
        double remainingM = Math.max(0, totalM - doneM);
        double remainingSec = totalM > 0
                ? route.timeSec * (remainingM / totalM) : route.timeSec;
        double totalSec = remainingSec + requiredBreaks(remainingSec) * 45 * 60;
        String eta = new SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new Date(System.currentTimeMillis() + (long) totalSec * 1000));
        etaView.setText(eta);
        updateRouteBar();
        updateSpeedLimitSign();
        String notes = ((route.trafficDelaySec >= 120
                        ? "🚦 +" + Math.round(route.trafficDelaySec / 60) + " min" : "")
                + breakNote(remainingSec) + banNote(remainingSec)
                + (route.hasToll ? "\n💶 Odcinki płatne" : ""))
                .replace("\n", "  •  ").trim();
        summaryView.setText("🏁 " + formatDistance(remainingM)
                + "  •  " + formatDuration(remainingSec)
                + (destination != null ? "  •  " + shortName(destination.name) : "")
                + (notes.isEmpty() ? "" : "\n" + notes));
    }

    private void updateSpeedLimitSign() {
        int limit = 0;
        if (route != null) {
            for (int[] sec : route.speedLimits) {
                if (nearestIndex >= sec[0] && nearestIndex <= sec[1]) {
                    limit = sec[2];
                    break;
                }
            }
        }
        speedLimitView.setText(limit > 0 ? String.valueOf(limit) : "–");
    }

    private String arrowFor(int type) {
        // Valhalla maneuver types: 9/10 slight, 11/12 turn, 13/14 sharp,
        // 15/16 U-turn, 17/18 ramp, 19/20 exit, 26 roundabout, 4/5/6 destination
        switch (type) {
            case 9: case 11: case 13: case 15: case 17: case 19: return "⬅";
            case 10: case 12: case 14: case 16: case 18: case 20: return "➡";
            case 26: case 27: return "🔄";
            case 4: case 5: case 6: return "🏁";
            default: return "⬆";
        }
    }

    // ------------------------------------------------------------------- map

    private void pushPosition(Location location) {
        if (!pageLoaded) return;
        float bearing = location.hasBearing() ? location.getBearing() : -1;
        double lat = location.getLatitude();
        double lon = location.getLongitude();
        // Snap the cursor onto the route line when close to it, so GPS
        // noise does not put the truck beside the road.
        if (route != null && route.shape.size() > 1) {
            int from = Math.max(0, nearestIndex - 20);
            int to = Math.min(route.shape.size() - 2, nearestIndex + 400);
            double bestDist = Double.MAX_VALUE;
            double bestLat = lat, bestLon = lon;
            for (int i = from; i <= to; i++) {
                double[] a = route.shape.get(i);
                double[] b = route.shape.get(i + 1);
                double[] proj = projectOnSegment(lat, lon, a, b);
                double d = distanceMeters(lat, lon, proj[0], proj[1]);
                if (d < bestDist) {
                    bestDist = d; bestLat = proj[0]; bestLon = proj[1];
                }
            }
            if (bestDist < 60) { lat = bestLat; lon = bestLon; }
        }
        webView.evaluateJavascript(String.format(Locale.US,
                "setPosition(%f,%f,%f)", lat, lon, bearing), null);
    }

    private double[] projectOnSegment(double lat, double lon,
                                      double[] a, double[] b) {
        double kx = Math.cos(Math.toRadians(lat));
        double ax = a[1] * kx, ay = a[0];
        double bx = b[1] * kx, by = b[0];
        double px = lon * kx, py = lat;
        double dx = bx - ax, dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0
                : Math.max(0, Math.min(1,
                        ((px - ax) * dx + (py - ay) * dy) / len2));
        return new double[]{ay + t * dy, (ax + t * dx) / kx};
    }

    private void drawRouteOnMap() {
        if (!pageLoaded || route == null) return;
        StringBuilder sb = new StringBuilder("drawRoute([");
        int step = Math.max(1, route.shape.size() / 3000);
        for (int i = 0; i < route.shape.size(); i += step) {
            double[] p = route.shape.get(i);
            sb.append(String.format(Locale.US, "[%f,%f],", p[0], p[1]));
        }
        double[] last = route.shape.get(route.shape.size() - 1);
        sb.append(String.format(Locale.US, "[%f,%f]])", last[0], last[1]));
        webView.evaluateJavascript(sb.toString(), null);
    }

    private void setFollow(boolean value) {
        follow = value;
        if (followBtn != null) followBtn.setText(value ? "◎  Śledź" : "◎  Wolna");
        if (pageLoaded) {
            webView.evaluateJavascript("setFollow(" + value + ")", null);
            if (value && currentLocation != null) pushPosition(currentLocation);
        }
    }

    private void applyMapProvider() {
        if (!pageLoaded) return;
        if (Prefs.hasTomtom(this)) {
            String key = Prefs.tomtomKey(this).replace("'", "");
            webView.evaluateJavascript("setTomTomTiles('" + key + "')", null);
        } else {
            webView.evaluateJavascript("setOsmTiles()", null);
        }
    }

    private void showTomTomDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);

        TextView info = Ui.text(this,
                Prefs.hasTomtom(this)
                        ? "TomTom jest aktywny: ciemne mapy TomTom, trasy dla "
                                + "ciężarówki z ruchem na żywo i wyszukiwanie TomTom.\n\n"
                                + "Klucz możesz podmienić albo usunąć (wtedy wrócą "
                                + "mapy OpenStreetMap)."
                        : "Wklej swój klucz API TomTom (z konta dewelopera "
                                + "my.tomtom.com → API & SDK Keys → My first API key).\n\n"
                                + "Po zapisaniu mapa, trasy TIR z ruchem na żywo "
                                + "i wyszukiwanie przełączą się na TomTom. "
                                + "Klucz zostaje tylko na Twoim telefonie.",
                14, Ui.MUTED, false);
        form.addView(info);

        EditText keyEdit = new EditText(this);
        keyEdit.setHint("Klucz API TomTom");
        keyEdit.setText(Prefs.tomtomKey(this));
        keyEdit.setSingleLine(true);
        keyEdit.setTextColor(Ui.TEXT);
        keyEdit.setHintTextColor(Ui.MUTED);
        form.addView(keyEdit);

        new AlertDialog.Builder(this)
                .setTitle("🔑 TomTom — mapy i trasy")
                .setView(form)
                .setPositiveButton("Zapisz", (d, w) -> {
                    String key = keyEdit.getText().toString().trim();
                    if (!key.isEmpty() && (key.contains("…") || key.contains("...")
                            || key.length() < 24)) {
                        toast("To wygląda na zamaskowaną kopię klucza (z kropkami). "
                                + "Stuknij krótko w klucz na stronie TomTom, "
                                + "żeby skopiować cały, i wklej jeszcze raz.");
                        return;
                    }
                    Prefs.setTomtomKey(this, key);
                    applyMapProvider();
                    updateStatus();
                    if (Prefs.hasTomtom(this)) {
                        toast("Sprawdzam klucz TomTom…");
                        Router.testTomTomKey(this, (ok, message) ->
                                runOnUiThread(() -> toast(ok
                                        ? "TomTom włączony 🗺️ " + message
                                        : message + " — mapa wraca do OpenStreetMap")));
                    } else {
                        toast("Klucz usunięty — mapy OpenStreetMap");
                    }
                })
                .setNeutralButton("Załóż konto", (d, w) -> startActivity(
                        new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://my.tomtom.com"))))
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private void showDestinationMarker(Router.Place place) {
        if (!pageLoaded) return;
        String label = shortName(place.name).replace("'", "\\'");
        webView.evaluateJavascript(String.format(Locale.US,
                "setDestinationMarker(%f,%f,'%s')", place.lat, place.lon, label), null);
    }

    /** Long-press on the map: pin the destination and offer routing to it. */
    private void onMapLongPressed(double lat, double lon) {
        Router.reverse(this, lat, lon, new Router.ReverseCallback() {
            @Override public void onPlace(Router.Place place) {
                runOnUiThread(() -> {
                    showDestinationMarker(place);
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("📍 Cel podróży")
                            .setMessage(place.name)
                            .setPositiveButton("🚛 Wyznacz trasę", (d, w) -> {
                                destination = place;
                                destEdit.setText(shortName(place.name));
                                calculateRoute();
                            })
                            .setNegativeButton("Anuluj", (d, w) -> {
                                if (destination != null && route != null) {
                                    showDestinationMarker(destination);
                                } else if (pageLoaded) {
                                    webView.evaluateJavascript(
                                            "clearDestinationMarker()", null);
                                }
                            })
                            .show();
                });
            }
            @Override public void onError(String message) {
                runOnUiThread(() -> toast(message));
            }
        });
    }


    private final java.util.Set<String> heightFetchCells =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private final List<String> heightMarkerJs =
            java.util.Collections.synchronizedList(new ArrayList<>());

    /**
     * Low viaducts / height limits from OpenStreetMap (maxheight tag)
     * near the given point. Red = below vehicle height, amber = tight.
     */
    private void fetchHeightLimits(double lat, double lon, int radiusM) {
        String cell = String.format(Locale.US, "%.2f,%.2f", lat, lon);
        if (!heightFetchCells.add(cell)) return;
        final float vehicleH = Prefs.height(this);
        new Thread(() -> {
            try {
                String query = "[out:json][timeout:25];("
                        + "way[\"maxheight\"](around:" + radiusM + ","
                        + lat + "," + lon + ");"
                        + "node[\"maxheight\"](around:" + radiusM + ","
                        + lat + "," + lon + ");"
                        + "way[\"maxheight:physical\"](around:" + radiusM + ","
                        + lat + "," + lon + ");"
                        + ");out center 200 tags;";
                String body = null;
                String[] endpoints = {
                        "https://overpass-api.de/api/interpreter",
                        "https://overpass.kumi.systems/api/interpreter"};
                for (String endpoint : endpoints) {
                    try {
                        java.net.HttpURLConnection conn =
                                (java.net.HttpURLConnection)
                                        new java.net.URL(endpoint).openConnection();
                        conn.setRequestMethod("POST");
                        conn.setConnectTimeout(10000);
                        conn.setReadTimeout(30000);
                        conn.setRequestProperty("User-Agent",
                                "NawigacjaTIR/1.5 (Android truck navigation)");
                        conn.setRequestProperty("Content-Type",
                                "application/x-www-form-urlencoded");
                        conn.setDoOutput(true);
                        String data = "data=" + java.net.URLEncoder.encode(
                                query, "UTF-8");
                        try (java.io.OutputStream os = conn.getOutputStream()) {
                            os.write(data.getBytes(
                                    java.nio.charset.StandardCharsets.UTF_8));
                        }
                        if (conn.getResponseCode() != 200) continue;
                        StringBuilder sb = new StringBuilder();
                        try (java.io.BufferedReader br =
                                     new java.io.BufferedReader(
                                             new java.io.InputStreamReader(
                                                     conn.getInputStream(),
                                                     java.nio.charset
                                                             .StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = br.readLine()) != null) sb.append(line);
                        }
                        body = sb.toString();
                        break;
                    } catch (Exception ignored) { }
                }
                if (body == null) return;
                JSONArray elements = new JSONObject(body)
                        .optJSONArray("elements");
                if (elements == null) return;
                List<String> found = new ArrayList<>();
                for (int i = 0; i < elements.length(); i++) {
                    JSONObject el = elements.getJSONObject(i);
                    JSONObject tags = el.optJSONObject("tags");
                    if (tags == null) continue;
                    String raw = tags.optString("maxheight",
                            tags.optString("maxheight:physical", ""));
                    double h = parseMaxHeight(raw);
                    if (h <= 0 || h > vehicleH + 0.25) continue;
                    double elat = el.optDouble("lat", Double.NaN);
                    double elon = el.optDouble("lon", Double.NaN);
                    JSONObject center = el.optJSONObject("center");
                    if (center != null) {
                        elat = center.optDouble("lat", elat);
                        elon = center.optDouble("lon", elon);
                    }
                    if (Double.isNaN(elat) || Double.isNaN(elon)) continue;
                    int level = h < vehicleH ? 2 : 1;
                    String label = String.format(Locale.US, "%.2f m", h)
                            .replace('.', ',');
                    found.add(String.format(Locale.US,
                            "{lat:%f,lon:%f,level:%d,label:'%s'}",
                            elat, elon, level, label));
                }
                if (found.isEmpty()) {
                    heightMarkerJs.clear();
                    runOnUiThread(() -> {
                        if (pageLoaded) webView.evaluateJavascript(
                                "drawHeightLimits([])", null);
                    });
                    return;
                }
                heightMarkerJs.clear();
                heightMarkerJs.addAll(found);
                runOnUiThread(() -> {
                    if (!pageLoaded) return;
                    String js = "drawHeightLimits(["
                            + String.join(",", heightMarkerJs) + "])";
                    webView.evaluateJavascript(js, null);
                });
            } catch (Exception ignored) {
                // best effort only
            }
        }).start();
    }

    private double parseMaxHeight(String raw) {
        if (raw == null) return -1;
        String v = raw.trim().toLowerCase(Locale.US)
                .replace(',', '.').replace("m", "").trim();
        if (v.equals("none") || v.equals("default") || v.isEmpty()) return -1;
        try {
            if (v.contains("'")) { // feet/inches like 13'6"
                String[] parts = v.replace("\"", "").split("'");
                double feet = Double.parseDouble(parts[0].trim());
                double inches = parts.length > 1
                        ? Double.parseDouble(parts[1].trim()) : 0;
                return (feet * 12 + inches) * 0.0254;
            }
            return Double.parseDouble(v);
        } catch (Exception e) {
            return -1;
        }
    }


    private final java.util.Set<String> cameraFetchCells =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private final List<String> cameraMarkerJs =
            java.util.Collections.synchronizedList(new ArrayList<>());
    /** Speed cameras: [lat, lon, maxspeed, alongRouteMeters or -1]. */
    private final List<double[]> speedCameras =
            java.util.Collections.synchronizedList(new ArrayList<>());

    private final Set<String> bannedFetchCells = new HashSet<>();

    /** Roads banned for trucks >3.5t (OSM hgv=no / maxweight), purple. */
    private void fetchBannedRoads(double lat, double lon) {
        String cell = String.format(Locale.US, "%.2f,%.2f", lat, lon);
        if (!bannedFetchCells.add(cell)) return;
        new Thread(() -> {
            try {
                String query = "[out:json][timeout:25];("
                        + "way[\"hgv\"=\"no\"](around:8000,"
                        + lat + "," + lon + ");"
                        + "way[\"maxweight\"][\"maxweight\"!~\"^(1[0-9]|2[0-9]|3[0-9]|[4-9][0-9])\"](around:8000,"
                        + lat + "," + lon + ");"
                        + ");out geom 400;";
                String body = overpassQuery(query);
                if (body == null) return;
                JSONArray elements = new JSONObject(body)
                        .optJSONArray("elements");
                if (elements == null) return;
                JSONArray ways = new JSONArray();
                for (int i = 0; i < elements.length(); i++) {
                    JSONArray geom = elements.getJSONObject(i)
                            .optJSONArray("geometry");
                    if (geom == null || geom.length() < 2) continue;
                    JSONArray coords = new JSONArray();
                    for (int j = 0; j < geom.length(); j++) {
                        JSONObject g = geom.getJSONObject(j);
                        JSONArray pt = new JSONArray();
                        pt.put(g.optDouble("lat"));
                        pt.put(g.optDouble("lon"));
                        coords.put(pt);
                    }
                    ways.put(coords);
                }
                final String js = "drawBannedRoads(" + ways + ")";
                runOnUiThread(() -> { if (pageLoaded) webView.evaluateJavascript(js, null); });
            } catch (Exception ignored) { }
        }).start();
    }

    private final Set<String> cameraAnnounced = new HashSet<>();

    /** Speed cameras from OpenStreetMap (highway=speed_camera). */
    private void fetchSpeedCameras(double lat, double lon, int radiusM) {
        String cell = String.format(Locale.US, "%.2f,%.2f", lat, lon);
        if (!cameraFetchCells.add(cell)) return;
        new Thread(() -> {
            try {
                String query = "[out:json][timeout:25];("
                        + "node[\"highway\"=\"speed_camera\"](around:"
                        + radiusM + "," + lat + "," + lon + ");"
                        + "node[\"enforcement\"=\"maxspeed\"](around:"
                        + radiusM + "," + lat + "," + lon + ");"
                        + ");out 300 tags;";
                String body = overpassQuery(query);
                if (body == null) return;
                JSONArray elements = new JSONObject(body)
                        .optJSONArray("elements");
                if (elements == null) return;
                List<String> found = new ArrayList<>();
                for (int i = 0; i < elements.length(); i++) {
                    JSONObject el = elements.getJSONObject(i);
                    JSONObject tags = el.optJSONObject("tags");
                    String maxspeed = tags != null
                            ? tags.optString("maxspeed", "") : "";
                    maxspeed = maxspeed.replaceAll("[^0-9]", "");
                    double clat = el.optDouble("lat");
                    double clon = el.optDouble("lon");
                    double limit = maxspeed.isEmpty() ? 0
                            : Double.parseDouble(maxspeed);
                    synchronized (speedCameras) {
                        boolean known = false;
                        for (double[] c : speedCameras) {
                            if (Math.abs(c[0] - clat) < 0.0002
                                    && Math.abs(c[1] - clon) < 0.0002) {
                                known = true;
                                break;
                            }
                        }
                        if (!known) {
                            speedCameras.add(new double[]{clat, clon, limit, -1});
                        }
                    }
                    found.add(String.format(Locale.US,
                            "{lat:%f,lon:%f,maxspeed:'%s'}",
                            clat, clon, maxspeed));
                }
                if (found.isEmpty()) return;
                cameraMarkerJs.addAll(found);
                runOnUiThread(this::projectCamerasOnRoute);
                runOnUiThread(() -> {
                    if (!pageLoaded) return;
                    webView.evaluateJavascript("drawSpeedCameras(["
                            + String.join(",", cameraMarkerJs) + "])", null);
                });
            } catch (Exception ignored) { }
        }).start();
    }


    /** Mark cameras that lie on (within 120 m of) the current route. */
    private void projectCamerasOnRoute() {
        if (route == null || cumulative == null) return;
        synchronized (speedCameras) {
            for (double[] cam : speedCameras) {
                double bestDist = Double.MAX_VALUE;
                int bestIdx = -1;
                for (int i = 0; i < route.shape.size(); i++) {
                    double d = distanceMeters(route.shape.get(i),
                            new double[]{cam[0], cam[1]});
                    if (d < bestDist) { bestDist = d; bestIdx = i; }
                }
                cam[3] = (bestIdx >= 0 && bestDist <= 120)
                        ? cumulative[bestIdx] : -1;
            }
        }
    }

    /** Warn + beep 1 km / 500 m / 250 m before a camera on the route. */
    private void checkCameraWarnings() {
        if (route == null || cumulative == null) return;
        double done = cumulative[Math.min(nearestIndex, cumulative.length - 1)];
        int[] thresholds = {1000, 500, 250};
        synchronized (speedCameras) {
            for (double[] cam : speedCameras) {
                if (cam[3] < 0) continue;
                double ahead = cam[3] - done;
                if (ahead < 0 || ahead > 1100) continue;
                for (int t = 0; t < thresholds.length; t++) {
                    int th = thresholds[t];
                    if (ahead <= th && ahead > th - 220) {
                        String key = cam[0] + "," + cam[1] + "@" + th;
                        if (cameraAnnounced.add(key)) {
                            int beeps = t + 1;
                            String distLabel = th == 1000 ? "1 km" : th + " m";
                            String limitLabel = cam[2] > 0
                                    ? " (ograniczenie " + (int) cam[2] + " km/h)"
                                    : "";
                            showCameraWarning("📷 Fotoradar za " + distLabel
                                    + limitLabel);
                            beep(beeps);
                            if (th == 500) {
                                speak("Uwaga, fotoradar za pięćset metrów"
                                        + (cam[2] > 0 ? ", ograniczenie "
                                                + (int) cam[2] : ""));
                            }
                        }
                        break;
                    }
                }
            }
        }
    }

    private void showCameraWarning(String text) {
        if (cameraBanner == null) return;
        cameraBanner.setText(text);
        cameraBanner.setVisibility(View.VISIBLE);
        cameraBanner.postDelayed(
                () -> cameraBanner.setVisibility(View.GONE), 9000);
    }

    private void beep(int count) {
        new Thread(() -> {
            android.media.ToneGenerator tone = null;
            try {
                tone = new android.media.ToneGenerator(
                        android.media.AudioManager.STREAM_ALARM, 100);
                for (int i = 0; i < count; i++) {
                    tone.startTone(
                            android.media.ToneGenerator.TONE_PROP_BEEP, 280);
                    Thread.sleep(420);
                }
            } catch (Exception ignored) {
            } finally {
                if (tone != null) tone.release();
            }
        }).start();
        try {
            android.os.Vibrator vib = (android.os.Vibrator)
                    getSystemService(VIBRATOR_SERVICE);
            if (vib != null) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(
                        250, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) { }
    }

    private String overpassQuery(String query) {
        String[] endpoints = {
                "https://overpass-api.de/api/interpreter",
                "https://overpass.kumi.systems/api/interpreter"};
        for (String endpoint : endpoints) {
            try {
                java.net.HttpURLConnection conn =
                        (java.net.HttpURLConnection)
                                new java.net.URL(endpoint).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent",
                        "NawigacjaTIR/1.7 (Android truck navigation)");
                conn.setRequestProperty("Content-Type",
                        "application/x-www-form-urlencoded");
                conn.setDoOutput(true);
                String data = "data=" + java.net.URLEncoder.encode(query, "UTF-8");
                try (java.io.OutputStream os = conn.getOutputStream()) {
                    os.write(data.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                }
                if (conn.getResponseCode() != 200) continue;
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(conn.getInputStream(),
                                java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                return sb.toString();
            } catch (Exception ignored) { }
        }
        return null;
    }

    public class JsBridge {
        @JavascriptInterface
        public void onMapLongPress(double lat, double lon) {
            runOnUiThread(() -> onMapLongPressed(lat, lon));
        }

        @JavascriptInterface
        public void onMapMoved(double lat, double lon, double zoom) {
            if (zoom >= 10) fetchSpeedCameras(lat, lon, 15000);
        }

        @JavascriptInterface
        public void onMapDragged() {
            runOnUiThread(() -> {
                follow = false;
                if (followBtn != null) followBtn.setText("◎  Wolna");
            });
        }
    }

    // ------------------------------------------------------------------- TTS

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(new Locale("pl", "PL"));
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA
                        && result != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });
    }

    private void speak(String text) {
        if (ttsReady && tts != null && text != null && !text.isEmpty()) {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "tirnavi");
        }
    }

    // --------------------------------------------------------------- helpers

    private double distanceMeters(double[] a, double[] b) {
        return distanceMeters(a[0], a[1], b[0], b[1]);
    }

    private double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        float[] result = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, result);
        return result[0];
    }

    private String formatDistance(double meters) {
        if (meters < 950) return Math.round(meters / 10.0) * 10 + " m";
        return String.format(Locale.getDefault(), "%.1f km", meters / 1000.0);
    }

    private String formatKm(double km) {
        return String.format(Locale.getDefault(), "%.0f km", km);
    }

    /** Mandatory 45-min breaks: one after every 4.5 h of driving. */
    private int requiredBreaks(double drivingSec) {
        if (drivingSec <= 4.5 * 3600) return 0;
        return (int) Math.ceil(drivingSec / (4.5 * 3600)) - 1;
    }

    private String breakNote(double drivingSec) {
        int breaks = requiredBreaks(drivingSec);
        if (breaks == 0) return "";
        double totalSec = drivingSec + breaks * 45 * 60;
        String eta = new SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new Date(System.currentTimeMillis()
                        + (long) totalSec * 1000));
        return "\n☕ Pauza 45 min" + (breaks > 1 ? " ×" + breaks : "")
                + " • z pauzą: " + formatDuration(totalSec)
                + ", dojazd " + eta;
    }


    /** Truck bans PL/DE overlapping the planned drive. Returns note lines. */
    private String banNote(double drivingSec) {
        long now = System.currentTimeMillis();
        long arrival = now + (long) (drivingSec
                + requiredBreaks(drivingSec) * 45 * 60) * 1000;
        StringBuilder sb = new StringBuilder();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int day = 0; day < 4; day++) {
            cal.setTimeInMillis(now);
            cal.add(java.util.Calendar.DAY_OF_YEAR, day);
            int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
            int month = cal.get(java.util.Calendar.MONTH) + 1;
            int dom = cal.get(java.util.Calendar.DAY_OF_MONTH);
            boolean deBan = dow == java.util.Calendar.SUNDAY
                    || isHolidayDE(month, dom);
            boolean plBan = isHolidayPL(month, dom);
            if (deBan) appendBan(sb, cal, "DE", 0, 22, now, arrival);
            if (plBan) appendBan(sb, cal, "PL", 8, 22, now, arrival);
            // PL: eve of a holiday 18:00-22:00 (not New Year's Eve)
            java.util.Calendar tomorrow = (java.util.Calendar) cal.clone();
            tomorrow.add(java.util.Calendar.DAY_OF_YEAR, 1);
            if (isHolidayPL(tomorrow.get(java.util.Calendar.MONTH) + 1,
                    tomorrow.get(java.util.Calendar.DAY_OF_MONTH))
                    && !(month == 12 && dom == 31)) {
                appendBan(sb, cal, "PL", 18, 22, now, arrival);
            }
            // PL summer bans: Fri 18-22, Sat 8-14, Sun 8-22
            if (isPlSummerBanSeason(cal)) {
                if (dow == java.util.Calendar.FRIDAY)
                    appendBan(sb, cal, "PL", 18, 22, now, arrival);
                else if (dow == java.util.Calendar.SATURDAY)
                    appendBan(sb, cal, "PL", 8, 14, now, arrival);
                else if (dow == java.util.Calendar.SUNDAY)
                    appendBan(sb, cal, "PL", 8, 22, now, arrival);
            }
        }
        return sb.toString();
    }

    private void appendBan(StringBuilder sb, java.util.Calendar day,
                           String country, int fromHour, int toHour,
                           long now, long arrival) {
        java.util.Calendar start = (java.util.Calendar) day.clone();
        start.set(java.util.Calendar.HOUR_OF_DAY, fromHour);
        start.set(java.util.Calendar.MINUTE, 0);
        start.set(java.util.Calendar.SECOND, 0);
        java.util.Calendar end = (java.util.Calendar) day.clone();
        end.set(java.util.Calendar.HOUR_OF_DAY, toHour);
        end.set(java.util.Calendar.MINUTE, 0);
        end.set(java.util.Calendar.SECOND, 0);
        if (end.getTimeInMillis() > now && start.getTimeInMillis() < arrival) {
            String endTime = new SimpleDateFormat("HH:mm", Locale.getDefault())
                    .format(end.getTime());
            String date = new SimpleDateFormat("dd.MM", Locale.getDefault())
                    .format(day.getTime());
            sb.append("\n⛔ Zakaz ").append(country).append(" ")
                    .append(date).append(" do ").append(endTime)
                    .append(" — ETA po zakazie");
        }
    }

    private boolean isPlSummerBanSeason(java.util.Calendar cal) {
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int dom = cal.get(java.util.Calendar.DAY_OF_MONTH);
        // last Friday of June through last Sunday of August
        if (month == 7) return true;
        if (month == 6) return dom >= 24;
        if (month == 8) return dom <= 31;
        return false;
    }

    private boolean isHolidayDE(int month, int day) {
        return (month == 1 && day == 1)
                || (month == 5 && day == 1)
                || (month == 10 && day == 3)
                || (month == 12 && (day == 25 || day == 26));
    }

    private boolean isHolidayPL(int month, int day) {
        return (month == 1 && day == 1)
                || (month == 5 && (day == 1 || day == 3))
                || (month == 8 && day == 15)
                || (month == 11 && (day == 1 || day == 11))
                || (month == 12 && (day == 25 || day == 26));
    }

    private String formatDuration(double sec) {
        long minutes = Math.round(sec / 60.0);
        if (minutes < 60) return minutes + " min";
        return (minutes / 60) + " h " + String.format(Locale.getDefault(),
                "%02d min", minutes % 60);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }
}
