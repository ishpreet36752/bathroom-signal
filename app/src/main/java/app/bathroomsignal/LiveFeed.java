package app.bathroomsignal;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

final class LiveFeed {
    private static final Pattern LINK = Pattern.compile(
            "bathroomsignal://pair/((?:192\\.168\\.|10\\.\\d{1,3}\\.|172\\.(?:1[6-9]|2\\d|3[01])\\.)"
                    + "\\d{1,3}\\.\\d{1,3})/([a-zA-Z0-9_-]{43})/([a-zA-Z0-9_-]{22})");
    private static volatile LiveFeed current;
    private final ScheduledExecutorService network = Executors.newSingleThreadScheduledExecutor();
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private final SSLContext tls;
    private final String address;
    private final String token;
    private volatile String state = "Connecting to PC…";
    private int sent;

    static LiveFeed current() { return current; }

    static String addressOf(String link) {
        Matcher matcher = LINK.matcher(link.trim());
        if (!matcher.matches()) return null;
        String ip = matcher.group(1);
        for (String octet : ip.split("\\.")) {
            if (Integer.parseInt(octet) > 255 || !Integer.toString(Integer.parseInt(octet)).equals(octet)) return null;
        }
        return ip;
    }

    static void connect(String link) throws GeneralSecurityException {
        String host = addressOf(link);
        if (host == null) throw new IllegalArgumentException("Invalid pairing link");
        String[] pieces = link.trim().split("/");
        LiveFeed feed = new LiveFeed(host, Base64.getUrlDecoder().decode(pieces[4]), pieces[5]);
        disconnect();
        current = feed;
        feed.network.scheduleWithFixedDelay(feed::send, 0, 2, TimeUnit.SECONDS);
    }

    static void disconnect() {
        LiveFeed previous = current;
        current = null;
        if (previous != null) previous.network.shutdownNow();
    }

    private LiveFeed(String address, byte[] fingerprint, String token) throws GeneralSecurityException {
        this.address = address;
        this.token = token;
        X509TrustManager trust = new X509TrustManager() {
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }

            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Client certificates are unsupported");
            }

            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing certificate");
                chain[0].checkValidity();
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(fingerprint, digest)) throw new CertificateException("Wrong receiver");
                } catch (GeneralSecurityException error) {
                    throw new CertificateException(error);
                }
            }
        };
        tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{trust}, null);
    }

    synchronized void enqueue(String json) {
        if (current == this) queue.addLast(json);
    }

    synchronized String status() {
        return state + "  ·  " + sent + " sent  ·  " + queue.size() + " pending";
    }

    private void send() {
        if (current != this) return;
        int count = 0;
        StringBuilder body = new StringBuilder("[");
        synchronized (this) {
            for (String row : queue) {
                if (count == 64) break;
                if (count++ > 0) body.append(',');
                body.append(row);
            }
        }
        byte[] payload = body.append(']').toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL("https://" + address + ":47881/readings").openConnection();
            connection.setSSLSocketFactory(tls.getSocketFactory());
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3500);
            connection.setReadTimeout(3500);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(payload.length);
            connection.setDoOutput(true);
            if (current != this) return;
            try (OutputStream stream = connection.getOutputStream()) { stream.write(payload); }
            if (connection.getResponseCode() != 204) throw new IOException("Receiver rejected the batch");
            synchronized (this) {
                for (int i = 0; i < count; i++) queue.removeFirst();
                sent += count;
                state = "Connected to PC";
            }
        } catch (IOException | RuntimeException error) {
            state = "Reconnecting · Check the network and PC window";
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
