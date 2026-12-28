package uz.meningtv.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.Calendar;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_PICK_IMAGE = 101;
    private static final int ICON_TV = 1;
    private static final int ICON_YOUTUBE = 2;
    private static final int ICON_PLAY = 3;
    private static final int ICON_SETTINGS = 4;
    private static final int ICON_WALLPAPER = 5;
    private static final int ICON_WIFI = 6;
    private static final int ICON_REMOTE = 7;
    private static final int ICON_QR = 8;
    private static final int ICON_SCREENSAVER = 9;
    private static final int ICON_SPEAKER = 10;

    private static final int WIFI_UNKNOWN = 0;
    private static final int WIFI_CONNECTED = 1;
    private static final int WIFI_DISCONNECTED = 2;

    private static final String PREFS_NAME = "meningtv_prefs";
    private static final String KEY_WEATHER_DISPLAY = "weather_display";
    private static final String KEY_WEATHER_BODY_RU = "weather_body_ru";
    private static final String KEY_WEATHER_TS = "weather_ts";

    // Samarqand koordinatalari (Open-Meteo, API kalitsiz)
    private static final String WEATHER_URL =
        "https://api.open-meteo.com/v1/forecast"
            + "?latitude=39.6542&longitude=66.9597"
            + "&current=temperature_2m,weather_code,wind_speed_10m"
            + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max"
            + "&wind_speed_unit=ms&timezone=Asia%2FSamarkand&forecast_days=1";

    private static final long AUTO_SPEECH_COOLDOWN_MS = 120000L;
    private static final long WEATHER_STALE_MS = 3L * 3600L * 1000L;

    private static final String[] WEEKDAYS = {
        "Yakshanba", "Dushanba", "Seshanba", "Chorshanba",
        "Payshanba", "Juma", "Shanba"
    };

    private static final String[] MONTHS = {
        "yanvar", "fevral", "mart", "aprel", "may", "iyun",
        "iyul", "avgust", "sentabr", "oktabr", "noyabr", "dekabr"
    };

    private ImageView bgImage;
    private TextView clockText;
    private TextView dateText;
    private TextView weatherText;
    private View firstTile;
    private View screensaverBtn;
    private IconView wifiIconView;

    private FrameLayout screensaverOverlay;
    private LinearLayout screensaverContent;
    private TextView screensaverClock;
    private TextView screensaverDate;
    private boolean screensaverActive = false;
    private int driftStep = 0;

    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private volatile boolean ttsRussianReady = false;
    private volatile boolean weatherLoading = false;
    private volatile boolean pendingStartupSpeech = false;
    private volatile boolean destroyed = false;
    private boolean isResumedState = false;
    private boolean screenJustTurnedOn = false;
    private boolean startupRetryScheduled = false;
    private long lastAutoSpeechTime = 0L;
    private long lastWeatherTs = 0L;
    private String lastWeatherBodyRu = null;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final Runnable startupWeatherRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isFinishing()) return;
            fetchWeather(false);
        }
    };

    private final Runnable screensaverMover = new Runnable() {
        @Override
        public void run() {
            if (!screensaverActive || screensaverContent == null) return;
            int[][] offsets = {
                {0, 0}, {-55, -35}, {60, -25}, {45, 40}, {-60, 30}
            };
            int[] xy = offsets[driftStep % offsets.length];
            driftStep++;
            screensaverContent.animate()
                .translationX(dp(xy[0]))
                .translationY(dp(xy[1]))
                .setDuration(1200)
                .start();
            uiHandler.postDelayed(this, 20000);
        }
    };

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClock();
        }
    };

    private final BroadcastReceiver networkReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateWifiIcon();
            if (pendingStartupSpeech && isNetworkConnected() && !weatherLoading) {
                uiHandler.removeCallbacks(startupWeatherRunnable);
                uiHandler.postDelayed(startupWeatherRunnable, 1500);
            }
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                screenJustTurnedOn = true;
                startupRetryScheduled = false;
                pendingStartupSpeech = true;
                if (isResumedState && !screensaverActive) {
                    screenJustTurnedOn = false;
                    startStartupWeatherFlow(3500);
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0D1B2A"));

        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgImage.setImageResource(R.drawable.bg_nature);
        root.addView(bgImage, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        View scrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{
                Color.parseColor("#99000000"),
                Color.parseColor("#1A000000"),
                Color.parseColor("#BB000000")
            }
        );
        scrim.setBackground(scrimBg);
        root.addView(scrim, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(28), dp(24), dp(28), dp(28));
        root.addView(content, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.TOP);

        LinearLayout clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clockBoxParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        );
        clockBoxParams.rightMargin = dp(12);
        header.addView(clockBox, clockBoxParams);

        clockText = new TextView(this);
        clockText.setTextColor(Color.WHITE);
        clockText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
        clockText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockText.setShadowLayer(8f, 0f, 2f, Color.argb(180, 0, 0, 0));
        clockBox.addView(clockText);

        dateText = new TextView(this);
        dateText.setTextColor(Color.parseColor("#E6ECF2"));
        dateText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        dateText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dateText.setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0));
        clockBox.addView(dateText);

        clockBox.addView(createWeatherButton());

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topBarParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        topBarParams.topMargin = dp(4);
        header.addView(topBar, topBarParams);

        wifiIconView = new IconView(this, ICON_WIFI);
        topBar.addView(createTopIconButton(wifiIconView, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openWifiSettings();
            }
        }));

        topBar.addView(createTopIconButton(new IconView(this, ICON_REMOTE), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRemoteSettings();
            }
        }));

        topBar.addView(createTopIconButton(new IconView(this, ICON_QR), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQrDialog();
            }
        }));

        screensaverBtn = createTopPillButton("Zastavka", ICON_SCREENSAVER, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showScreensaver();
            }
        });
        topBar.addView(screensaverBtn);

        topBar.addView(createTopIconButton(new IconView(this, ICON_SETTINGS), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        }));

        content.addView(header, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        View spacer = new View(this);
        content.addView(spacer, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        content.addView(row, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        firstTile = createTile("TV", "#2563EB", ICON_TV, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLiveTv();
            }
        });
        row.addView(firstTile);

        row.addView(createTile("YouTube", "#DC2626", ICON_YOUTUBE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPackages(new String[]{
                    "com.google.android.youtube.tv",
                    "com.google.android.youtube",
                    "com.liskovsoft.smarttubetv.beta",
                    "com.teamsmart.videomanager.tv"
                });
            }
        }));

        row.addView(createTile("Play Market", "#059669", ICON_PLAY, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPackages(new String[]{"com.android.vending"});
            }
        }));

        row.addView(createTile("Sozlamalar", "#475569", ICON_SETTINGS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        }));

        row.addView(createTile("Fon", "#7C3AED", ICON_WALLPAPER, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onWallpaperClick();
            }
        }));

        buildScreensaverOverlay(root);

        setContentView(root);
        loadSavedWallpaper();
        loadCachedWeather();
        updateClock();
        updateWifiIcon();
        initTts();

        try {
            registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
        } catch (Exception ignored) {
        }

        pendingStartupSpeech = true;
        startStartupWeatherFlow(3500);
        firstTile.requestFocus();
    }

    private View createWeatherButton() {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setBackground(createTopButtonBg());
        btn.setPadding(dp(12), dp(7), dp(14), dp(7));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.topMargin = dp(10);
        btn.setLayoutParams(params);

        IconView speaker = new IconView(this, ICON_SPEAKER);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconParams.rightMargin = dp(8);
        btn.addView(speaker, iconParams);

        weatherText = new TextView(this);
        weatherText.setText("Ob-havo yuklanmoqda...");
        weatherText.setTextColor(Color.WHITE);
        weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        weatherText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        weatherText.setSingleLine(true);
        weatherText.setEllipsize(TextUtils.TruncateAt.END);
        btn.addView(weatherText);

        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onWeatherButtonClick();
            }
        });
        btn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.05f : 1.0f;
                v.animate().scaleX(scale).scaleY(scale).setDuration(100).start();
            }
        });
        return btn;
    }

    private void onWeatherButtonClick() {
        if (!isNetworkConnected()) {
            if (lastWeatherBodyRu != null) {
                speakTextRu("По последним данным. " + lastWeatherBodyRu, true);
                Toast.makeText(this, "Internet yo\u2018q \u2014 oxirgi ma\u2019lumot o\u2018qildi", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Internetga ulanmagan", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        weatherText.setText("Ob-havo yangilanmoqda...");
        fetchWeather(true);
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (destroyed) return;
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        int res = tts.setLanguage(new Locale("ru", "RU"));
                        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                            res = tts.setLanguage(new Locale("ru"));
                        }
                        ttsRussianReady = (res != TextToSpeech.LANG_MISSING_DATA
                            && res != TextToSpeech.LANG_NOT_SUPPORTED);
                        if (ttsRussianReady) {
                            try {
                                tts.setSpeechRate(0.95f);
                                tts.setPitch(1.0f);
                            } catch (Exception ignored) {
                            }
                        }
                        ttsReady = true;
                        maybeSpeakPendingWeather();
                    }
                }
            });
        } catch (Exception ignored) {
            ttsReady = false;
            ttsRussianReady = false;
        }
    }

    private void startStartupWeatherFlow(long delayMs) {
        uiHandler.removeCallbacks(startupWeatherRunnable);
        uiHandler.postDelayed(startupWeatherRunnable, delayMs);
    }

    private void loadCachedWeather() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String cachedDisplay = prefs.getString(KEY_WEATHER_DISPLAY, null);
            String cachedBodyRu = prefs.getString(KEY_WEATHER_BODY_RU, null);
            long cachedTs = prefs.getLong(KEY_WEATHER_TS, 0L);
            if (cachedDisplay != null && cachedDisplay.length() > 0 && weatherText != null) {
                weatherText.setText(cachedDisplay);
            }
            if (cachedBodyRu != null && cachedBodyRu.length() > 0) {
                lastWeatherBodyRu = cachedBodyRu;
                lastWeatherTs = cachedTs;
            }
        } catch (Exception ignored) {
        }
    }

    private void fetchWeather(final boolean speakWhenDone) {
        if (weatherLoading || destroyed) return;
        if (!isNetworkConnected()) {
            if (!speakWhenDone && pendingStartupSpeech && !startupRetryScheduled) {
                startupRetryScheduled = true;
                uiHandler.removeCallbacks(startupWeatherRunnable);
                uiHandler.postDelayed(startupWeatherRunnable, 10000);
            } else if (speakWhenDone) {
                Toast.makeText(this, "Internetga ulanmagan", Toast.LENGTH_SHORT).show();
            } else if (lastWeatherBodyRu == null && weatherText != null) {
                weatherText.setText("Ob-havo: internet yo\u2018q");
            }
            return;
        }

        weatherLoading = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String json = downloadText(WEATHER_URL);
                final WeatherData parsed = (json != null) ? parseWeather(json) : null;
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        weatherLoading = false;
                        if (destroyed || isFinishing()) return;
                        if (parsed != null) {
                            lastWeatherBodyRu = parsed.bodyRu;
                            lastWeatherTs = System.currentTimeMillis();
                            if (weatherText != null) {
                                weatherText.setText(parsed.displayUz);
                            }
                            try {
                                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                                    .putString(KEY_WEATHER_DISPLAY, parsed.displayUz)
                                    .putString(KEY_WEATHER_BODY_RU, parsed.bodyRu)
                                    .putLong(KEY_WEATHER_TS, lastWeatherTs)
                                    .apply();
                            } catch (Exception ignored) {
                            }

                            if (speakWhenDone) {
                                pendingStartupSpeech = false;
                                lastAutoSpeechTime = System.currentTimeMillis();
                                speakTextRu(getGreetingRu() + " " + parsed.bodyRu, true);
                            } else {
                                maybeSpeakPendingWeather();
                            }
                        } else {
                            if (lastWeatherBodyRu == null && weatherText != null) {
                                weatherText.setText("Ob-havoni yuklab bo\u2018lmadi");
                            }
                            if (speakWhenDone) {
                                if (lastWeatherBodyRu != null) {
                                    speakTextRu("По последним данным. " + lastWeatherBodyRu, true);
                                    Toast.makeText(MainActivity.this, "Yangilab bo\u2018lmadi \u2014 oxirgi ma\u2019lumot o\u2018qildi", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(MainActivity.this, "Ob-havoni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
                                }
                            } else if (pendingStartupSpeech
                                && lastWeatherBodyRu != null
                                && (System.currentTimeMillis() - lastWeatherTs) < WEATHER_STALE_MS) {
                                maybeSpeakPendingWeather();
                            } else if (pendingStartupSpeech && !startupRetryScheduled) {
                                startupRetryScheduled = true;
                                uiHandler.removeCallbacks(startupWeatherRunnable);
                                uiHandler.postDelayed(startupWeatherRunnable, 12000);
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private void maybeSpeakPendingWeather() {
        if (!pendingStartupSpeech || !ttsReady || lastWeatherBodyRu == null || screensaverActive || destroyed) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastAutoSpeechTime > 0L && (now - lastAutoSpeechTime) < AUTO_SPEECH_COOLDOWN_MS) {
            pendingStartupSpeech = false;
            return;
        }
        if (!ttsRussianReady) {
            pendingStartupSpeech = false;
            return;
        }
        pendingStartupSpeech = false;
        lastAutoSpeechTime = now;
        speakTextRu(getGreetingRu() + " " + lastWeatherBodyRu, false);
    }

    private void speakTextRu(String text, boolean isManual) {
        if (tts == null || !ttsReady) {
            if (isManual) {
                Toast.makeText(this, "Ovozli modul tayyor emas", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (!ttsRussianReady) {
            if (isManual) {
                Toast.makeText(this, "Ruscha ovoz topilmadi. Sozlamalarda Google TTS ni yoqing", Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "weather_tts");
            } else {
                speakLegacy(text);
            }
        } catch (Exception e) {
            if (isManual) {
                Toast.makeText(this, "Ovozli o\u2018qishda xatolik", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void speakLegacy(String text) {
        if (tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null);
        }
    }

    private String downloadText(String urlStr) {
        HttpURLConnection conn = null;
        BufferedReader reader = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "MeningTV/1.0");
            int code = conn.getResponseCode();
            if (code != 200) return null;

            reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                if (reader != null) reader.close();
            } catch (Exception ignored) {
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private WeatherData parseWeather(String jsonStr) {
        try {
            JSONObject root = new JSONObject(jsonStr);
            JSONObject current = root.optJSONObject("current");
            if (current == null) return null;

            double tempD = current.optDouble("temperature_2m", Double.NaN);
            if (Double.isNaN(tempD)) return null;

            int temp = (int) Math.round(tempD);
            int wcode = current.optInt("weather_code", -1);
            double windD = current.optDouble("wind_speed_10m", Double.NaN);
            int wind = Double.isNaN(windD) ? -1 : (int) Math.round(windD);

            int tMax = Integer.MIN_VALUE;
            int tMin = Integer.MIN_VALUE;
            int precipProb = -1;

            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                JSONArray maxArr = daily.optJSONArray("temperature_2m_max");
                if (maxArr != null && maxArr.length() > 0 && !maxArr.isNull(0)) {
                    tMax = (int) Math.round(maxArr.getDouble(0));
                }
                JSONArray minArr = daily.optJSONArray("temperature_2m_min");
                if (minArr != null && minArr.length() > 0 && !minArr.isNull(0)) {
                    tMin = (int) Math.round(minArr.getDouble(0));
                }
                JSONArray prArr = daily.optJSONArray("precipitation_probability_max");
                if (prArr != null && prArr.length() > 0 && !prArr.isNull(0)) {
                    precipProb = (int) Math.round(prArr.getDouble(0));
                }
            }

            String descUz = weatherCodeToUz(wcode);
            String descRu = weatherCodeToRu(wcode);

            StringBuilder uz = new StringBuilder();
            uz.append("Samarqand: ").append(formatSignedTemp(temp));
            if (descUz.length() > 0) {
                uz.append(" \u2022 ").append(descUz);
            }
            if (tMin != Integer.MIN_VALUE && tMax != Integer.MIN_VALUE) {
                uz.append("  (\u2193").append(formatSignedTemp(tMin))
                    .append(" \u2191").append(formatSignedTemp(tMax)).append(")");
            }
            if (wind >= 0) {
                uz.append(" \u2022 ").append(wind).append(" m/s");
            }

            StringBuilder ru = new StringBuilder();
            ru.append("Сейчас в Самарканде ").append(formatDegreesRu(temp));
            if (descRu.length() > 0) {
                ru.append(", ").append(descRu);
            }
            ru.append(". ");
            if (tMax != Integer.MIN_VALUE && tMin != Integer.MIN_VALUE) {
                ru.append("Днём ").append(formatDegreesRu(tMax))
                    .append(", ночью ").append(formatDegreesRu(tMin)).append(". ");
            }
            if (wind == 0) {
                ru.append("Безветренно. ");
            } else if (wind > 0) {
                ru.append("Ветер ").append(wind).append(" ")
                    .append(pluralRu(wind, "метр", "метра", "метров"))
                    .append(" в секунду. ");
            }
            if (precipProb >= 30) {
                ru.append("Вероятность осадков ").append(precipProb).append(" ")
                    .append(pluralRu(precipProb, "процент", "процента", "процентов")).append(".");
            }

            return new WeatherData(uz.toString(), ru.toString().trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private String getGreetingRu() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour >= 5 && hour < 12) return "Доброе утро.";
        if (hour >= 12 && hour < 18) return "Добрый день.";
        if (hour >= 18 && hour < 23) return "Добрый вечер.";
        return "Доброй ночи.";
    }

    private String formatSignedTemp(int t) {
        if (t > 0) return "+" + t + "\u00B0";
        return t + "\u00B0";
    }

    private String formatDegreesRu(int t) {
        String word = pluralRu(t, "градус", "градуса", "градусов");
        if (t > 0) return "плюс " + t + " " + word;
        if (t < 0) return "минус " + Math.abs(t) + " " + word;
        return "0 градусов";
    }

    private String pluralRu(int n, String one, String few, String many) {
        int abs = Math.abs(n) % 100;
        int d = abs % 10;
        if (abs > 10 && abs < 20) return many;
        if (d == 1) return one;
        if (d >= 2 && d <= 4) return few;
        return many;
    }

    private String weatherCodeToUz(int code) {
        switch (code) {
            case 0: return "Ochiq havo";
            case 1: return "Asosan ochiq";
            case 2: return "O\u2018zgaruvchan bulutli";
            case 3: return "Bulutli";
            case 45:
            case 48: return "Tuman";
            case 51:
            case 53:
            case 55: return "Mayda yomg\u2018ir";
            case 56:
            case 57: return "Muzli yomg\u2018ir";
            case 61: return "Yengil yomg\u2018ir";
            case 63: return "Yomg\u2018ir";
            case 65: return "Kuchli yomg\u2018ir";
            case 66:
            case 67: return "Muzli yomg\u2018ir";
            case 71: return "Yengil qor";
            case 73: return "Qor";
            case 75: return "Kuchli qor";
            case 77: return "Qor uchqunlari";
            case 80:
            case 81:
            case 82: return "Jala yomg\u2018ir";
            case 85:
            case 86: return "Qor yog\u2018ishi";
            case 95:
            case 96:
            case 99: return "Momaqaldiroq";
            default: return "";
        }
    }

    private String weatherCodeToRu(int code) {
        switch (code) {
            case 0: return "ясно";
            case 1: return "преимущественно ясно";
            case 2: return "переменная облачность";
            case 3: return "пасмурно";
            case 45:
            case 48: return "туман";
            case 51:
            case 53:
            case 55: return "морось";
            case 56:
            case 57: return "ледяная морось";
            case 61: return "небольшой дождь";
            case 63: return "дождь";
            case 65: return "сильный дождь";
            case 66:
            case 67: return "ледяной дождь";
            case 71: return "небольшой снег";
            case 73: return "снег";
            case 75: return "сильный снег";
            case 77: return "снежные зёрна";
            case 80:
            case 81:
            case 82: return "ливень";
            case 85:
            case 86: return "снегопад";
            case 95:
            case 96:
            case 99: return "гроза";
            default: return "";
        }
    }

    private boolean isNetworkConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo info = cm.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static class WeatherData {
        final String displayUz;
        final String bodyRu;

        WeatherData(String displayUz, String bodyRu) {
            this.displayUz = displayUz;
            this.bodyRu = bodyRu;
        }
    }

    private void buildScreensaverOverlay(FrameLayout root) {
        screensaverOverlay = new FrameLayout(this);
        screensaverOverlay.setBackgroundColor(Color.parseColor("#FF05080D"));
        screensaverOverlay.setVisibility(View.GONE);
        screensaverOverlay.setClickable(true);
        screensaverOverlay.setFocusable(true);
        screensaverOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideScreensaver();
            }
        });

        screensaverContent = new LinearLayout(this);
        screensaverContent.setOrientation(LinearLayout.VERTICAL);
        screensaverContent.setGravity(Gravity.CENTER);

        screensaverClock = new TextView(this);
        screensaverClock.setTextColor(Color.parseColor("#DDE6F2"));
        screensaverClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 76);
        screensaverClock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        screensaverClock.setGravity(Gravity.CENTER);
        screensaverContent.addView(screensaverClock);

        screensaverDate = new TextView(this);
        screensaverDate.setTextColor(Color.parseColor("#94A3B8"));
        screensaverDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        screensaverDate.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        screensaverDate.setGravity(Gravity.CENTER);
        screensaverContent.addView(screensaverDate);

        TextView hint = new TextView(this);
        hint.setText("Chiqish uchun istalgan tugmani bosing");
        hint.setTextColor(Color.parseColor("#475569"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        hintParams.topMargin = dp(18);
        screensaverContent.addView(hint, hintParams);

        FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        );
        screensaverOverlay.addView(screensaverContent, contentParams);

        root.addView(screensaverOverlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
    }

    private void showScreensaver() {
        screensaverActive = true;
        driftStep = 0;
        updateClock();
        screensaverContent.setTranslationX(0f);
        screensaverContent.setTranslationY(0f);
        screensaverOverlay.setVisibility(View.VISIBLE);
        screensaverOverlay.requestFocus();
        uiHandler.removeCallbacks(screensaverMover);
        uiHandler.postDelayed(screensaverMover, 20000);
    }

    private void hideScreensaver() {
        if (!screensaverActive) return;
        screensaverActive = false;
        uiHandler.removeCallbacks(screensaverMover);
        screensaverOverlay.setVisibility(View.GONE);
        if (screensaverBtn != null) {
            screensaverBtn.requestFocus();
        } else if (firstTile != null) {
            firstTile.requestFocus();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (screensaverActive) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                hideScreensaver();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumedState = true;
        updateClock();
        updateWifiIcon();

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        try {
            registerReceiver(timeReceiver, filter);
        } catch (Exception ignored) {
        }

        IntentFilter netFilter = new IntentFilter();
        netFilter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        netFilter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        try {
            registerReceiver(networkReceiver, netFilter);
        } catch (Exception ignored) {
        }

        if (screenJustTurnedOn && !screensaverActive) {
            screenJustTurnedOn = false;
            pendingStartupSpeech = true;
            startStartupWeatherFlow(3500);
        }

        if (!screensaverActive && getCurrentFocus() == null && firstTile != null) {
            firstTile.requestFocus();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isResumedState = false;
        uiHandler.removeCallbacks(screensaverMover);
        try {
            unregisterReceiver(timeReceiver);
        } catch (Exception ignored) {
        }
        try {
            unregisterReceiver(networkReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        uiHandler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (screensaverActive) {
            hideScreensaver();
        }
        // Bosh ekranda Back tugmasi ilovadan chiqarmaydi
    }

    private void updateClock() {
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        String timeStr = String.format(Locale.US, "%02d:%02d", hour, minute);

        int dow = cal.get(Calendar.DAY_OF_WEEK) - 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int month = cal.get(Calendar.MONTH);
        int year = cal.get(Calendar.YEAR);

        String dayName = (dow >= 0 && dow < WEEKDAYS.length) ? WEEKDAYS[dow] : "";
        String monthName = (month >= 0 && month < MONTHS.length) ? MONTHS[month] : "";
        String dateStr = dayName + ", " + day + "-" + monthName + " " + year;

        clockText.setText(timeStr);
        dateText.setText(dateStr);
        if (screensaverClock != null) screensaverClock.setText(timeStr);
        if (screensaverDate != null) screensaverDate.setText(dateStr);
    }

    private void updateWifiIcon() {
        if (wifiIconView == null) return;
        int state = WIFI_UNKNOWN;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo info = cm.getActiveNetworkInfo();
                if (info != null && info.isConnected()) {
                    state = WIFI_CONNECTED;
                } else {
                    state = WIFI_DISCONNECTED;
                }
            }
        } catch (Exception ignored) {
            state = WIFI_UNKNOWN;
        }
        wifiIconView.setWifiState(state);
    }

    private String getWifiSsidLabel() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null && info.getSSID() != null) {
                    String ssid = info.getSSID().replace("\"", "").trim();
                    if (ssid.length() > 0 && !ssid.toLowerCase(Locale.US).contains("unknown ssid")) {
                        return ssid;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private StateListDrawable createTopButtonBg() {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor("#99121E2D"));
        normal.setCornerRadius(dp(22));
        normal.setStroke(dp(1), Color.parseColor("#55FFFFFF"));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.parseColor("#EB1E3A5F"));
        focused.setCornerRadius(dp(22));
        focused.setStroke(dp(2), Color.WHITE);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.parseColor("#FF2A5285"));
        pressed.setCornerRadius(dp(22));
        pressed.setStroke(dp(2), Color.WHITE);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, pressed);
        bg.addState(new int[]{android.R.attr.state_focused}, focused);
        bg.addState(new int[]{}, normal);
        return bg;
    }

    private View createTopIconButton(IconView iconView, View.OnClickListener listener) {
        FrameLayout btn = new FrameLayout(this);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setBackground(createTopButtonBg());
        btn.setPadding(dp(9), dp(9), dp(9), dp(9));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(42), dp(42));
        params.leftMargin = dp(8);
        btn.setLayoutParams(params);

        btn.addView(iconView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        btn.setOnClickListener(listener);
        btn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.12f : 1.0f;
                v.animate().scaleX(scale).scaleY(scale).setDuration(100).start();
            }
        });
        return btn;
    }

    private View createTopPillButton(String label, int iconType, View.OnClickListener listener) {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setBackground(createTopButtonBg());
        btn.setPadding(dp(12), dp(8), dp(14), dp(8));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)
        );
        params.leftMargin = dp(8);
        btn.setLayoutParams(params);

        IconView icon = new IconView(this, iconType);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconParams.rightMargin = dp(6);
        btn.addView(icon, iconParams);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setSingleLine(true);
        btn.addView(tv);

        btn.setOnClickListener(listener);
        btn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.09f : 1.0f;
                v.animate().scaleX(scale).scaleY(scale).setDuration(100).start();
            }
        });
        return btn;
    }

    private View createTile(String label, String badgeColorHex, int iconType, View.OnClickListener listener) {
        final LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setFocusable(true);
        tile.setFocusableInTouchMode(true);
        tile.setClickable(true);
        tile.setPadding(dp(10), dp(16), dp(10), dp(14));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        );
        params.setMargins(dp(8), dp(6), dp(8), dp(6));
        tile.setLayoutParams(params);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor("#A6121E2D"));
        normal.setCornerRadius(dp(16));
        normal.setStroke(dp(1), Color.parseColor("#44FFFFFF"));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.parseColor("#EB1E3A5F"));
        focused.setCornerRadius(dp(16));
        focused.setStroke(dp(3), Color.WHITE);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.parseColor("#FF2A5285"));
        pressed.setCornerRadius(dp(16));
        pressed.setStroke(dp(3), Color.WHITE);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, pressed);
        bg.addState(new int[]{android.R.attr.state_focused}, focused);
        bg.addState(new int[]{}, normal);
        tile.setBackground(bg);

        FrameLayout badge = new FrameLayout(this);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.parseColor(badgeColorHex));
        badgeBg.setCornerRadius(dp(14));
        badge.setBackground(badgeBg);

        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(dp(52), dp(52));
        badgeParams.bottomMargin = dp(10);
        tile.addView(badge, badgeParams);

        IconView icon = new IconView(this, iconType);
        badge.addView(icon, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        TextView title = new TextView(this);
        title.setText(label);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        tile.addView(title);

        tile.setOnClickListener(listener);
        tile.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.07f : 1.0f;
                v.animate().scaleX(scale).scaleY(scale).setDuration(100).start();
            }
        });

        return tile;
    }

    private void showQrDialog() {
        String ip = getLocalIpAddress();
        String ssid = getWifiSsidLabel();
        String payload = (ip != null)
            ? ("Mening TV | IP: " + ip)
            : "Mening TV | Tarmoqqa ulanmagan";

        Bitmap qrBitmap = QrGenerator.encode(payload, dp(190));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));

        if (qrBitmap != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(qrBitmap);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ivParams = new LinearLayout.LayoutParams(dp(190), dp(190));
            ivParams.bottomMargin = dp(12);
            box.addView(iv, ivParams);
        }

        StringBuilder info = new StringBuilder();
        if (ssid != null) {
            info.append("Wi-Fi: ").append(ssid).append("\n");
        }
        if (ip != null) {
            info.append("IP manzil: ").append(ip);
        } else {
            info.append("Televizor Wi-Fi tarmog\u2018iga ulanmagan");
        }

        TextView infoView = new TextView(this);
        infoView.setText(info.toString());
        infoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        infoView.setGravity(Gravity.CENTER);
        box.addView(infoView);

        new AlertDialog.Builder(this)
            .setTitle("Televizorni ulash (QR-kod)")
            .setView(box)
            .setPositiveButton("Yopish", null)
            .setNeutralButton("Ekran uzatish", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openCastSettings();
                }
            })
            .setNegativeButton("Pult / Bluetooth", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openRemoteSettings();
                }
            })
            .show();
    }

    private void openWifiSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent intent = new Intent(Settings.ACTION_WIRELESS_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        openSettings();
    }

    private void openRemoteSettings() {
        try {
            Intent intent = new Intent();
            intent.setClassName(
                "com.android.tv.settings",
                "com.android.tv.settings.accessories.AddAccessoryActivity"
            );
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        openSettings();
    }

    private void openCastSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_CAST_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent intent = new Intent(Settings.ACTION_WIRELESS_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        openSettings();
    }

    private void openLiveTv() {
        String[] candidates = {
            "com.google.android.tv",
            "com.android.tv",
            "com.mediatek.wwtv.tvcenter",
            "com.realtek.tv",
            "com.droidlogic.tvinput",
            "com.droidlogic.dtvkit.inputsource",
            "com.cvte.tv.app",
            "com.cvte.tv.atvv",
            "com.hisilicon.tvui",
            "com.smarttv.livetv",
            "com.tcl.tv",
            "com.changhong.tv"
        };
        if (tryLaunchPackages(candidates)) {
            return;
        }
        try {
            Intent tvIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("content://android.media.tv/channel"));
            tvIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(tvIntent);
            return;
        } catch (Exception ignored) {
        }
        try {
            PackageManager pm = getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            for (ResolveInfo info : apps) {
                String pkg = info.activityInfo.packageName;
                String label = String.valueOf(info.loadLabel(pm)).toLowerCase(Locale.US);
                if (!pkg.equals(getPackageName())
                    && !pkg.contains("youtube")
                    && !pkg.contains("itv")
                    && !pkg.contains("allplay")
                    && !pkg.contains("netflix")
                    && (label.equals("tv")
                        || label.contains("live tv")
                        || label.contains("tv kanallar")
                        || label.contains("\u0442\u0435\u043b\u0435\u0432\u0438\u0434"))) {
                    Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
                    if (launch == null) {
                        launch = pm.getLaunchIntentForPackage(pkg);
                    }
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launch);
                        return;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Toast.makeText(this, "TV ilovasi topilmadi", Toast.LENGTH_SHORT).show();
    }

    private void openSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            launchPackages(new String[]{"com.android.tv.settings", "com.android.settings"});
        }
    }

    private void launchPackages(String[] packages) {
        if (!tryLaunchPackages(packages)) {
            Toast.makeText(this, "Bu ilova topilmadi", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean tryLaunchPackages(String[] packages) {
        PackageManager pm = getPackageManager();
        for (String pkg : packages) {
            try {
                Intent intent = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (intent == null) {
                    intent = pm.getLaunchIntentForPackage(pkg);
                }
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private void onWallpaperClick() {
        final File file = getWallpaperFile();
        if (file.exists() && file.length() > 0) {
            new AlertDialog.Builder(this)
                .setTitle("Fon rasmi")
                .setItems(
                    new String[]{"Yangi rasm tanlash", "Asl fonga qaytish"},
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            if (which == 0) {
                                openImagePicker();
                            } else {
                                file.delete();
                                bgImage.setImageResource(R.drawable.bg_nature);
                                Toast.makeText(MainActivity.this, "Asl fon qaytarildi", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                )
                .show();
        } else {
            openImagePicker();
        }
    }

    private void openImagePicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "Rasm tanlash uchun ilova topilmadi", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            saveAndApplyWallpaper(data.getData());
        }
    }

    private void saveAndApplyWallpaper(Uri uri) {
        InputStream in1 = null;
        InputStream in2 = null;
        FileOutputStream out = null;
        try {
            in1 = getContentResolver().openInputStream(uri);
            if (in1 == null) {
                Toast.makeText(this, "Rasmni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
                return;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in1, null, bounds);
            in1.close();
            in1 = null;

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Toast.makeText(this, "Rasmni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
                return;
            }

            int sample = 1;
            while ((bounds.outWidth / sample) > 2560 || (bounds.outHeight / sample) > 1440) {
                sample *= 2;
            }

            in2 = getContentResolver().openInputStream(uri);
            if (in2 == null) {
                Toast.makeText(this, "Rasmni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
                return;
            }
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sample;
            decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeStream(in2, null, decodeOpts);
            in2.close();
            in2 = null;

            if (bmp == null) {
                Toast.makeText(this, "Rasmni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
                return;
            }

            out = new FileOutputStream(getWallpaperFile());
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
            out.flush();
            out.close();
            out = null;

            bgImage.setImageBitmap(bmp);
            Toast.makeText(this, "Fon rasmi o\u2018rnatildi", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Rasmni yuklab bo\u2018lmadi", Toast.LENGTH_SHORT).show();
        } finally {
            try {
                if (in1 != null) in1.close();
            } catch (Exception ignored) {
            }
            try {
                if (in2 != null) in2.close();
            } catch (Exception ignored) {
            }
            try {
                if (out != null) out.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void loadSavedWallpaper() {
        try {
            File file = getWallpaperFile();
            if (file.exists() && file.length() > 0) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
                if (bmp != null) {
                    bgImage.setImageBitmap(bmp);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private File getWallpaperFile() {
        return new File(getFilesDir(), "wallpaper.jpg");
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    private static class IconView extends View {
        private final int type;
        private int wifiState = WIFI_UNKNOWN;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        IconView(Context context, int type) {
            super(context);
            this.type = type;
            fillPaint.setColor(Color.WHITE);
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setColor(Color.WHITE);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            accentPaint.setStyle(Paint.Style.FILL);
            accentPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setWifiState(int state) {
            if (this.wifiState != state) {
                this.wifiState = state;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h);
            if (s <= 0f) return;
            float cx = w / 2f;
            float cy = h / 2f;
            strokePaint.setColor(Color.WHITE);
            strokePaint.setStrokeWidth(s * 0.07f);
            fillPaint.setColor(Color.WHITE);

            if (type == ICON_TV) {
                rect.set(cx - s * 0.30f, cy - s * 0.22f, cx + s * 0.30f, cy + s * 0.16f);
                canvas.drawRoundRect(rect, s * 0.06f, s * 0.06f, strokePaint);
                canvas.drawLine(cx, cy + s * 0.16f, cx, cy + s * 0.26f, strokePaint);
                canvas.drawLine(cx - s * 0.16f, cy + s * 0.26f, cx + s * 0.16f, cy + s * 0.26f, strokePaint);
            } else if (type == ICON_YOUTUBE) {
                path.reset();
                path.moveTo(cx - s * 0.14f, cy - s * 0.20f);
                path.lineTo(cx + s * 0.22f, cy);
                path.lineTo(cx - s * 0.14f, cy + s * 0.20f);
                path.close();
                canvas.drawPath(path, fillPaint);
            } else if (type == ICON_PLAY) {
                rect.set(cx - s * 0.22f, cy - s * 0.08f, cx + s * 0.22f, cy + s * 0.26f);
                canvas.drawRoundRect(rect, s * 0.05f, s * 0.05f, strokePaint);
                rect.set(cx - s * 0.12f, cy - s * 0.26f, cx + s * 0.12f, cy + s * 0.06f);
                canvas.drawArc(rect, 180f, 180f, false, strokePaint);
            } else if (type == ICON_SETTINGS) {
                strokePaint.setStrokeWidth(s * 0.09f);
                canvas.drawCircle(cx, cy, s * 0.18f, strokePaint);
                strokePaint.setStrokeWidth(s * 0.08f);
                for (int i = 0; i < 8; i++) {
                    double angle = Math.toRadians(i * 45.0);
                    float x1 = cx + (float) (Math.cos(angle) * s * 0.18f);
                    float y1 = cy + (float) (Math.sin(angle) * s * 0.18f);
                    float x2 = cx + (float) (Math.cos(angle) * s * 0.30f);
                    float y2 = cy + (float) (Math.sin(angle) * s * 0.30f);
                    canvas.drawLine(x1, y1, x2, y2, strokePaint);
                }
            } else if (type == ICON_WALLPAPER) {
                rect.set(cx - s * 0.28f, cy - s * 0.20f, cx + s * 0.28f, cy + s * 0.20f);
                canvas.drawRoundRect(rect, s * 0.05f, s * 0.05f, strokePaint);
                path.reset();
                path.moveTo(cx - s * 0.20f, cy + s * 0.14f);
                path.lineTo(cx - s * 0.05f, cy - s * 0.03f);
                path.lineTo(cx + s * 0.06f, cy + s * 0.08f);
                path.lineTo(cx + s * 0.14f, cy + s * 0.00f);
                path.lineTo(cx + s * 0.21f, cy + s * 0.14f);
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawCircle(cx + s * 0.12f, cy - s * 0.09f, s * 0.045f, fillPaint);
            } else if (type == ICON_WIFI) {
                int color = (wifiState == WIFI_DISCONNECTED)
                    ? Color.parseColor("#94A3B8")
                    : Color.WHITE;
                strokePaint.setColor(color);
                fillPaint.setColor(color);
                strokePaint.setStrokeWidth(s * 0.075f);
                float oy = cy + s * 0.19f;
                float[] radii = {s * 0.17f, s * 0.30f, s * 0.43f};
                for (float r : radii) {
                    rect.set(cx - r, oy - r, cx + r, oy + r);
                    canvas.drawArc(rect, 225f, 90f, false, strokePaint);
                }
                canvas.drawCircle(cx, oy, s * 0.058f, fillPaint);
                if (wifiState == WIFI_CONNECTED) {
                    accentPaint.setStyle(Paint.Style.FILL);
                    accentPaint.setColor(Color.parseColor("#22C55E"));
                    canvas.drawCircle(cx + s * 0.29f, cy + s * 0.22f, s * 0.09f, accentPaint);
                } else if (wifiState == WIFI_DISCONNECTED) {
                    accentPaint.setStyle(Paint.Style.STROKE);
                    accentPaint.setStrokeWidth(s * 0.08f);
                    accentPaint.setColor(Color.parseColor("#EF4444"));
                    canvas.drawLine(cx - s * 0.28f, cy + s * 0.28f, cx + s * 0.28f, cy - s * 0.28f, accentPaint);
                }
            } else if (type == ICON_REMOTE) {
                strokePaint.setStrokeWidth(s * 0.068f);
                rect.set(cx - s * 0.19f, cy - s * 0.34f, cx + s * 0.19f, cy + s * 0.34f);
                canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, strokePaint);
                canvas.drawCircle(cx, cy - s * 0.20f, s * 0.038f, fillPaint);
                strokePaint.setStrokeWidth(s * 0.055f);
                canvas.drawCircle(cx, cy - s * 0.02f, s * 0.09f, strokePaint);
                canvas.drawCircle(cx - s * 0.065f, cy + s * 0.15f, s * 0.03f, fillPaint);
                canvas.drawCircle(cx + s * 0.065f, cy + s * 0.15f, s * 0.03f, fillPaint);
                canvas.drawCircle(cx - s * 0.065f, cy + s * 0.24f, s * 0.03f, fillPaint);
                canvas.drawCircle(cx + s * 0.065f, cy + s * 0.24f, s * 0.03f, fillPaint);
            } else if (type == ICON_QR) {
                strokePaint.setStrokeWidth(s * 0.065f);
                float q = s * 0.11f;
                rect.set(cx - s * 0.28f, cy - s * 0.28f, cx - s * 0.05f, cy - s * 0.05f);
                canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, strokePaint);
                rect.set(cx + s * 0.05f, cy - s * 0.28f, cx + s * 0.28f, cy - s * 0.05f);
                canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, strokePaint);
                rect.set(cx - s * 0.28f, cy + s * 0.05f, cx - s * 0.05f, cy + s * 0.28f);
                canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, strokePaint);
                canvas.drawRect(cx + s * 0.05f, cy + s * 0.05f, cx + s * 0.05f + q, cy + s * 0.05f + q, fillPaint);
                canvas.drawRect(cx + s * 0.18f, cy + s * 0.18f, cx + s * 0.18f + q, cy + s * 0.18f + q, fillPaint);
                canvas.drawRect(cx + s * 0.19f, cy + s * 0.05f, cx + s * 0.28f, cy + s * 0.13f, fillPaint);
                canvas.drawRect(cx + s * 0.05f, cy + s * 0.19f, cx + s * 0.13f, cy + s * 0.28f, fillPaint);
            } else if (type == ICON_SCREENSAVER) {
                float r = s * 0.30f;
                rect.set(cx - r, cy - r, cx + r, cy + r);
                path.reset();
                path.addArc(rect, 295f, -230f);
                path.quadTo(cx - r * 1.05f, cy, cx + r * 0.423f, cy - r * 0.906f);
                path.close();
                canvas.drawPath(path, fillPaint);
                canvas.drawCircle(cx + r * 0.72f, cy - r * 0.48f, s * 0.055f, fillPaint);
            } else if (type == ICON_SPEAKER) {
                path.reset();
                path.moveTo(cx - s * 0.30f, cy - s * 0.12f);
                path.lineTo(cx - s * 0.13f, cy - s * 0.12f);
                path.lineTo(cx + s * 0.04f, cy - s * 0.28f);
                path.lineTo(cx + s * 0.04f, cy + s * 0.28f);
                path.lineTo(cx - s * 0.13f, cy + s * 0.12f);
                path.lineTo(cx - s * 0.30f, cy + s * 0.12f);
                path.close();
                canvas.drawPath(path, fillPaint);
                strokePaint.setStrokeWidth(s * 0.07f);
                float r1 = s * 0.15f;
                rect.set(cx + s * 0.04f - r1, cy - r1, cx + s * 0.04f + r1, cy + r1);
                canvas.drawArc(rect, -55f, 110f, false, strokePaint);
                float r2 = s * 0.27f;
                rect.set(cx + s * 0.04f - r2, cy - r2, cx + s * 0.04f + r2, cy + r2);
                canvas.drawArc(rect, -55f, 110f, false, strokePaint);
            }
        }
    }

    // Qo'shimcha kutubxonasiz ishlaydigan QR-kod generatori (Version 3-L, 29x29)
    private static class QrGenerator {
        private static final int SIZE = 29;
        private static final int DATA_LEN = 55;
        private static final int EC_LEN = 15;
        private static final int FMT_L_MASK0 = 0x77C4;

        static Bitmap encode(String text, int pixelSize) {
            try {
                byte[] raw;
                try {
                    raw = text.getBytes("UTF-8");
                } catch (Exception e) {
                    raw = text.getBytes();
                }
                int len = Math.min(raw.length, DATA_LEN - 2);

                int[] data = new int[DATA_LEN];
                int bitPos = 0;
                bitPos = writeBits(data, bitPos, 0x4, 4);
                bitPos = writeBits(data, bitPos, len, 8);
                for (int i = 0; i < len; i++) {
                    bitPos = writeBits(data, bitPos, raw[i] & 0xFF, 8);
                }
                int term = Math.min(4, DATA_LEN * 8 - bitPos);
                bitPos = writeBits(data, bitPos, 0, term);
                int bytePos = (bitPos + 7) >> 3;
                int padIdx = 0;
                while (bytePos < DATA_LEN) {
                    data[bytePos++] = ((padIdx & 1) == 0) ? 0xEC : 0x11;
                    padIdx++;
                }

                int[] ec = computeEcc(data);
                int[] codewords = new int[DATA_LEN + EC_LEN];
                System.arraycopy(data, 0, codewords, 0, DATA_LEN);
                System.arraycopy(ec, 0, codewords, DATA_LEN, EC_LEN);

                boolean[][] modules = new boolean[SIZE][SIZE];
                boolean[][] isFunc = new boolean[SIZE][SIZE];

                placeFinder(modules, isFunc, 0, 0);
                placeFinder(modules, isFunc, 0, SIZE - 7);
                placeFinder(modules, isFunc, SIZE - 7, 0);

                for (int dr = -2; dr <= 2; dr++) {
                    for (int dc = -2; dc <= 2; dc++) {
                        int r = 22 + dr;
                        int c = 22 + dc;
                        isFunc[r][c] = true;
                        modules[r][c] = (Math.max(Math.abs(dr), Math.abs(dc)) != 1);
                    }
                }

                for (int i = 8; i < SIZE - 8; i++) {
                    isFunc[6][i] = true;
                    modules[6][i] = ((i & 1) == 0);
                    isFunc[i][6] = true;
                    modules[i][6] = ((i & 1) == 0);
                }

                isFunc[SIZE - 8][8] = true;
                modules[SIZE - 8][8] = true;

                for (int i = 0; i <= 5; i++) {
                    isFunc[8][i] = true;
                    modules[8][i] = ((FMT_L_MASK0 >> (14 - i)) & 1) != 0;
                }
                isFunc[8][7] = true;
                modules[8][7] = ((FMT_L_MASK0 >> 8) & 1) != 0;
                isFunc[8][8] = true;
                modules[8][8] = ((FMT_L_MASK0 >> 7) & 1) != 0;
                isFunc[7][8] = true;
                modules[7][8] = ((FMT_L_MASK0 >> 6) & 1) != 0;
                for (int i = 0; i <= 5; i++) {
                    isFunc[5 - i][8] = true;
                    modules[5 - i][8] = ((FMT_L_MASK0 >> (5 - i)) & 1) != 0;
                }

                for (int i = 0; i <= 6; i++) {
                    isFunc[SIZE - 1 - i][8] = true;
                    modules[SIZE - 1 - i][8] = ((FMT_L_MASK0 >> (14 - i)) & 1) != 0;
                }
                for (int i = 0; i <= 7; i++) {
                    isFunc[8][SIZE - 8 + i] = true;
                    modules[8][SIZE - 8 + i] = ((FMT_L_MASK0 >> (7 - i)) & 1) != 0;
                }

                int totalBits = codewords.length * 8;
                int bitIdx = 0;
                boolean up = true;
                for (int right = SIZE - 1; right >= 1; right -= 2) {
                    if (right == 6) right = 5;
                    for (int step = 0; step < SIZE; step++) {
                        int r = up ? (SIZE - 1 - step) : step;
                        for (int colOffset = 0; colOffset < 2; colOffset++) {
                            int c = right - colOffset;
                            if (!isFunc[r][c]) {
                                boolean dark = false;
                                if (bitIdx < totalBits) {
                                    dark = ((codewords[bitIdx >> 3] >> (7 - (bitIdx & 7))) & 1) != 0;
                                    bitIdx++;
                                }
                                if (((r + c) & 1) == 0) {
                                    dark = !dark;
                                }
                                modules[r][c] = dark;
                            }
                        }
                    }
                    up = !up;
                }

                int quiet = 4;
                int total = SIZE + quiet * 2;
                int scale = Math.max(4, pixelSize / total);
                int bmpSize = total * scale;

                Bitmap bmp = Bitmap.createBitmap(bmpSize, bmpSize, Bitmap.Config.RGB_565);
                Canvas canvas = new Canvas(bmp);
                canvas.drawColor(Color.WHITE);
                Paint p = new Paint();
                p.setColor(Color.BLACK);
                p.setAntiAlias(false);

                for (int r = 0; r < SIZE; r++) {
                    for (int c = 0; c < SIZE; c++) {
                        if (modules[r][c]) {
                            int left = (c + quiet) * scale;
                            int top = (r + quiet) * scale;
                            canvas.drawRect(left, top, left + scale, top + scale, p);
                        }
                    }
                }
                return bmp;
            } catch (Exception e) {
                return null;
            }
        }

        private static int writeBits(int[] buf, int bitPos, int value, int count) {
            for (int i = count - 1; i >= 0; i--) {
                if (((value >> i) & 1) != 0) {
                    buf[bitPos >> 3] |= (1 << (7 - (bitPos & 7)));
                }
                bitPos++;
            }
            return bitPos;
        }

        private static void placeFinder(boolean[][] modules, boolean[][] isFunc, int top, int left) {
            for (int dr = -1; dr <= 7; dr++) {
                for (int dc = -1; dc <= 7; dc++) {
                    int r = top + dr;
                    int c = left + dc;
                    if (r < 0 || r >= SIZE || c < 0 || c >= SIZE) continue;
                    isFunc[r][c] = true;
                    boolean inBox = (dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6);
                    modules[r][c] = inBox && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6
                            || (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4)
                    );
                }
            }
        }

        private static int[] computeEcc(int[] data) {
            int[] exp = new int[512];
            int[] log = new int[256];
            int x = 1;
            for (int i = 0; i < 255; i++) {
                exp[i] = x;
                log[x] = i;
                x <<= 1;
                if ((x & 0x100) != 0) x ^= 0x11D;
            }
            for (int i = 255; i < 512; i++) exp[i] = exp[i - 255];

            int[] gen = new int[EC_LEN + 1];
            gen[0] = 1;
            for (int i = 0; i < EC_LEN; i++) {
                for (int j = i + 1; j >= 1; j--) {
                    int prev = gen[j - 1];
                    if (prev != 0) {
                        gen[j] ^= exp[log[prev] + i];
                    }
                }
            }

            int[] rem = new int[EC_LEN];
            for (int i = 0; i < DATA_LEN; i++) {
                int factor = (data[i] & 0xFF) ^ rem[0];
                System.arraycopy(rem, 1, rem, 0, EC_LEN - 1);
                rem[EC_LEN - 1] = 0;
                if (factor != 0) {
                    int lf = log[factor];
                    for (int j = 0; j < EC_LEN; j++) {
                        int g = gen[j + 1];
                        if (g != 0) {
                            rem[j] ^= exp[lf + log[g]];
                        }
                    }
                }
            }
            return rem;
        }
    }
}
