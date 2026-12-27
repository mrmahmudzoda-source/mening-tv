package uz.meningtv.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_PICK_IMAGE = 101;
    private static final int ICON_TV = 1;
    private static final int ICON_YOUTUBE = 2;
    private static final int ICON_PLAY = 3;
    private static final int ICON_SETTINGS = 4;
    private static final int ICON_WALLPAPER = 5;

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
    private View firstTile;

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClock();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0D1B2A"));

        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);bgImage.setImageResource(R.drawable.bg_nature);
        
        
        root.addView(bgImage, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        View scrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{
                Color.parseColor("#88000000"),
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
        content.setPadding(dp(36), dp(28), dp(36), dp(30));
        root.addView(content, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        clockText = new TextView(this);
        clockText.setTextColor(Color.WHITE);
        clockText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 52);
        clockText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockText.setShadowLayer(8f, 0f, 2f, Color.argb(180, 0, 0, 0));
        header.addView(clockText);

        dateText = new TextView(this);
        dateText.setTextColor(Color.parseColor("#E6ECF2"));
        dateText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        dateText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dateText.setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0));
        header.addView(dateText);

        content.addView(header);

        View spacer = new View(this);
        LinearLayout.LayoutParams spacerParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        );
        content.addView(spacer, spacerParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        content.addView(row, rowParams);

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

        setContentView(root);
        loadSavedWallpaper();
        updateClock();
        firstTile.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateClock();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, filter);
        if (getCurrentFocus() == null && firstTile != null) {
            firstTile.requestFocus();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(timeReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        // Bosh ekranda Back tugmasi ilovadan chiqarmaydi
    }

    private void updateClock() {
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        clockText.setText(String.format(Locale.US, "%02d:%02d", hour, minute));

        int dow = cal.get(Calendar.DAY_OF_WEEK) - 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int month = cal.get(Calendar.MONTH);
        int year = cal.get(Calendar.YEAR);

        String dayName = (dow >= 0 && dow < WEEKDAYS.length) ? WEEKDAYS[dow] : "";
        String monthName = (month >= 0 && month < MONTHS.length) ? MONTHS[month] : "";
        dateText.setText(dayName + ", " + day + "-" + monthName + " " + year);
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
                                bgImage.setImageDrawable(null);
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
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h);
            if (s <= 0f) return;
            float cx = w / 2f;
            float cy = h / 2f;
            strokePaint.setStrokeWidth(s * 0.07f);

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
            }
        }
    }
}
