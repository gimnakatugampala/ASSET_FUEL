package lk.assetengineering.fuel_comsumption_tracker;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class FuelSync {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean running;

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("fuel_connection", Context.MODE_PRIVATE);
    }

    static boolean configured(Context context) {
        return !settings(context).getString("server", "").isEmpty();
    }

    static String normaliseUrl(String value) {
        URI uri = URI.create(value.trim());
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawQuery() != null) {
            throw new IllegalArgumentException("Enter a server URL without a username, query or fragment.");
        }
        boolean local = host.equals("10.0.2.2") || host.equals("127.0.0.1") || host.equals("localhost");
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !(local && "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Use an HTTPS address for the shared server.");
        }
        return uri.toASCIIString().replaceAll("/+$", "");
    }

    interface Result {
        void show(String message, boolean changed);
    }

    static void run(Context context, Result callback) {
        if (running || !configured(context)) return;
        running = true;
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            String message;
            boolean changed = false;
            try (FuelStore store = new FuelStore(app)) {
                SyncLedger ledger = new SyncLedger(store);
                SharedPreferences settings = settings(app);
                String server = settings.getString("server", "");
                String token = settings.getString("token", "");
                boolean more = false;
                for (int i = 0; i < 12; i++) {
                    JSONObject batch = ledger.batch();
                    JSONObject result = request(server + "/api/sync", token, "application/json",
                            batch.toString().getBytes(StandardCharsets.UTF_8));
                    ledger.apply(result);
                    changed |= result.getJSONArray("events").length() > 0 || result.getJSONArray("rejected").length() > 0;
                    more = result.getBoolean("more") || batch.getJSONArray("events").length() == 100;
                    if (!more) break;
                }
                int photoErrors = 0;
                for (SyncLedger.Photo photo : ledger.photos()) {
                    try {
                        request(server + "/api/photo/" + photo.id, token, "image/jpeg", photoBytes(app, photo.uri));
                        ledger.markPhoto(photo.id);
                    } catch (IOException | JSONException | SecurityException error) {
                        photoErrors++;
                    }
                }
                int conflicts = ledger.conflictCount();
                message = conflicts > 0 ? conflicts + " sync conflict(s). See fuel history."
                        : photoErrors > 0 ? "Records synced. Some receipt photos could not upload."
                        : more ? "Sync is catching up." : "Shared ledger up to date";
            } catch (IOException | JSONException | RuntimeException error) {
                String reason = error instanceof IOException ? error.getMessage() : null;
                message = reason == null ? "Sync unavailable. Entries stay on this tablet." : reason;
            }
            String status = message;
            boolean refresh = changed;
            MAIN.post(() -> {
                running = false;
                callback.show(status, refresh);
            });
        });
    }

    static JSONObject request(String endpoint, String token, String type, byte[] body)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", type);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            if (status == 401) throw new IOException("Sync sign-in failed. Check the tablet token.");
            if (status < 200 || status >= 300) {
                if (status == 400 && connection.getErrorStream() != null) {
                    JSONObject response = readJson(connection.getErrorStream());
                    throw new IOException(response.optString("error", "The server rejected this sync request."));
                }
                throw new IOException("Sync unavailable (HTTP " + status + "). Entries are saved locally.");
            }
            return readJson(connection.getInputStream());
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject readJson(InputStream response) throws IOException, JSONException {
        try (InputStream input = response; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (bytes.size() + size > 4 * 1024 * 1024) throw new IOException("Sync response too large.");
                bytes.write(buffer, 0, size);
            }
            return new JSONObject(bytes.toString("UTF-8"));
        }
    }

    private static byte[] photoBytes(Context context, String address) throws IOException {
        Uri uri = Uri.parse(address);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        int largest = Math.max(options.outWidth, options.outHeight);
        if (largest <= 0) throw new IOException("Invalid photo");
        options.inSampleSize = 1;
        while (largest / options.inSampleSize > 1500) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(input, null, options);
        }
        if (bitmap == null) throw new IOException("Unreadable photo");
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes) || bytes.size() > 2 * 1024 * 1024) {
                throw new IOException("Photo too large");
            }
            return bytes.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }
}
