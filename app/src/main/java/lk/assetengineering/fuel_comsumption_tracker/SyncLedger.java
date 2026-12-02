package lk.assetengineering.fuel_comsumption_tracker;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class SyncLedger {
    private static final String[] TABLES = {"asset", "movement", "stock_check"};
    private static final int BATCH_SIZE = 100;
    private final FuelStore store;

    SyncLedger(FuelStore store) {
        this.store = store;
    }

    JSONObject batch() throws JSONException {
        SQLiteDatabase db = store.getReadableDatabase();
        JSONArray events = new JSONArray();
        readEvents(db, events, "asset", "SELECT public_id AS id, label AS asset, ownership "
                + "FROM asset WHERE synced=0 AND sync_error IS NULL ORDER BY asset.id");
        readEvents(db, events, "movement",
                "SELECT m.public_id AS id,m.kind,m.slip_code AS slip,abs(m.volume) AS volume,"
                + "m.recorded_at AS time,m.reference,m.reading,m.station,m.authorised,m.erp_reference AS known_erp,"
                + "s.site,s.name AS storage,a.label AS asset,a.ownership FROM movement m "
                + "LEFT JOIN storage s ON m.storage_id=s.id LEFT JOIN asset a ON m.asset_id=a.id "
                + "WHERE m.synced=0 AND m.sync_error IS NULL ORDER BY m.id");
        readEvents(db, events, "stock_check",
                "SELECT c.public_id AS id,c.expected,c.counted,c.note,c.recorded_at AS time,s.site,s.name AS storage "
                + "FROM stock_check c JOIN storage s ON c.storage_id=s.id "
                + "WHERE c.synced=0 AND c.sync_error IS NULL ORDER BY c.id");

        return new JSONObject().put("cursor", Long.parseLong(meta(db, "cursor", "0")))
                .put("ledger", meta(db, "ledger", "")).put("events", events);
    }

    private void readEvents(SQLiteDatabase db, JSONArray events, String table, String sql) throws JSONException {
        if (events.length() >= BATCH_SIZE) return;
        try (Cursor cursor = db.rawQuery(sql + " LIMIT " + (BATCH_SIZE - events.length()), null)) {
            while (cursor.moveToNext()) {
                JSONObject event = new JSONObject();
                if ("asset".equals(table)) event.put("kind", "Asset");
                if ("stock_check".equals(table)) event.put("kind", "Stock check");
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    if (cursor.isNull(i)) continue;
                    String column = cursor.getColumnName(i);
                    if (cursor.getType(i) == Cursor.FIELD_TYPE_INTEGER) event.put(column, cursor.getLong(i));
                    else event.put(column, cursor.getString(i));
                }
                events.put(event);
            }
        }
    }

    void apply(JSONObject response) throws JSONException {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            JSONArray accepted = response.getJSONArray("accepted");
            for (int i = 0; i < accepted.length(); i++) {
                ContentValues values = new ContentValues();
                values.put("synced", 1);
                mark(db, accepted.getString(i), values);
            }
            JSONArray rejected = response.getJSONArray("rejected");
            for (int i = 0; i < rejected.length(); i++) {
                JSONObject entry = rejected.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("sync_error", entry.getString("reason"));
                mark(db, entry.getString("id"), values);
            }
            JSONArray events = response.getJSONArray("events");
            for (int i = 0; i < events.length(); i++) importEvent(db, events.getJSONObject(i));
            setMeta(db, "cursor", Long.toString(response.getLong("cursor")));
            setMeta(db, "ledger", response.getString("ledger"));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void importEvent(SQLiteDatabase db, JSONObject event) throws JSONException {
        String kind = event.getString("kind");
        String id = event.getString("id");
        if ("Asset".equals(kind)) {
            long assetId = find(db, "SELECT id FROM asset WHERE label=?", event.getString("asset"));
            if (assetId == 0) ensureAsset(db, event, id);
            else db.execSQL("UPDATE asset SET synced=1 WHERE id=?", new Object[]{assetId});
            return;
        }

        String table = "Stock check".equals(kind) ? "stock_check" : "movement";
        long existing = find(db, "SELECT id FROM " + table + " WHERE public_id=?", id);
        if (existing > 0) {
            if (!event.isNull("erp") && table.equals("movement")) {
                db.execSQL("UPDATE movement SET erp_reference=? WHERE id=?",
                        new Object[]{event.getString("erp"), existing});
            }
            return;
        }

        ContentValues values = new ContentValues();
        values.put("public_id", id);
        values.put("synced", 1);
        values.put("recorded_at", event.getLong("time"));
        if (!event.isNull("storage")) {
            long storageId = ensureStorage(db, event);
            values.put("storage_id", storageId);
            if (FuelStore.OPENING.equals(kind)) {
                db.execSQL("UPDATE movement SET sync_error=? WHERE storage_id=? AND kind=? AND synced=0 "
                                + "AND sync_error IS NULL",
                        new Object[]{"Opening stock already exists on the shared ledger.", storageId, kind});
            }
        }
        if ("Stock check".equals(kind)) {
            values.put("expected", event.getLong("expected"));
            values.put("counted", event.getLong("counted"));
            values.put("note", event.getString("note"));
        } else {
            if (!event.isNull("asset")) values.put("asset_id", ensureAsset(db, event, FuelStore.publicId()));
            if (FuelStore.OUTSIDE.equals(kind)) {
                String station = event.getString("station");
                db.execSQL("UPDATE movement SET sync_error=? WHERE station=? AND reference=? COLLATE NOCASE "
                                + "AND synced=0 AND sync_error IS NULL",
                        new Object[]{"Station receipt already recorded on the shared ledger.", station,
                                event.getString("reference")});
                values.put("station", station);
                if (!event.isNull("authorised")) values.put("authorised", event.getLong("authorised"));
            }
            long volume = event.getLong("volume");
            values.put("volume", FuelStore.ISSUE.equals(kind) || FuelStore.OUTSIDE.equals(kind) ? -volume : volume);
            values.put("kind", kind);
            values.put("reference", event.getString("reference"));
            values.put("reading", event.getString("reading"));
            values.put("slip_code", event.getString("slip"));
            if (!event.isNull("erp")) values.put("erp_reference", event.getString("erp"));
        }
        db.insertOrThrow(table, null, values);
    }

    private long ensureAsset(SQLiteDatabase db, JSONObject event, String publicId) throws JSONException {
        String label = event.getString("asset");
        long id = find(db, "SELECT id FROM asset WHERE label=?", label);
        if (id > 0) return id;
        ContentValues values = new ContentValues();
        values.put("label", label);
        values.put("ownership", event.getString("ownership"));
        values.put("public_id", publicId);
        values.put("synced", 1);
        return db.insertOrThrow("asset", null, values);
    }

    private long ensureStorage(SQLiteDatabase db, JSONObject event) throws JSONException {
        String site = event.getString("site");
        String name = event.getString("storage");
        long id = find(db, "SELECT id FROM storage WHERE site=? AND name=?", site, name);
        if (id > 0) return id;
        ContentValues values = new ContentValues();
        values.put("site", site);
        values.put("name", name);
        return db.insertOrThrow("storage", null, values);
    }

    private long find(SQLiteDatabase db, String sql, String... args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    private void mark(SQLiteDatabase db, String id, ContentValues values) {
        for (String table : TABLES) db.update(table, values, "public_id=?", new String[]{id});
    }

    private String meta(SQLiteDatabase db, String key, String fallback) {
        try (Cursor cursor = db.rawQuery("SELECT value FROM sync_meta WHERE key=?", new String[]{key})) {
            return cursor.moveToFirst() ? cursor.getString(0) : fallback;
        }
    }

    private void setMeta(SQLiteDatabase db, String key, String value) {
        ContentValues row = new ContentValues();
        row.put("key", key);
        row.put("value", value);
        db.insertWithOnConflict("sync_meta", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    int conflictCount() {
        SQLiteDatabase db = store.getReadableDatabase();
        return (int) find(db, "SELECT COUNT(*) FROM movement WHERE sync_error IS NOT NULL");
    }

    List<Photo> photos() {
        List<Photo> result = new ArrayList<>();
        try (Cursor cursor = store.getReadableDatabase().rawQuery(
                "SELECT public_id,attachment FROM movement WHERE synced=1 AND photo_synced=0 "
                        + "AND sync_error IS NULL AND attachment IS NOT NULL ORDER BY id LIMIT 5", null)) {
            while (cursor.moveToNext()) result.add(new Photo(cursor.getString(0), cursor.getString(1)));
        }
        return result;
    }

    void markPhoto(String id) {
        store.getWritableDatabase().execSQL("UPDATE movement SET photo_synced=1 WHERE public_id=?", new Object[]{id});
    }

    static final class Photo {
        final String id;
        final String uri;

        Photo(String id, String uri) {
            this.id = id;
            this.uri = uri;
        }
    }
}
