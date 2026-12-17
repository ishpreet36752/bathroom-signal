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

import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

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
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private LocationManager locationManager;
    private WifiManager wifiManager;
    private PowerManager.WakeLock wakeLock;
    private MediaPlayer player;
    private Context app;
    private Capture capture;
    private Detector detector = new Detector();
    private Detector.Anchor inside;
    private Detector.Anchor outside;
    private Detector.Reading latest = new Detector.Reading(null, null);
    private Detector.Zone zone = Detector.Zone.UNKNOWN;
    private String source = "Waiting for readings";
    private String message = "";
    private boolean alarmEnabled;

    private static final class Capture {
        final boolean bathroom;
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
            inside = load(app, true);
            outside = load(app, false);
            for (String provider : locationManager.getProviders(true)) {
                if (LocationManager.GPS_PROVIDER.equals(provider) || LocationManager.NETWORK_PROVIDER.equals(provider)
                        || "fused".equals(provider)) {
                    locationManager.requestLocationUpdates(provider, 4_000, 0, listen, Looper.getMainLooper());
                }
            }
            wakeLock = getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "BathroomSignal:Reading");
            wakeLock.acquire();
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
            latest = new Detector.Reading(readWifi(), readLocation());
            if (capture != null) {
                recordCapture();
            } else {
                Detector.Result result = Detector.classify(latest, inside, outside);
                source = result.source();
                Detector.Zone next = detector.observe(result.zone());
                if (next != zone) {
                    zone = next;
                    history.addFirst(DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date())
                            + "  ·  " + (zone == Detector.Zone.INSIDE ? "Inside" : "Outside")
                            + "  ·  " + source);
                    while (history.size() > 6) history.removeLast();
                    updateAlarm();
                }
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

    private Detector.Fix readLocation() {
        long now = SystemClock.elapsedRealtime();
        Location best = null;
        for (Location location : locations.values()) {
            long timestamp = location.getElapsedRealtimeNanos() / 1_000_000;
            if (now - timestamp > 12_000 || !location.hasAccuracy() || location.getAccuracy() <= 0) continue;
            if (best == null || location.getAccuracy() < best.getAccuracy()) best = location;
        }
        return best == null ? null : new Detector.Fix(best.getLatitude(), best.getLongitude(),
                best.getAccuracy(), best.getElapsedRealtimeNanos() / 1_000_000);
    }

    void startCapture(boolean bathroom) {
        if (capture != null || alarmEnabled) return;
        if (latest.wifi() == null) {
            message = "Connect to your home Wi-Fi and wait for a signal reading.";
            return;
        }
        capture = new Capture(bathroom);
        capture.accessPoint = latest.wifi().accessPoint();
        message = "";
        source = "Measuring Wi-Fi and location";
    }

    private void recordCapture() {
        Detector.Wifi wifi = latest.wifi();
        if (wifi != null && !capture.accessPoint.equals(wifi.accessPoint())) {
            message = "The phone switched Wi-Fi radios. Sample this spot again.";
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
            if (capture.bathroom) inside = anchor;
            else outside = anchor;
            zone = Detector.Zone.UNKNOWN;
            detector = new Detector();
            history.clear();
            message = capture.bathroom ? "Bathroom sample saved." : "Hallway sample saved.";
            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
        } else {
            message = "Too few Wi-Fi readings. Check the connection and sample again.";
        }
        capture = null;
    }

    record View(Detector.Reading reading, Detector.Anchor inside, Detector.Anchor outside,
                Detector.Zone zone, String source, String message, String history,
                int captureSeconds, boolean alarmEnabled, boolean alarming) {}

    View view() {
        int seconds = capture == null ? -1 : (int) Math.max(0,
                (CAPTURE_MILLIS - (SystemClock.elapsedRealtime() - capture.start) + 999) / 1_000);
        return new View(latest, inside, outside, zone, source, message, String.join("\n", history),
                seconds, alarmEnabled, player != null);
    }

    void enableAlarm(boolean enabled) {
        if (enabled && (capture != null || !(Detector.useWifi(inside, outside)
                || Detector.useLocation(inside, outside)))) return;
        alarmEnabled = enabled;
        message = enabled ? "Sound armed. Android’s alarm volume controls playback." : "Silent trial is on.";
        updateAlarm();
    }

    void clearCalibration() {
        if (capture != null || alarmEnabled) return;
        store(app).edit().clear().apply();
        inside = null;
        outside = null;
        zone = Detector.Zone.UNKNOWN;
        detector = new Detector();
        history.clear();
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
        JSONArray value = new JSONArray().put(anchor.accessPoint()).put(anchor.low()).put(anchor.high());
        if (anchor.fix() != null) {
            Detector.Fix fix = anchor.fix();
            try { value.put(fix.latitude()).put(fix.longitude()).put(fix.accuracy()); }
            catch (JSONException invalidFix) { value = new JSONArray().put(anchor.accessPoint())
                    .put(anchor.low()).put(anchor.high()); }
        }
        store(context).edit().putString(bathroom ? "inside" : "outside", value.toString()).apply();
    }

    static Detector.Anchor load(Context context, boolean bathroom) {
        String saved = store(context).getString(bathroom ? "inside" : "outside", null);
        if (saved == null) return null;
        try {
            JSONArray values = new JSONArray(saved);
            Detector.Fix fix = values.length() == 6 ? new Detector.Fix(values.getDouble(3),
                    values.getDouble(4), (float) values.getDouble(5), 0) : null;
            return new Detector.Anchor(values.getString(0), values.getInt(1), values.getInt(2), fix);
        } catch (JSONException invalidSavedData) {
            return null;
        }
    }
}
