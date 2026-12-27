package app.bathroomsignal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class MonitorService extends Service {
    static final String STOP = "app.bathroomsignal.STOP";
    private static final String CHANNEL = "monitor";
    private static final int NOTIFICATION = 1;
    private static final long POLL_MILLIS = 2_000;
    private static final long CAPTURE_MILLIS = 18_000;
    static MonitorService active;
    static String startError = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Location> locations = new HashMap<>();
    private final LocationListener listen = location -> locations.put(location.getProvider(), location);
    private LocationManager locationManager;
    private WifiManager wifiManager;
    private PowerManager.WakeLock wakeLock;
    private MediaPlayer player;
    private Context app;
    private TrialLog trialLog;
    private String sessionId;
    private Capture capture;
    private Detector detector = new Detector();
    private Calibrations calibrations;
    private String lastRadio;
    private Detector.Reading latest = new Detector.Reading(null, null);
    private Detector.Zone zone = Detector.Zone.UNKNOWN;
    private String source = "Waiting for readings";
    private String message = "";
    private String userLabel = "";
    private boolean alarmEnabled;

    private static final class Capture {
        final boolean bathroom;
        final String id = UUID.randomUUID().toString();
        final long start = SystemClock.elapsedRealtime();
        String accessPoint;
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        int count;
        Detector.Fix bestFix;

        Capture(boolean bathroom) { this.bathroom = bathroom; }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (active != null) return START_NOT_STICKY;
        app = getApplicationContext();
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Bathroom monitoring", NotificationManager.IMPORTANCE_LOW));
            startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            locationManager = getSystemService(LocationManager.class);
            wifiManager = app.getSystemService(WifiManager.class);
            if (!locationManager.isLocationEnabled()) {
                startError = "Turn on Location in Android settings, then try again.";
                stopSelf();
                return START_NOT_STICKY;
            }
            calibrations = loadCalibrations(app);
            alarmEnabled = intent != null && intent.getBooleanExtra("arm", false)
                    && calibrations.hasReadyPair();
            for (String provider : locationManager.getProviders(true)) {
                if (LocationManager.GPS_PROVIDER.equals(provider) || LocationManager.NETWORK_PROVIDER.equals(provider)
                        || "fused".equals(provider)) {
                    locationManager.requestLocationUpdates(provider, 4_000, 0, listen, Looper.getMainLooper());
                }
            }
            wakeLock = getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "BathroomSignal:Reading");
            wakeLock.acquire();
            trialLog = TrialLog.get(app);
            sessionId = UUID.randomUUID().toString();
            log(TrialLog.Kind.MONITOR_STARTED, null, null, null, null, null, null, null);
            active = this;
            handler.post(tick);
        } catch (RuntimeException error) {
            startError = "Monitoring could not start. Check that precise Location is enabled.";
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            Detector.Fix gps = freshFix(locations.get(LocationManager.GPS_PROVIDER), now);
            latest = new Detector.Reading(readWifi(), readLocation(now));
            if (latest.wifi() != null) lastRadio = latest.wifi().accessPoint();
            if (capture != null) {
                log(TrialLog.Kind.CALIBRATION_SAMPLE, capture.id, captureZone(), null, null, latest, gps, null);
                recordCapture();
            } else {
                Calibrations.Pair pair = calibrations.forRadio(lastRadio);
                Detector.Result result = pair.classify(latest);
                source = result.source();
                if (lastRadio != null && (pair.inside() == null || pair.outside() == null)) {
                    source = "Set up " + Calibrations.band(lastRadio) + " to detect this doorway";
                    if (zone != Detector.Zone.UNKNOWN) source += " · Showing the last confirmed state";
                }
                Detector.Zone next = detector.observe(result.zone());
                TrialLog.Kind event = next == zone ? TrialLog.Kind.MONITOR_SAMPLE : TrialLog.Kind.DETECTION;
                if (next != zone) {
                    zone = next;
                    updateAlarm();
                }
                log(event, null, zone, result.zone(), source, latest, gps, null);
            }
            handler.postDelayed(this, POLL_MILLIS);
        }
    };

    @SuppressWarnings("deprecation")
    private Detector.Wifi readWifi() {
        try {
            WifiInfo info = wifiManager.getConnectionInfo();
            if (info == null || info.getBSSID() == null || "02:00:00:00:00:00".equals(info.getBSSID())
                    || info.getNetworkId() < 0 || info.getRssi() <= -127 || info.getRssi() >= 0) return null;
            return new Detector.Wifi(info.getBSSID() + "/" + info.getFrequency(), info.getRssi());
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private Detector.Fix readLocation(long now) {
        Detector.Fix best = null;
        for (Location location : locations.values()) {
            Detector.Fix fix = freshFix(location, now);
            if (fix == null || (capture != null && fix.timestampMillis() < capture.start)) continue;
            if (best == null || fix.accuracy() < best.accuracy()) best = fix;
        }
        return best;
    }

    private static Detector.Fix freshFix(Location location, long now) {
        if (location == null || !location.hasAccuracy() || location.getAccuracy() <= 0) return null;
        long timestamp = location.getElapsedRealtimeNanos() / 1_000_000;
        if (now - timestamp > 12_000) return null;
        return new Detector.Fix(location.getLatitude(), location.getLongitude(),
                location.getAccuracy(), timestamp, location.getProvider());
    }

    private Detector.Zone captureZone() {
        return capture.bathroom ? Detector.Zone.INSIDE : Detector.Zone.OUTSIDE;
    }

    private void log(TrialLog.Kind kind, String captureId, Detector.Zone confirmed, Detector.Zone observed,
                     String detail, Detector.Reading reading, Detector.Fix gps, Detector.Anchor anchor) {
        trialLog.append(new TrialLog.Entry(kind, System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                sessionId, captureId, confirmed, observed, detail, reading, gps, anchor, userLabel));
    }

    String userLabel() { return userLabel; }

    void setUserLabel(String label) {
        if (capture != null || userLabel.equals(label)) return;
        userLabel = label;
        log(TrialLog.Kind.LABEL_CHANGED, null, zone, null, null, null, null, null);
    }

    void startCapture(boolean bathroom) {
        if (capture != null || alarmEnabled) return;
        if (latest.wifi() == null) {
            message = "Connect to your home Wi-Fi and wait for a signal reading.";
            return;
        }
        setUserLabel("");
        capture = new Capture(bathroom);
        capture.accessPoint = latest.wifi().accessPoint();
        message = "";
        source = "Measuring Wi-Fi and location";
    }

    private void recordCapture() {
        Detector.Wifi wifi = latest.wifi();
        if (wifi != null && !capture.accessPoint.equals(wifi.accessPoint())) {
            message = "The phone switched Wi-Fi radios. Sample this spot again.";
            log(TrialLog.Kind.CALIBRATION_FAILED, capture.id, captureZone(), null, message, null, null, null);
            capture = null;
            return;
        }
        if (wifi != null) {
            capture.low = Math.min(capture.low, wifi.dbm());
            capture.high = Math.max(capture.high, wifi.dbm());
            capture.count++;
        }
        Detector.Fix fix = latest.fix();
        if (fix != null && fix.timestampMillis() >= capture.start
                && (capture.bestFix == null || fix.accuracy() < capture.bestFix.accuracy())) {
            capture.bestFix = fix;
        }
        if (SystemClock.elapsedRealtime() - capture.start < CAPTURE_MILLIS) return;
        if (capture.count >= 6) {
            Detector.Anchor anchor = new Detector.Anchor(capture.accessPoint, capture.low,
                    capture.high, capture.bestFix);
            persist(app, capture.bathroom, anchor);
            log(TrialLog.Kind.CALIBRATION_SAVED, capture.id, captureZone(), null, null, null, null, anchor);
            calibrations.save(capture.bathroom, anchor);
            zone = Detector.Zone.UNKNOWN;
            detector = new Detector();
            message = capture.bathroom ? "Bathroom sample saved." : "Hallway sample saved.";
            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
        } else {
            message = "Too few Wi-Fi readings. Check the connection and sample again.";
            log(TrialLog.Kind.CALIBRATION_FAILED, capture.id, captureZone(), null, message, null, null, null);
        }
        capture = null;
    }

    record View(Detector.Reading reading, Calibrations calibrations, Calibrations.Pair pair,
                Detector.Zone zone, String source, String message,
                int captureSeconds, boolean alarmEnabled, boolean alarming) {}

    View view() {
        int seconds = capture == null ? -1 : (int) Math.max(0,
                (CAPTURE_MILLIS - (SystemClock.elapsedRealtime() - capture.start) + 999) / 1_000);
        return new View(latest, calibrations, calibrations.forRadio(lastRadio), zone, source, message,
                seconds, alarmEnabled, player != null);
    }

    void enableAlarm(boolean enabled) {
        if (enabled && (capture != null || !calibrations.forRadio(lastRadio).ready())) return;
        alarmEnabled = enabled;
        message = enabled ? "Sound armed. Android’s alarm volume controls playback." : "Silent trial is on.";
        updateAlarm();
    }

    void clearCalibration() {
        if (capture != null || alarmEnabled) return;
        store(app).edit().clear().apply();
        calibrations.clear();
        zone = Detector.Zone.UNKNOWN;
        detector = new Detector();
        message = "Calibration cleared.";
        updateAlarm();
    }

    private void updateAlarm() {
        boolean shouldPlay = zone == Detector.Zone.INSIDE && alarmEnabled;
        if (!shouldPlay) releaseAlarm();
        if (shouldPlay && player == null) {
            try {
                startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                player = MediaPlayer.create(this, R.raw.alarm, attributes, 0);
                if (player == null) throw new IllegalStateException("Alarm audio unavailable");
                player.setLooping(true);
                player.start();
            } catch (RuntimeException error) {
                releaseAlarm();
                alarmEnabled = false;
                message = "Alarm audio could not start. Monitoring is silent.";
            }
        }
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
    }

    private void releaseAlarm() {
        if (player == null) return;
        player.release();
        player = null;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, MonitorService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        String detail = player != null ? "Alarm sounding · Leave the bathroom" :
                (alarmEnabled ? "Alarm armed" : "Silent trial") + " · "
                        + (zone == Detector.Zone.UNKNOWN ? "Waiting for a reading" :
                        zone == Detector.Zone.INSIDE ? "Inside" : "Outside");
        return new Notification.Builder(this, CHANNEL).setContentTitle("Bathroom Signal")
                .setContentText(detail).setSmallIcon(R.drawable.ic_signal).setOngoing(true)
                .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, "Stop monitoring", stop).build()).build();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (sessionId != null) {
            if (capture != null) {
                log(TrialLog.Kind.CALIBRATION_FAILED, capture.id, captureZone(), null,
                        "Monitoring stopped before calibration finished", null, null, null);
            }
            log(TrialLog.Kind.MONITOR_STOPPED, null, zone, null, null, null, null, null);
        }
        releaseAlarm();
        if (locationManager != null) locationManager.removeUpdates(listen);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (active == this) active = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("calibration", MODE_PRIVATE);
    }

    private static void persist(Context context, boolean bathroom, Detector.Anchor anchor) {
        SharedPreferences.Editor edit = editCalibrations(context);
        saveAnchor(edit, bathroom, anchor);
        edit.apply();
    }

    private static SharedPreferences.Editor editCalibrations(Context context) {
        SharedPreferences preferences = store(context);
        SharedPreferences.Editor edit = preferences.edit();
        for (String side : new String[]{"inside", "outside"}) {
            String raw = preferences.getString(side, null);
            Detector.Anchor previous = decode(raw);
            if (previous != null) edit.putString(side + "/" + previous.accessPoint(), raw);
        }
        return edit;
    }

    static int useSavedTrials(Context context, Map<String, Calibrations.Pair> learned) {
        Calibrations current = loadCalibrations(context);
        SharedPreferences.Editor edit = editCalibrations(context);
        int added = 0;
        for (Map.Entry<String, Calibrations.Pair> item : learned.entrySet()) {
            Calibrations.Pair old = current.forRadio(item.getKey());
            if (old.ready()) continue;
            Calibrations.Pair pair = item.getValue();
            saveAnchor(edit, true, withFix(pair.inside(), old.inside()));
            saveAnchor(edit, false, withFix(pair.outside(), old.outside()));
            added++;
        }
        if (added > 0) edit.apply();
        return added;
    }

    private static Detector.Anchor withFix(Detector.Anchor learned, Detector.Anchor previous) {
        return new Detector.Anchor(learned.accessPoint(), learned.low(), learned.high(),
                previous == null ? null : previous.fix());
    }

    private static void saveAnchor(SharedPreferences.Editor edit, boolean bathroom, Detector.Anchor anchor) {
        JSONArray value = new JSONArray().put(anchor.accessPoint()).put(anchor.low()).put(anchor.high());
        if (anchor.fix() != null) {
            Detector.Fix fix = anchor.fix();
            try { value.put(fix.latitude()).put(fix.longitude()).put(fix.accuracy()).put(fix.provider()); }
            catch (JSONException invalidFix) { value = new JSONArray().put(anchor.accessPoint())
                    .put(anchor.low()).put(anchor.high()); }
        }
        String side = bathroom ? "inside" : "outside";
        edit.putString(side, value.toString())
                .putString(side + "/" + anchor.accessPoint(), value.toString());
    }

    static Detector.Anchor load(Context context, boolean bathroom) {
        return decode(store(context).getString(bathroom ? "inside" : "outside", null));
    }

    static Calibrations loadCalibrations(Context context) {
        Calibrations result = new Calibrations();
        for (Map.Entry<String, ?> entry : store(context).getAll().entrySet()) {
            if (!(entry.getValue() instanceof String saved)) continue;
            Detector.Anchor anchor = decode(saved);
            if (anchor != null) result.save(entry.getKey().startsWith("inside"), anchor);
        }
        return result;
    }

    private static Detector.Anchor decode(String saved) {
        if (saved == null) return null;
        try {
            JSONArray values = new JSONArray(saved);
            Detector.Fix fix = values.length() >= 6 ? new Detector.Fix(values.getDouble(3),
                    values.getDouble(4), (float) values.getDouble(5), 0,
                    values.isNull(6) ? null : values.getString(6)) : null;
            return new Detector.Anchor(values.getString(0), values.getInt(1), values.getInt(2), fix);
        } catch (JSONException invalidSavedData) {
            return null;
        }
    }
}
