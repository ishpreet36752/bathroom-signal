package app.bathroomsignal;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.security.GeneralSecurityException;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfff4f4ea;
    private static final int INK = 0xff182721;
    private static final int MUTED = 0xff43574c;
    private static final int GREEN = 0xff24634f;
    private static final int LIGHT = 0xffe3ebdf;
    private static final int RED = 0xffa43128;
    private static final int PERMISSIONS = 5;
    private static final int SAVE_CSV = 6;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView mode, state, signal, source, outside, inside, message, eventLog, calibrationLog, logStatus;
    private Button start, hallwayButton, bathroomButton, alarmButton, reset, export, clearLog;
    private LinearLayout hero, savedData;
    private TrialLog trialLog;
    private boolean exporting;
    private Button connect;
    private TextView feedStatus, labelStatus;
    private LinearLayout labelPanel;
    private final String[] labels = {"Bathroom", "Hallway", "Other room", "Moving"};
    private final Button[] labelButtons = new Button[labels.length];

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_ALARM);
        trialLog = TrialLog.get(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setFillViewport(true);
        LinearLayout content = column(24);
        scroll.addView(content);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        TextView title = label("Bathroom\nSignal", 43, INK, true);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        add(content, title, 0);
        add(content, label("Test whether your phone can recognize the bathroom doorway.", 16, MUTED, false), 10);

        hero = column(18);
        hero.setBackground(shape(INK, 23));
        add(content, hero, 24);
        mode = label("MONITOR OFF", 12, 0xffafdbbd, true);
        mode.setLetterSpacing(0.12f);
        add(hero, mode, 0);
        state = label("Ready to test", 29, Color.WHITE, true);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, state, 8);
        source = label("", 15, 0xffd4e6d9, false);
        add(hero, source, 6);
        signal = label("", 15, 0xffd4e6d9, false);
        add(hero, signal, 12);
        start = button("Start silent trial", true);
        start.setOnClickListener(view -> {
            if (MonitorService.active == null) requestStart();
            else stopService(new Intent(this, MonitorService.class));
        });
        add(content, start, 12);
        connect = button("Connect to PC", false);
        connect.setOnClickListener(view -> {
            if (LiveFeed.current() == null) enterPairingLink();
            else LiveFeed.disconnect();
            render();
        });
        add(content, connect, 8);
        feedStatus = label("", 14, MUTED, false);
        add(content, feedStatus, 6);
        labelPanel = column(0);
        add(content, labelPanel, 12);
        labelStatus = label("", 17, INK, true);
        add(labelPanel, labelStatus, 0);
        for (int i = 0; i < labels.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            add(labelPanel, row, 8);
            for (int j = i; j < i + 2; j++) {
                String value = labels[j];
                Button choice = button(value, false);
                labelButtons[j] = choice;
                choice.setOnClickListener(view -> {
                    MonitorService service = MonitorService.active;
                    if (service != null) service.setUserLabel(value.equals(service.userLabel()) ? "" : value);
                    render();
                });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
                if (j > i) params.leftMargin = dp(8);
                row.addView(choice, params);
            }
        }
        add(labelPanel, label("Tap where you actually are. Tap the same label again to clear it.", 14, MUTED, false), 8);
        Button savedDataButton = button("Saved data & export", false);
        savedDataButton.setOnClickListener(view -> scroll.smoothScrollTo(0, savedData.getTop()));
        add(content, savedDataButton, 8);

        add(content, label("Calibrate the doorway", 24, INK, true), 27);
        add(content, label("Keep the phone in its usual position. Stay on one side while each 18-second sample runs.", 15, MUTED, false), 7);
        LinearLayout card = column(16);
        card.setBackground(shape(Color.WHITE, 19));
        add(content, card, 13);
        add(card, label("Hallway", 18, INK, true), 0);
        outside = label("", 14, MUTED, false);
        add(card, outside, 4);
        hallwayButton = button("Sample hallway", false);
        hallwayButton.setOnClickListener(view -> sample(false));
        add(card, hallwayButton, 8);
        View divider = new View(this);
        divider.setBackgroundColor(LIGHT);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.setMargins(0, dp(15), 0, dp(14));
        card.addView(divider, dividerParams);
        add(card, label("Bathroom", 18, INK, true), 0);
        inside = label("", 14, MUTED, false);
        add(card, inside, 4);
        bathroomButton = button("Sample bathroom", false);
        bathroomButton.setOnClickListener(view -> sample(true));
        add(card, bathroomButton, 8);
        message = label("", 15, MUTED, false);
        add(content, message, 14);
        alarmButton = button("Enable loud alarm", false);
        alarmButton.setOnClickListener(view -> toggleAlarm());
        add(content, alarmButton, 12);
        savedData = column(0);
        add(content, savedData, 27);
        add(savedData, label("Saved data", 24, INK, true), 0);
        export = button("Export CSV", true);
        export.setOnClickListener(view -> chooseCsvFile());
        add(savedData, export, 10);
        add(savedData, label("Includes Wi-Fi readings and precise coordinates when available. You choose where to save it and who to share it with.",
                14, MUTED, false), 8);
        logStatus = label("", 14, RED, false);
        add(savedData, logStatus, 8);
        add(savedData, label("Recent detections", 20, INK, true), 18);
        eventLog = label("", 15, MUTED, false);
        add(savedData, eventLog, 8);
        add(savedData, label("Recent calibrations", 20, INK, true), 18);
        calibrationLog = label("", 15, MUTED, false);
        add(savedData, calibrationLog, 8);
        clearLog = button("Clear recorded history", false);
        clearLog.setOnClickListener(view -> confirmClearLog());
        add(savedData, clearLog, 16);
        reset = button("Clear saved calibration", false);
        reset.setOnClickListener(view -> new AlertDialog.Builder(this)
                .setTitle("Clear both samples?")
                .setMessage("You’ll need to sample the hallway and bathroom again.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    if (MonitorService.active != null) MonitorService.active.clearCalibration();
                }).show());
        add(content, reset, 22);
        render();
        if (savedInstanceState == null) handleLink(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleLink(intent);
    }

    private void handleLink(Intent intent) {
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null) {
            confirmPairing(intent.getDataString());
        }
    }

    private void enterPairingLink() {
        EditText field = new EditText(this);
        field.setHint("bathroomsignal://pair/…");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this).setTitle("Connect to PC")
                .setMessage("Paste the pairing link from the PC dashboard, or scan its QR code with your camera.")
                .setView(field).setNegativeButton("Cancel", null)
                .setPositiveButton("Continue", (dialog, which) -> confirmPairing(field.getText().toString())).show();
    }

    private void confirmPairing(String link) {
        String address = LiveFeed.addressOf(link);
        if (address == null) {
            new AlertDialog.Builder(this).setTitle("Check the pairing link")
                    .setMessage("Copy the full link from the current PC dashboard.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Send live readings to " + address + "?")
                .setMessage("New readings, including precise coordinates when available, your labels and app detections will be saved on this PC. Disconnect to stop sending.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect", (dialog, which) -> {
                    try {
                        LiveFeed.connect(link);
                    } catch (GeneralSecurityException error) {
                        new AlertDialog.Builder(this).setTitle("Connection failed")
                                .setPositiveButton("OK", null).show();
                    }
                    render();
                }).show();
    }

    private void requestStart() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(permissions(), PERMISSIONS);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !getPreferences(0).getBoolean("askedForNotifications", false)) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, PERMISSIONS);
            return;
        }
        launchMonitor();
    }

    private String[] permissions() {
        if (Build.VERSION.SDK_INT >= 33 && !getPreferences(0).getBoolean("askedForNotifications", false)) {
            return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS};
        }
        return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION};
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != PERMISSIONS || results.length == 0) return;
        for (String permission : permissions) {
            if (Manifest.permission.POST_NOTIFICATIONS.equals(permission)) {
                getPreferences(0).edit().putBoolean("askedForNotifications", true).apply();
            }
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            launchMonitor();
        } else {
            new AlertDialog.Builder(this).setTitle("Precise location is needed for this trial")
                    .setMessage("In app settings, allow Location while using the app and turn on Use precise location.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("App settings", (dialog, which) -> startActivity(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                    .show();
        }
    }

    private void launchMonitor() {
        if (!getSystemService(LocationManager.class).isLocationEnabled()) {
            new AlertDialog.Builder(this).setTitle("Turn on Location")
                    .setMessage("Android needs Location on to identify the connected Wi-Fi access point.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Location settings", (dialog, which) ->
                            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))).show();
            return;
        }
        try {
            MonitorService.startError = "";
            startForegroundService(new Intent(this, MonitorService.class));
        } catch (RuntimeException error) {
            MonitorService.startError = "Could not start monitoring. Try again from this screen.";
        }
    }

    private void sample(boolean bathroom) {
        MonitorService service = MonitorService.active;
        if (service != null) service.startCapture(bathroom);
        render();
    }

    private void toggleAlarm() {
        MonitorService service = MonitorService.active;
        if (service == null) return;
        if (service.view().alarmEnabled()) {
            service.enableAlarm(false);
            render();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Enable the loud alarm?")
                .setMessage("Enable it after testing both directions in silent mode. A confirmed entry starts the sound, which loops until a confirmed exit or until you turn the alarm off.")
                .setNegativeButton("Stay silent", null)
                .setPositiveButton("Enable alarm", (dialog, which) -> {
                    if (MonitorService.active != null) MonitorService.active.enableAlarm(true);
                    render();
                }).show();
    }

    private void chooseCsvFile() {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                .putExtra(Intent.EXTRA_TITLE, "bathroom-signal-" + LocalDate.now() + ".csv"), SAVE_CSV);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE_CSV || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        exporting = true;
        render();
        trialLog.export(uri, success -> runOnUiThread(() -> {
            exporting = false;
            if (isFinishing() || isDestroyed()) return;
            render();
            if (success) {
                new AlertDialog.Builder(this).setTitle("CSV saved")
                        .setNegativeButton("Done", null)
                        .setPositiveButton("Share CSV", (dialog, which) -> shareCsv(uri)).show();
            } else {
                new AlertDialog.Builder(this).setTitle("Couldn’t write the CSV")
                        .setMessage("Try exporting to a different folder.")
                        .setPositiveButton("OK", null).show();
            }
        }));
    }

    private void shareCsv(Uri uri) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(ClipData.newRawUri("Bathroom Signal CSV", uri));
        startActivity(Intent.createChooser(share, "Share Bathroom Signal CSV"));
    }

    private void confirmClearLog() {
        new AlertDialog.Builder(this).setTitle("Clear recorded history?")
                .setMessage("This deletes recorded detections and measurements from the app. Your current calibration and exported files stay available.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> trialLog.clear(success -> runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    render();
                    if (!success) new AlertDialog.Builder(this).setTitle("Couldn’t clear history")
                            .setPositiveButton("OK", null).show();
                }))).show();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        handler.post(refresh);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(refresh);
        super.onStop();
    }

    private void render() {
        MonitorService.View snapshot = MonitorService.active == null ? null : MonitorService.active.view();
        boolean running = snapshot != null;
        Detector.Anchor a = running ? snapshot.inside() : MonitorService.load(this, true);
        Detector.Anchor b = running ? snapshot.outside() : MonitorService.load(this, false);
        boolean ready = Detector.useWifi(a, b) || Detector.useLocation(a, b);
        boolean armed = running && snapshot.alarmEnabled();
        boolean sounding = running && snapshot.alarming();
        int seconds = running ? snapshot.captureSeconds() : -1;
        boolean isSampling = seconds >= 0;
        set(mode, armed ? "ALARM ARMED" : running ? "SILENT TRIAL" : "MONITOR OFF");
        String headline = "Ready to test";
        if (running) {
            headline = isSampling ? "Sampling · " + seconds + "s" : switch (snapshot.zone()) {
                case INSIDE -> sounding ? "Alarm sounding" : "Inside bathroom";
                case OUTSIDE -> "Outside bathroom";
                case UNKNOWN -> "Waiting for detection";
            };
        }
        set(state, headline);
        int heroColor = sounding ? RED : INK;
        if (!Integer.valueOf(heroColor).equals(hero.getTag())) {
            hero.setBackground(shape(heroColor, 23));
            hero.setTag(heroColor);
        }
        set(source, running ? snapshot.source() : "Connect to your home Wi-Fi to begin.");
        Detector.Wifi wifi = running ? snapshot.reading().wifi() : null;
        Detector.Fix fix = running ? snapshot.reading().fix() : null;
        set(signal, running ? (wifi == null ? "Wi-Fi —" : "Wi-Fi " + wifi.dbm() + " dBm")
                + (fix == null ? "    ·    Location —" : "    ·    Location ±" + Math.round(fix.accuracy()) + " m") : "");
        signal.setVisibility(running ? View.VISIBLE : View.GONE);
        set(start, running ? "Stop monitoring" : "Start silent trial");
        LiveFeed feed = LiveFeed.current();
        set(connect, feed == null ? "Connect to PC" : "Disconnect PC");
        set(feedStatus, feed == null ? "Readings stay on this phone." : feed.status());
        labelPanel.setVisibility(running && !isSampling ? View.VISIBLE : View.GONE);
        String selected = running ? MonitorService.active.userLabel() : "";
        set(labelStatus, selected.isEmpty() ? "Label your location" : "Your label · " + selected);
        for (int i = 0; i < labels.length; i++) {
            Button choice = labelButtons[i];
            boolean active = labels[i].equals(selected);
            if (active != choice.isSelected()) {
                choice.setSelected(active);
                choice.setTextColor(active ? Color.WHITE : INK);
                choice.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3558826b),
                        shape(active ? GREEN : LIGHT, 14), null));
            }
        }
        set(outside, describe(b));
        set(inside, describe(a));
        boolean canSample = running && !isSampling && !armed;
        enabled(hallwayButton, canSample);
        enabled(bathroomButton, canSample);
        enabled(reset, canSample && (a != null || b != null));
        enabled(alarmButton, running && !isSampling && (ready || armed));
        set(alarmButton, armed ? "Turn alarm off" : "Enable loud alarm");
        String status = !running && !MonitorService.startError.isEmpty() ? MonitorService.startError
                : running && !snapshot.message().isEmpty() ? snapshot.message() + "\n" + quality(a, b)
                : quality(a, b);
        set(message, status);
        TrialLog.Snapshot saved = trialLog.snapshot();
        set(eventLog, saved.detections().isEmpty() ? "No detections saved yet." : saved.detections());
        set(calibrationLog, saved.calibrations().isEmpty() ? "No calibration history saved yet." : saved.calibrations());
        logStatus.setVisibility(saved.writeFailed() ? View.VISIBLE : View.GONE);
        set(logStatus, "Some readings couldn’t be saved. Check your phone’s available storage.");
        set(export, exporting ? "Exporting…" : "Export CSV");
        enabled(export, saved.hasData() && !exporting);
        enabled(clearLog, saved.hasData() && !running && !exporting);
    }

    private String quality(Detector.Anchor a, Detector.Anchor b) {
        if (a == null || b == null) return "Save both samples, then try crossing the doorway in silent mode.";
        boolean wifi = Detector.useWifi(a, b), location = Detector.useLocation(a, b);
        if (wifi && location) return "Both signals separated during calibration. Walk in and out to verify.";
        if (wifi) return "Wi-Fi separated during calibration. Location is too broad for this doorway. Walk in and out to verify.";
        if (location) return "Location separated during calibration. Wi-Fi is inconclusive. Walk in and out to verify.";
        if (!a.accessPoint().equals(b.accessPoint())) return "The samples used different Wi-Fi radios. Try sampling both on the same radio.";
        return "The readings overlap. Try fresh samples before enabling sound.";
    }

    private String describe(Detector.Anchor sample) {
        if (sample == null) return "No sample yet";
        String wifi = String.format(Locale.getDefault(), "%d to %d dBm", sample.low(), sample.high());
        return wifi + (sample.fix() == null ? "  ·  No fresh location fix"
                : "  ·  Location ±" + Math.round(sample.fix().accuracy()) + " m");
    }

    private void set(TextView label, String value) {
        if (!value.contentEquals(label.getText())) label.setText(value);
    }

    private void enabled(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.58f);
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private Button button(String title, boolean primary) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(50));
        button.setTextColor(primary ? Color.WHITE : INK);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3558826b),
                shape(primary ? GREEN : LIGHT, 14), null));
        return button;
    }

    private LinearLayout column(int padding) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(padding);
        layout.setPadding(inset, inset, inset, inset);
        return layout;
    }

    private void add(LinearLayout parent, View view, int marginTop) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(marginTop);
        parent.addView(view, params);
    }

    private GradientDrawable shape(int color, int corner) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(corner));
        return background;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
