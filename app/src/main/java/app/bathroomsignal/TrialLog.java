package app.bathroomsignal;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class TrialLog extends SQLiteOpenHelper {
    enum Kind { MONITOR_STARTED, MONITOR_STOPPED, MONITOR_SAMPLE, DETECTION,
        CALIBRATION_SAMPLE, CALIBRATION_SAVED, CALIBRATION_FAILED, LEGACY_CALIBRATION, LABEL_CHANGED }

    record Entry(Kind kind, long timeMillis, long elapsedMillis, String session, String capture,
                 Detector.Zone zone, Detector.Zone observation, String source, Detector.Reading reading,
                 Detector.Fix gps, Detector.Anchor anchor, String userLabel) {}
    record Snapshot(String detections, String calibrations, boolean hasData, boolean writeFailed) {}

    private static final String TABLE = "entries";
    private static final String[] COLUMNS = {
            "timestamp_utc", "session_id", "calibration_id", "event", "user_label", "zone", "observation", "source",
            "wifi_dbm", "wifi_low_dbm", "wifi_high_dbm", "wifi_frequency_mhz", "wifi_radio_id",
            "location_latitude", "location_longitude", "location_accuracy_m", "location_provider",
            "location_age_ms", "gps_latitude", "gps_longitude", "gps_accuracy_m", "gps_age_ms"
    };

    private static TrialLog instance;
    private final Context app;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Map<String, ?> radios;
    private volatile Snapshot snapshot = new Snapshot("", "", false, false);

    static synchronized TrialLog get(Context context) {
        if (instance == null) instance = new TrialLog(context.getApplicationContext());
        return instance;
    }

    private TrialLog(Context context) {
        super(context, "trial_log.db", null, 2);
        app = context;
        setWriteAheadLoggingEnabled(true);
        io.execute(() -> {
            try {
                refresh(getReadableDatabase());
            } catch (RuntimeException error) {
                markWriteFailure();
            }
        });
    }

    Snapshot snapshot() { return snapshot; }

    void learnDoorway(Consumer<Map<String, Calibrations.Pair>> result) {
        io.execute(() -> {
            Map<String, Calibrations.Pair> learned;
            try {
                Map<String, String> radioNames = new HashMap<>();
                app.getSharedPreferences("trial_radio_ids", Context.MODE_PRIVATE).getAll()
                        .forEach((key, value) -> radioNames.put(value.toString(), key));
                TrialCalibration samples = new TrialCalibration();
                String query = "SELECT wifi_radio_id, wifi_dbm, user_label, zone FROM entries "
                        + "WHERE wifi_dbm IS NOT NULL AND ((event IN ('monitor_sample','detection') "
                        + "AND user_label IN ('Hallway','Bathroom')) OR (event = 'calibration_sample' "
                        + "AND calibration_id IN (SELECT calibration_id FROM entries WHERE event = 'calibration_saved')))";
                try (Cursor rows = getReadableDatabase().rawQuery(query, null)) {
                    while (rows.moveToNext()) {
                        String label = rows.getString(2);
                        boolean bathroom = "Bathroom".equals(label)
                                || (label == null || label.isEmpty()) && "inside".equals(rows.getString(3));
                        samples.add(radioNames.get(rows.getString(0)), bathroom, rows.getInt(1));
                    }
                }
                learned = samples.learn();
            } catch (RuntimeException error) {
                learned = null;
            }
            result.accept(learned);
        });
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE entries (id INTEGER PRIMARY KEY, timestamp_utc TEXT, session_id TEXT,"
                + " calibration_id TEXT, event TEXT NOT NULL, user_label TEXT, zone TEXT, observation TEXT, source TEXT,"
                + " wifi_dbm INTEGER, wifi_low_dbm INTEGER, wifi_high_dbm INTEGER, wifi_frequency_mhz INTEGER,"
                + " wifi_radio_id TEXT, location_latitude REAL, location_longitude REAL, location_accuracy_m REAL,"
                + " location_provider TEXT, location_age_ms INTEGER, gps_latitude REAL, gps_longitude REAL,"
                + " gps_accuracy_m REAL, gps_age_ms INTEGER)");
        db.execSQL("CREATE INDEX entries_kind_id ON entries(event, id)");
        importCalibration(db, true, Detector.Zone.INSIDE);
        importCalibration(db, false, Detector.Zone.OUTSIDE);
    }

    private void importCalibration(SQLiteDatabase db, boolean bathroom, Detector.Zone zone) {
        Detector.Anchor anchor = MonitorService.load(app, bathroom);
        if (anchor != null) {
            insert(db, new Entry(Kind.LEGACY_CALIBRATION, 0, 0, null, null,
                    zone, null, null, null, null, anchor, null));
        }
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) {
            db.execSQL("ALTER TABLE entries ADD COLUMN user_label TEXT");
        } else {
            throw new IllegalStateException("Unsupported trial log upgrade");
        }
    }

    void append(Entry entry) {
        LiveFeed receiver = LiveFeed.current();
        io.execute(() -> {
            try {
                SQLiteDatabase db = getWritableDatabase();
                ContentValues values = insert(db, entry);
                if (receiver != null && receiver == LiveFeed.current()) {
                    JSONObject row = new JSONObject();
                    row.put("row_id", UUID.randomUUID().toString());
                    for (String key : COLUMNS) row.put(key, values.get(key));
                    receiver.enqueue(row.toString());
                }
                if (!snapshot.hasData() || snapshot.writeFailed() || entry.kind() == Kind.DETECTION
                        || entry.kind() == Kind.CALIBRATION_SAVED) refresh(db);
            } catch (RuntimeException | JSONException error) {
                markWriteFailure();
            }
        });
    }

    void clear(Consumer<Boolean> result) {
        io.execute(() -> {
            try {
                SQLiteDatabase db = getWritableDatabase();
                db.delete(TABLE, null, null);
                refresh(db);
                result.accept(true);
            } catch (RuntimeException error) {
                markWriteFailure();
                result.accept(false);
            }
        });
    }

    void export(Uri destination, Consumer<Boolean> result) {
        io.execute(() -> {
            try (OutputStreamWriter writer = openCsv(destination);
                 Cursor rows = getReadableDatabase().query(TABLE, COLUMNS, null, null, null, null, "id")) {
                Csv.writeRow(writer, COLUMNS);
                String[] row = new String[COLUMNS.length];
                while (rows.moveToNext()) {
                    for (int i = 0; i < row.length; i++) row[i] = rows.getString(i);
                    Csv.writeRow(writer, row);
                }
            } catch (IOException | RuntimeException error) {
                result.accept(false);
                return;
            }
            result.accept(true);
        });
    }

    private OutputStreamWriter openCsv(Uri destination) throws IOException {
        OutputStream stream = app.getContentResolver().openOutputStream(destination, "wt");
        if (stream == null) throw new IOException("No output stream");
        return new OutputStreamWriter(stream, StandardCharsets.UTF_8);
    }

    private void markWriteFailure() {
        Snapshot state = snapshot;
        snapshot = new Snapshot(state.detections(), state.calibrations(), state.hasData(), true);
    }

    private ContentValues insert(SQLiteDatabase db, Entry entry) {
        ContentValues values = new ContentValues();
        if (entry.timeMillis() != 0) {
            values.put("timestamp_utc", Instant.ofEpochMilli(entry.timeMillis()).toString());
        }
        values.put("session_id", entry.session());
        values.put("calibration_id", entry.capture());
        values.put("event", name(entry.kind()));
        values.put("user_label", entry.userLabel());
        values.put("zone", name(entry.zone()));
        values.put("observation", name(entry.observation()));
        values.put("source", entry.source());
        if (entry.reading() != null && entry.reading().wifi() != null) {
            Detector.Wifi wifi = entry.reading().wifi();
            values.put("wifi_dbm", wifi.dbm());
            putRadio(values, wifi.accessPoint());
        }
        Detector.Fix selected = entry.reading() == null ? null : entry.reading().fix();
        if (entry.anchor() != null) {
            Detector.Anchor anchor = entry.anchor();
            values.put("wifi_low_dbm", anchor.low());
            values.put("wifi_high_dbm", anchor.high());
            putRadio(values, anchor.accessPoint());
            selected = anchor.fix();
        }
        if (selected != null) {
            putFix(values, "location", selected, entry.elapsedMillis());
            values.put("location_provider", selected.provider());
        }
        if (entry.gps() != null) putFix(values, "gps", entry.gps(), entry.elapsedMillis());
        db.insertOrThrow(TABLE, null, values);
        return values;
    }

    private void putRadio(ContentValues values, String accessPoint) {
        int separator = accessPoint.lastIndexOf('/');
        if (separator > 0) {
            values.put("wifi_frequency_mhz", Integer.parseInt(accessPoint.substring(separator + 1)));
        }
        // A per-install label lets exported rows be compared without disclosing a router MAC address.
        if (radios == null) radios = app.getSharedPreferences("trial_radio_ids", Context.MODE_PRIVATE).getAll();
        Object stored = radios.get(accessPoint);
        if (stored == null) {
            stored = UUID.randomUUID().toString();
            android.content.SharedPreferences preferences =
                    app.getSharedPreferences("trial_radio_ids", Context.MODE_PRIVATE);
            preferences.edit().putString(accessPoint, stored.toString()).apply();
            radios = preferences.getAll();
        }
        values.put("wifi_radio_id", stored.toString());
    }

    private static void putFix(ContentValues values, String prefix, Detector.Fix fix, long elapsedMillis) {
        values.put(prefix + "_latitude", fix.latitude());
        values.put(prefix + "_longitude", fix.longitude());
        values.put(prefix + "_accuracy_m", fix.accuracy());
        if (fix.timestampMillis() > 0 && elapsedMillis >= fix.timestampMillis()) {
            values.put(prefix + "_age_ms", elapsedMillis - fix.timestampMillis());
        }
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name().toLowerCase(Locale.ROOT);
    }

    private void refresh(SQLiteDatabase db) {
        StringBuilder detections = new StringBuilder();
        StringBuilder calibrations = new StringBuilder();
        try (Cursor rows = db.query(TABLE, new String[]{"timestamp_utc", "zone", "source"},
                "event = ?", new String[]{name(Kind.DETECTION)}, null, null, "id DESC", "6")) {
            while (rows.moveToNext()) {
                if (detections.length() > 0) detections.append('\n');
                detections.append(displayTime(rows.getString(0))).append("  ·  ")
                        .append("inside".equals(rows.getString(1)) ? "Inside" : "Outside");
                if (!rows.isNull(2)) detections.append("  ·  ").append(rows.getString(2));
            }
        }
        try (Cursor rows = db.query(TABLE, new String[]{"timestamp_utc", "zone", "wifi_low_dbm",
                        "wifi_high_dbm", "location_accuracy_m"}, "event IN (?, ?)",
                new String[]{name(Kind.CALIBRATION_SAVED), name(Kind.LEGACY_CALIBRATION)},
                null, null, "id DESC", "6")) {
            while (rows.moveToNext()) {
                if (calibrations.length() > 0) calibrations.append("\n\n");
                calibrations.append("inside".equals(rows.getString(1)) ? "Bathroom" : "Hallway")
                        .append("  ·  ").append(displayTime(rows.getString(0))).append('\n')
                        .append(rows.getInt(2)).append(" to ").append(rows.getInt(3)).append(" dBm");
                if (!rows.isNull(4)) calibrations.append("  ·  Location ±").append(Math.round(rows.getFloat(4))).append(" m");
            }
        }
        boolean hasData;
        try (Cursor rows = db.query(TABLE, new String[]{"id"}, null, null, null, null, null, "1")) {
            hasData = rows.moveToFirst();
        }
        snapshot = new Snapshot(detections.toString(), calibrations.toString(), hasData, false);
    }

    private static String displayTime(String timestamp) {
        if (timestamp == null) return "Previous version";
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(Instant.parse(timestamp).toEpochMilli()));
    }
}
