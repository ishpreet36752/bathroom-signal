package app.bathroomsignal;

import static app.bathroomsignal.Detector.Zone.INSIDE;
import static app.bathroomsignal.Detector.Zone.OUTSIDE;
import static app.bathroomsignal.Detector.Zone.UNKNOWN;

public final class DetectorTrial {
    private static int checks;

    private static Detector.Fix fix(double latitude, float accuracy) {
        return new Detector.Fix(latitude, 12, accuracy, 0, "gps");
    }

    private static Detector.Anchor anchor(String accessPoint, int low, int high, Detector.Fix fix) {
        return new Detector.Anchor(accessPoint, low, high, fix);
    }

    private static Detector.Reading reading(Integer dbm, Detector.Fix fix) {
        return new Detector.Reading(dbm == null ? null : new Detector.Wifi("home", dbm), fix);
    }

    public static void main(String[] args) {
        Detector.Anchor bathroom = anchor("home", -76, -70, fix(42, 5));
        Detector.Anchor hallway = anchor("home", -62, -55, fix(42.00003, 5));
        check(Detector.useWifi(bathroom, hallway), "separated signal");
        check(!Detector.useLocation(bathroom, hallway), "overlapping accuracy circles");
        check(Detector.classify(reading(-73, fix(42, 35)), bathroom, hallway).zone() == INSIDE,
                "bathroom signal with poor geolocation");
        check(Detector.classify(reading(-61, null), bathroom, hallway).zone() == OUTSIDE, "hallway");
        check(Detector.classify(reading(-66, null), bathroom, hallway).zone() == UNKNOWN, "threshold dead band");
        check(Detector.classify(reading(-92, null), bathroom, hallway).zone() == UNKNOWN,
                "weak signal outside the calibrated bathroom range");
        check(Detector.classify(reading(-61, null), hallway, bathroom).zone() == INSIDE,
                "bathroom can also have stronger signal");
        check(Detector.classify(reading(-73, null), hallway, bathroom).zone() == OUTSIDE,
                "weaker hallway can confirm exit");
        check(!Detector.useWifi(bathroom, anchor("other", -62, -55, null)), "mismatched AP");
        check(!Detector.useWifi(bathroom, anchor("home", -71, -66, null)), "overlapping signal");
        check(Detector.classify(new Detector.Reading(new Detector.Wifi("other", -73), null),
                bathroom, hallway).zone() == UNKNOWN, "different AP during monitoring");
        check(Detector.classify(reading(null, null), bathroom, hallway).zone() == UNKNOWN, "radio blackout");
        check(Detector.classify(reading(null, fix(42.001, 8)), bathroom, hallway).zone() == OUTSIDE,
                "well away from bathroom with good fix");
        check(Detector.classify(reading(null, fix(42.001, 30)), bathroom, hallway).zone() == UNKNOWN,
                "distant fix too uncertain to confirm exit");

        Detector.Anchor distantHall = anchor("home", -62, -55, fix(42.00018, 3));
        check(Detector.useLocation(bathroom, distantHall), "separated location measurements");
        check(Detector.classify(reading(null, fix(42, 3)), bathroom, distantHall).zone() == INSIDE,
                "precise location without Wi-Fi");
        check(Detector.classify(reading(-73, fix(42, 3)), bathroom, distantHall).source().equals("Wi-Fi + location"),
                "agreement between the two signals");
        check(Detector.classify(reading(-73, fix(42.00018, 3)), bathroom, distantHall).zone() == UNKNOWN,
                "conflicting signals");

        Detector detector = new Detector();
        check(detector.observe(INSIDE) == UNKNOWN, "first reading");
        check(detector.observe(INSIDE) == UNKNOWN, "second reading");
        check(detector.observe(UNKNOWN) == UNKNOWN, "interruption resets entry");
        check(detector.observe(INSIDE) == UNKNOWN, "first reading after interruption");
        check(detector.observe(INSIDE) == UNKNOWN, "second reading after interruption");
        check(detector.observe(INSIDE) == INSIDE, "third reading confirms entry");
        check(detector.observe(UNKNOWN) == INSIDE, "missing signal keeps entry latched");
        check(detector.observe(OUTSIDE) == INSIDE, "first possible exit");
        check(detector.observe(OUTSIDE) == INSIDE, "second possible exit");
        check(detector.observe(OUTSIDE) == OUTSIDE, "third reading confirms exit");
        Calibrations profiles = new Calibrations();
        String five = "radio-a/5200", two = "radio-b/2462";
        profiles.save(false, anchor(five, -64, -58, null));
        profiles.save(true, anchor(five, -73, -68, null));
        profiles.save(true, anchor(two, -59, -53, null));
        check(profiles.forRadio(five).ready(), "second band retains first complete pair");
        check(!profiles.forRadio(two).ready(), "partial calibration stays separate");
        check(!profiles.forRadio("radio-c/5200").ready(), "unrelated network is separate");
        profiles.save(false, anchor(two, -47, -44, null));
        check(profiles.forRadio(two).ready(), "second band can be calibrated");
        Detector walk = new Detector();
        Detector.Reading entry = new Detector.Reading(new Detector.Wifi(five, -72), null);
        Detector.Reading exit = new Detector.Reading(new Detector.Wifi(two, -47), null);
        for (int i = 0; i < 3; i++) walk.observe(profiles.forRadio(five).classify(entry).zone());
        check(walk.observe(UNKNOWN) == INSIDE, "entry remains latched across switch");
        for (int i = 0; i < 2; i++) {
            check(walk.observe(profiles.forRadio(two).classify(exit).zone()) == INSIDE, "pending exit");
        }
        check(walk.observe(profiles.forRadio(two).classify(exit).zone()) == OUTSIDE, "cross-band exit");
        profiles.clear();
        check(!profiles.hasReadyPair() && !profiles.hasSamples(), "reset clears every band");
        TrialCalibration training = new TrialCalibration();
        for (int signal : new int[]{-80, -78, -76, -40}) training.add(five, true, signal);
        for (int signal : new int[]{-60, -58, -56, -54}) training.add(five, false, signal);
        for (int signal : new int[]{-64, -62, -60}) training.add(two, true, signal);
        training.add(two, false, -45);
        training.add(two, false, -47);
        check(training.learn().size() == 1, "a partial second radio cannot borrow the first hallway");
        training.add(two, false, -48);
        check(training.learn().size() == 2, "two independent learned pairs");
        check(training.learn().get(five).inside().high() == -76, "isolated outlier trimmed");
        check(training.learn().get(two).outside().low() == -48, "small samples retain the full range");
        System.out.println("Passed " + checks + " detector checks.");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
