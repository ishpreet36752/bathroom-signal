package app.bathroomsignal;

import java.util.HashMap;
import java.util.Map;

final class Calibrations {
    record Pair(Detector.Anchor inside, Detector.Anchor outside) {
        boolean ready() {
            return Detector.useWifi(inside, outside) || Detector.useLocation(inside, outside);
        }

        Detector.Result classify(Detector.Reading reading) {
            return Detector.classify(reading, inside, outside);
        }
    }

    private final Map<String, Pair> pairs = new HashMap<>();
    private static final Pair EMPTY = new Pair(null, null);

    void save(boolean bathroom, Detector.Anchor anchor) {
        String radio = anchor.accessPoint();
        Pair old = pairs.getOrDefault(radio, EMPTY);
        pairs.put(radio, bathroom ? new Pair(anchor, old.outside()) : new Pair(old.inside(), anchor));
    }

    Pair forRadio(String radio) { return pairs.getOrDefault(radio, EMPTY); }
    boolean hasSamples() { return !pairs.isEmpty(); }
    boolean hasReadyPair() { return pairs.values().stream().anyMatch(Pair::ready); }
    void clear() { pairs.clear(); }

    static String band(String radio) {
        int frequency = Integer.parseInt(radio.substring(radio.lastIndexOf('/') + 1));
        if (frequency < 3000) return "2.4 GHz";
        return frequency < 5925 ? "5 GHz" : "6 GHz";
    }

    String summary() {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Pair> entry : pairs.entrySet()) {
            if (text.length() > 0) text.append('\n');
            Pair pair = entry.getValue();
            text.append(band(entry.getKey())).append("  ·  ");
            if (pair.ready()) text.append("Ready");
            else if (pair.inside() == null) text.append("Needs bathroom sample");
            else if (pair.outside() == null) text.append("Needs hallway sample");
            else text.append("Readings overlap");
        }
        return text.toString();
    }
}
