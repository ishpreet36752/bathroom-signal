package app.bathroomsignal;

final class Detector {
    enum Zone { INSIDE, OUTSIDE, UNKNOWN }

    record Wifi(String accessPoint, int dbm) {}
    record Fix(double latitude, double longitude, float accuracy, long timestampMillis, String provider) {}
    record Anchor(String accessPoint, int low, int high, Fix fix) {}
    record Reading(Wifi wifi, Fix fix) {}
    record Result(Zone zone, String source) {}

    private static final int WIFI_GAP = 4;
    private static final double WIFI_HYSTERESIS = 1.5;
    private static final int CONFIRMATIONS = 3;

    private Zone candidate = Zone.UNKNOWN;
    private int confirmations;
    private Zone zone = Zone.UNKNOWN;

    Zone observe(Zone observation) {
        if (observation == Zone.UNKNOWN || observation == zone) {
            candidate = Zone.UNKNOWN;
            confirmations = 0;
            return zone;
        }
        if (observation != candidate) {
            candidate = observation;
            confirmations = 0;
        }
        if (++confirmations >= CONFIRMATIONS) {
            zone = observation;
            confirmations = 0;
        }
        return zone;
    }

    static boolean useWifi(Anchor inside, Anchor outside) {
        return inside != null && outside != null && inside.accessPoint().equals(outside.accessPoint())
                && Math.max(inside.low() - outside.high(), outside.low() - inside.high()) >= WIFI_GAP;
    }

    static boolean useLocation(Anchor inside, Anchor outside) {
        if (inside == null || outside == null || inside.fix() == null || outside.fix() == null) {
            return false;
        }
        Fix a = inside.fix(), b = outside.fix();
        return a.accuracy() <= 10 && b.accuracy() <= 10
                && distance(a, b) > a.accuracy() + b.accuracy() + 2;
    }

    static Result classify(Reading reading, Anchor inside, Anchor outside) {
        if (inside == null || outside == null) {
            return new Result(Zone.UNKNOWN, "Sample both sides of the doorway");
        }
        Zone wifi = wifiZone(reading.wifi(), inside, outside);
        Zone location = locationZone(reading.fix(), inside, outside);
        if (wifi != Zone.UNKNOWN && location != Zone.UNKNOWN) {
            return wifi == location ? new Result(wifi, "Wi-Fi + location")
                    : new Result(Zone.UNKNOWN, "Wi-Fi and location disagree");
        }
        if (location != Zone.UNKNOWN) return new Result(location, "Location");
        if (wifi != Zone.UNKNOWN) return new Result(wifi, "Wi-Fi");
        return new Result(Zone.UNKNOWN, "Waiting for a clearer reading");
    }

    private static Zone wifiZone(Wifi wifi, Anchor inside, Anchor outside) {
        if (!useWifi(inside, outside) || wifi == null || !wifi.accessPoint().equals(inside.accessPoint())) {
            return Zone.UNKNOWN;
        }
        boolean strongerInside = inside.low() > outside.high();
        double midpoint = strongerInside ? (inside.low() + outside.high()) / 2.0
                : (outside.low() + inside.high()) / 2.0;
        // A reading similar to the bathroom is only useful within the measured band.
        // A hallway-like reading may keep moving away from that band.
        boolean insideSide = strongerInside ? wifi.dbm() >= midpoint + WIFI_HYSTERESIS
                : wifi.dbm() <= midpoint - WIFI_HYSTERESIS;
        boolean outsideSide = strongerInside ? wifi.dbm() <= midpoint - WIFI_HYSTERESIS
                : wifi.dbm() >= midpoint + WIFI_HYSTERESIS;
        if (insideSide && wifi.dbm() >= inside.low() - 4 && wifi.dbm() <= inside.high() + 4) {
            return Zone.INSIDE;
        }
        return outsideSide ? Zone.OUTSIDE : Zone.UNKNOWN;
    }

    private static Zone locationZone(Fix live, Anchor inside, Anchor outside) {
        if (live == null || live.accuracy() > 20 || inside.fix() == null) return Zone.UNKNOWN;
        Fix bathroom = inside.fix();
        double toBathroom = distance(live, bathroom);
        if (bathroom.accuracy() <= 20 && toBathroom > 30 + live.accuracy() + bathroom.accuracy()) {
            return Zone.OUTSIDE;
        }
        if (!useLocation(inside, outside) || live.accuracy() > 10) return Zone.UNKNOWN;
        Fix hallway = outside.fix();
        double toHallway = distance(live, hallway);
        if (toBathroom <= bathroom.accuracy() + live.accuracy()
                && toHallway - toBathroom > bathroom.accuracy() + hallway.accuracy() + live.accuracy()) {
            return Zone.INSIDE;
        }
        if (toHallway <= hallway.accuracy() + live.accuracy()
                && toBathroom - toHallway > bathroom.accuracy() + hallway.accuracy() + live.accuracy()) {
            return Zone.OUTSIDE;
        }
        return Zone.UNKNOWN;
    }

    private static double distance(Fix a, Fix b) {
        double latitude = Math.toRadians(b.latitude() - a.latitude());
        double longitude = Math.toRadians(b.longitude() - a.longitude());
        double term = Math.pow(Math.sin(latitude / 2), 2)
                + Math.cos(Math.toRadians(a.latitude())) * Math.cos(Math.toRadians(b.latitude()))
                * Math.pow(Math.sin(longitude / 2), 2);
        return 12_742_000 * Math.asin(Math.sqrt(Math.min(1, term)));
    }
}
