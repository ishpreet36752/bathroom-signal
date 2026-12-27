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
    private boolean armOnStart;
    private boolean learning;
    private Button learn;
    private String learningStatus = "";
    private Calibrations savedCalibrations;
    private LinearLayout setup, tools;
    private Button setupButton, toolsButton;
    private TextView bands;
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

        TextView title = label("Bathroom Signal", 36, INK, true);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        add(content, title, 0);
        add(content, label("Leave your phone outside. The alarm sounds inside and stops when you leave.", 16, MUTED, false), 10);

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
            if (MonitorService.active == null) {
                armOnStart = false;
                requestStart();
            }
            else stopService(new Intent(this, MonitorService.class));
        });
        alarmButton = button("Arm alarm", true);
        alarmButton.setOnClickListener(view -> toggleAlarm());
        add(content, alarmButton, 12);
        add(content, start, 8);
        bands = label("", 15, MUTED, false);
        add(content, bands, 12);
        setupButton = button("Doorway setup", false);
        add(content, setupButton, 12);
        setup = column(0);
        add(content, setup, 0);
        setupButton.setOnClickListener(view -> {
            boolean open = setup.getVisibility() != View.VISIBLE;
            setup.setVisibility(open ? View.VISIBLE : View.GONE);
            setupButton.setText(open ? "Hide doorway setup" : "Doorway setup");
        });
        add(setup, label("Calibrate the doorway", 24, INK, true), 14);
        learn = button("Use saved trials", false);
        learn.setOnClickListener(view -> learnFromTrials());
        add(setup, learn, 8);
        add(setup, label("Use your hallway and bathroom labels to fill missing Wi-Fi bands. Stop monitoring first.", 14, MUTED, false), 6);
        add(setup, label("Stand just outside for the hallway sample, then inside for the bathroom sample. Each takes 18 seconds. Repeat for each Wi-Fi band your phone uses.", 15, MUTED, false), 7);
        LinearLayout card = column(16);
        card.setBackground(shape(Color.WHITE, 19));
        add(setup, card, 13);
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
        add(setup, message, 14);
        toolsButton = button("Testing & saved data", false);
        add(content, toolsButton, 8);
        tools = column(0);
        add(content, tools, 0);
        toolsButton.setOnClickListener(view -> {
            boolean open = tools.getVisibility() != View.VISIBLE;
            tools.setVisibility(open ? View.VISIBLE : View.GONE);
            toolsButton.setText(open ? "Hide testing tools" : "Testing & saved data");
        });
        connect = button("Connect to PC", false);
        connect.setOnClickListener(view -> {
            if (LiveFeed.current() == null) enterPairingLink();
            else LiveFeed.disconnect();
            render();
        });
        add(tools, connect, 8);
        feedStatus = label("", 14, MUTED, false);
        add(tools, feedStatus, 6);
        labelPanel = column(0);
        add(tools, labelPanel, 12);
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
        savedData = column(0);
        add(tools, savedData, 27);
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
                .setTitle("Clear all doorway samples?")
                .setMessage("You’ll need to sample the hallway and bathroom again on each Wi-Fi band.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    if (MonitorService.active != null) MonitorService.active.clearCalibration();
                }).show());
        add(setup, reset, 22);
        savedCalibrations = MonitorService.loadCalibrations(this);
        boolean showTools = LiveFeed.current() != null;
        tools.setVisibility(showTools ? View.VISIBLE : View.GONE);
        if (showTools) toolsButton.setText("Hide testing tools");
        boolean showSetup = !savedCalibrations.hasReadyPair() && !showTools;
        setup.setVisibility(showSetup ? View.VISIBLE : View.GONE);
        if (showSetup) setupButton.setText("Hide doorway setup");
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
            startForegroundService(new Intent(this, MonitorService.class).putExtra("arm", armOnStart));
        } catch (RuntimeException error) {
            MonitorService.startError = "Could not start monitoring. Try again from this screen.";
        }
    }

    private void learnFromTrials() {
        if (learning || MonitorService.active != null) return;
        learning = true;
        render();
        trialLog.learnDoorway(profiles -> runOnUiThread(() -> {
            learning = false;
            if (isDestroyed() || isFinishing()) return;
            if (profiles == null) {
                learningStatus = "Couldn’t read saved trials. Try again.";
            } else if (MonitorService.active != null) {
                learningStatus = "Stop monitoring and try again.";
            } else if (profiles.isEmpty()) {
                learningStatus = "No clear pair yet. Sample both sides on the same band.";
            } else {
                int added = MonitorService.useSavedTrials(this, profiles);
                savedCalibrations = MonitorService.loadCalibrations(this);
                learningStatus = added == 0 ? "Your matching bands are already set up."
                        : "Saved " + added + (added == 1 ? " new profile. " : " new profiles. ")
                                + "Test a silent walk before arming.";
            }
            render();
        }));
    }

    private void sample(boolean bathroom) {
        MonitorService service = MonitorService.active;
        if (service != null) service.startCapture(bathroom);
        render();
    }

    private void toggleAlarm() {
        MonitorService service = MonitorService.active;
        if (service != null && service.view().alarmEnabled()) {
            service.enableAlarm(false);
            render();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Enable the loud alarm?")
                .setMessage("Test both directions in silent mode first. A confirmed entry starts the sound. It loops until a confirmed exit or until you turn the alarm off. If your phone switches to an uncalibrated band, use Stop monitoring to silence it.")
                .setNegativeButton("Stay silent", null)
                .setPositiveButton("Enable alarm", (dialog, which) -> {
                    if (MonitorService.active != null) MonitorService.active.enableAlarm(true);
                    else {
                        armOnStart = true;
                        requestStart();
                    }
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
        if (running) savedCalibrations = snapshot.calibrations();
        Detector.Anchor a = running ? snapshot.pair().inside() : MonitorService.load(this, true);
        Detector.Anchor b = running ? snapshot.pair().outside() : MonitorService.load(this, false);
        boolean ready = running ? snapshot.pair().ready() : savedCalibrations.hasReadyPair();
        boolean armed = running && snapshot.alarmEnabled();
        boolean sounding = running && snapshot.alarming();
        int seconds = running ? snapshot.captureSeconds() : -1;
        boolean isSampling = seconds >= 0;
        set(mode, armed ? "ALARM ARMED" : running ? "SILENT TRIAL" : "MONITOR OFF");
        String headline = ready ? "Ready to arm" : "Set up your doorway";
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
        set(source, running ? snapshot.source() : !MonitorService.startError.isEmpty() ? MonitorService.startError
                : ready ? "Start the alarm or try a silent walk." : "Start a silent trial to save your samples.");
        Detector.Wifi wifi = running ? snapshot.reading().wifi() : null;
        Detector.Fix fix = running ? snapshot.reading().fix() : null;
        set(signal, running ? (wifi == null ? "Wi-Fi —" : Calibrations.band(wifi.accessPoint()) + " · " + wifi.dbm() + " dBm")
                + (fix == null ? "    ·    Location —" : "    ·    Location ±" + Math.round(fix.accuracy()) + " m") : "");
        signal.setVisibility(running ? View.VISIBLE : View.GONE);
        set(start, running ? "Stop monitoring" : "Start silent trial");
        enabled(start, !learning);
        enabled(learn, !running && !learning && trialLog.snapshot().hasData());
        set(learn, learning ? "Reading saved trials…" : "Use saved trials");
        set(bands, savedCalibrations.summary());
        bands.setVisibility(savedCalibrations.hasSamples() ? View.VISIBLE : View.GONE);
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
        enabled(reset, canSample && savedCalibrations.hasSamples());
        enabled(alarmButton, !learning && !isSampling && (ready || armed));
        alarmButton.setVisibility(ready || armed ? View.VISIBLE : View.GONE);
        set(alarmButton, armed ? "Turn alarm off" : "Arm alarm");
        String status = !running ? (learningStatus.isEmpty() ? "Start a silent trial to view or update the current Wi-Fi samples." : learningStatus)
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
        enabled(clearLog, saved.hasData() && !running && !exporting && !learning);
    }

    private String quality(Detector.Anchor a, Detector.Anchor b) {
        if (a == null && b == null) return "Save both samples on the current Wi-Fi band.";
        if (a == null) return "Sample the bathroom on this Wi-Fi band.";
        if (b == null) return "Sample the hallway on this Wi-Fi band.";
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
