package app.bathroomsignal;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.UUID;

public final class FeedTrial {
    public static void main(String[] args) throws Exception {
        String link = new BufferedReader(new InputStreamReader(System.in)).readLine();
        if (LiveFeed.addressOf(link) == null) throw new AssertionError("Bad pairing link");
        if (LiveFeed.addressOf(link.replace("://pair/", "://pair/8.8.8.8/")) != null) {
            throw new AssertionError("Unexpected host accepted");
        }
        LiveFeed.connect(link);
        try {
            LiveFeed feed = LiveFeed.current();
            String row = "{\"row_id\":\"" + UUID.randomUUID() + "\","
                    + "\"timestamp_utc\":\"2026-12-17T10:00:00Z\",\"event\":\"monitor_sample\","
                    + "\"user_label\":\"Bathroom\",\"zone\":\"outside\",\"wifi_dbm\":-54,"
                    + "\"gps_accuracy_m\":3.0,\"gps_latitude\":12.3456}";
            feed.enqueue(row);
            feed.enqueue(row);
            for (int attempt = 0; attempt < 100; attempt++) {
                if (feed.status().contains("2 sent")) {
                    System.out.println("The Java client sent the test batch.");
                    return;
                }
                Thread.sleep(100);
            }
            throw new AssertionError(feed.status());
        } finally {
            LiveFeed.disconnect();
        }
    }
}
