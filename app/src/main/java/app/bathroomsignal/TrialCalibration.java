package app.bathroomsignal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class TrialCalibration {
    private static final class Samples {
        final List<Integer> bathroom = new ArrayList<>();
        final List<Integer> hallway = new ArrayList<>();
    }

    private final Map<String, Samples> radios = new HashMap<>();

    void add(String radio, boolean bathroom, int dbm) {
        if (radio == null || dbm <= -127 || dbm >= 0) return;
        Samples samples = radios.computeIfAbsent(radio, key -> new Samples());
        (bathroom ? samples.bathroom : samples.hallway).add(dbm);
    }

    Map<String, Calibrations.Pair> learn() {
        Map<String, Calibrations.Pair> result = new HashMap<>();
        for (Map.Entry<String, Samples> item : radios.entrySet()) {
            String radio = item.getKey();
            Samples samples = item.getValue();
            if (samples.bathroom.size() < 3 || samples.hallway.size() < 3) continue;
            Detector.Anchor inside = middleRange(radio, samples.bathroom);
            Detector.Anchor outside = middleRange(radio, samples.hallway);
            if (Detector.useWifi(inside, outside)) result.put(radio, new Calibrations.Pair(inside, outside));
        }
        return result;
    }

    private static Detector.Anchor middleRange(String radio, List<Integer> values) {
        Collections.sort(values);
        // Ignore the most extreme readings from longer walks. Keep the whole range for short samples.
        int trim = values.size() / 4;
        return new Detector.Anchor(radio, values.get(trim), values.get(values.size() - 1 - trim), null);
    }
}
