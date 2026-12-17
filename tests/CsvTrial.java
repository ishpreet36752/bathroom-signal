package app.bathroomsignal;

import java.io.StringWriter;

public final class CsvTrial {
    public static void main(String[] args) throws Exception {
        StringWriter writer = new StringWriter();
        Csv.writeRow(writer, "timestamp_utc", "wifi_dbm", "gps_latitude", "source");
        Csv.writeRow(writer, "2026-12-17T10:00:00Z", "-54", null, "Wi-Fi");
        Csv.writeRow(writer, "2026-12-17T10:00:02Z", "-55", "12.123456",
                "Note, \"quoted\"\r\nnext line");
        Csv.writeRow(writer, null, null, null, null);
        String expected = "timestamp_utc,wifi_dbm,gps_latitude,source\r\n"
                + "2026-12-17T10:00:00Z,-54,,Wi-Fi\r\n"
                + "2026-12-17T10:00:02Z,-55,12.123456,\"Note, \"\"quoted\"\"\r\nnext line\"\r\n"
                + ",,,\r\n";
        if (!expected.equals(writer.toString())) throw new AssertionError(writer.toString());
        System.out.println("Passed CSV header, missing measurements, escaping, and line ending checks.");
    }
}
