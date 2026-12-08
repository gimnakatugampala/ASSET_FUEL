package lk.assetengineering.fuel_comsumption_tracker;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class FuelStore extends SQLiteOpenHelper {
    static final String OPENING = "Opening balance";
    static final String RECEIPT = "Receipt";
    static final String ISSUE = "Issue";
    static final String OUTSIDE = "Outside refuelling";
    static final String ADJUSTMENT = "Stock adjustment";

    FuelStore(Context context) {
        this(context, "fuel-ledger.db");
    }

    FuelStore(Context context, String name) {
        super(context, name, null, 3);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        createStorage(db);
        db.execSQL("CREATE TABLE asset (id INTEGER PRIMARY KEY, "
                + "label TEXT NOT NULL COLLATE NOCASE UNIQUE, ownership TEXT NOT NULL)");
        db.execSQL("CREATE TABLE movement (id INTEGER PRIMARY KEY, "
                + "kind TEXT NOT NULL, volume INTEGER NOT NULL, asset_id INTEGER REFERENCES asset(id), "
                + "reference TEXT NOT NULL, reading TEXT NOT NULL, recorded_at INTEGER NOT NULL)");
        addPilotTables(db);
        addSyncColumns(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE storage RENAME TO legacy_storage");
            createStorage(db);
            db.execSQL("INSERT INTO storage (id,site,name) SELECT id,site,name FROM legacy_storage");
            db.execSQL("DROP TABLE legacy_storage");
            addPilotTables(db);
            db.execSQL("UPDATE movement SET storage_id=1");
        }
        if (oldVersion <= 2) addSyncColumns(db);
    }

    private void addSyncColumns(SQLiteDatabase db) {
        for (String table : new String[]{"movement", "asset", "stock_check"}) {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN public_id TEXT");
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN synced INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN sync_error TEXT");
            db.execSQL("UPDATE " + table + " SET public_id=lower(hex(randomblob(16)))");
            db.execSQL("CREATE UNIQUE INDEX " + table + "_public_id ON " + table + "(public_id)");
        }
        db.execSQL("ALTER TABLE movement ADD COLUMN slip_code TEXT");
        db.execSQL("UPDATE movement SET slip_code=printf('FUEL-%06d', id)");
        db.execSQL("ALTER TABLE movement ADD COLUMN photo_synced INTEGER NOT NULL DEFAULT 0");
        db.execSQL("DROP INDEX unique_station_receipt");
        db.execSQL("CREATE UNIQUE INDEX unique_station_receipt ON movement(station,reference COLLATE NOCASE) "
                + "WHERE station IS NOT NULL AND sync_error IS NULL");
        db.execSQL("CREATE TABLE sync_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
    }

    static String publicId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }


    private void createStorage(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE storage (id INTEGER PRIMARY KEY, site TEXT NOT NULL COLLATE NOCASE, "
                + "name TEXT NOT NULL COLLATE NOCASE, UNIQUE(site,name))");
    }

    private void addPilotTables(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE movement ADD COLUMN storage_id INTEGER REFERENCES storage(id)");
        db.execSQL("ALTER TABLE movement ADD COLUMN station TEXT COLLATE NOCASE");
        db.execSQL("ALTER TABLE movement ADD COLUMN authorised INTEGER");
        db.execSQL("ALTER TABLE movement ADD COLUMN attachment TEXT");
        db.execSQL("ALTER TABLE movement ADD COLUMN erp_reference TEXT COLLATE NOCASE");
        db.execSQL("CREATE UNIQUE INDEX unique_station_receipt ON movement(station,reference COLLATE NOCASE) "
                + "WHERE station IS NOT NULL");
        db.execSQL("CREATE INDEX movement_storage ON movement(storage_id)");
        db.execSQL("CREATE TABLE stock_check (id INTEGER PRIMARY KEY, storage_id INTEGER NOT NULL REFERENCES storage(id), "
                + "expected INTEGER NOT NULL, counted INTEGER NOT NULL, note TEXT NOT NULL, recorded_at INTEGER NOT NULL)");
    }

    static long parseLitres(String text) {
        String quantity = text.trim().replace(',', '.');
        if (!quantity.matches("[0-9]{1,7}(\\.[0-9]{1,3})?")) {
            throw new IllegalArgumentException("Enter litres with up to three decimal places.");
        }
        return new BigDecimal(quantity).movePointRight(3).longValueExact();
    }

    static String litres(long millilitres) {
        return BigDecimal.valueOf(millilitres, 3).stripTrailingZeros().toPlainString() + " L";
    }

    boolean movementSynced(long movementId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT synced FROM movement WHERE id=?", new String[]{Long.toString(movementId)})) {
            return cursor.moveToFirst() && cursor.getInt(0) == 1;
        }
    }

    List<Storage> storages() {
        List<Storage> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, site, name FROM storage ORDER BY id", null)) {
            while (cursor.moveToNext()) {
                result.add(new Storage(cursor.getLong(0), cursor.getString(1), cursor.getString(2)));
            }
        }
        return result;
    }

    Storage storage(long id) {
        for (Storage storage : storages()) {
            if (storage.id == id) return storage;
        }
        return null;
    }

    long setOpeningStock(String site, String name, long volume) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("site", site);
            values.put("name", name);
            long id = db.insertOrThrow("storage", null, values);
            ContentValues opening = movementValues(OPENING, volume, null, "", "");
            opening.put("storage_id", id);
            db.insertOrThrow("movement", null, opening);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    void addAsset(String label, String ownership) {
        ContentValues values = new ContentValues();
        values.put("label", label);
        values.put("ownership", ownership);
        values.put("public_id", publicId());
        getWritableDatabase().insertOrThrow("asset", null, values);
    }

    List<Asset> assets() {
        return queryAssets(" ORDER BY label", null);
    }

    List<Asset> searchAssets(String query, int limit, int offset) {
        return searchAssets(query, "", limit, offset);
    }

    List<Asset> searchAssets(String query, String ownership, int limit, int offset) {
        StringBuilder clause = new StringBuilder();
        List<String> args = new ArrayList<>();
        if (!ownership.isEmpty()) {
            clause.append(" WHERE ownership = ?");
            args.add(ownership);
        }
        if (!query.isEmpty()) {
            clause.append(args.isEmpty() ? " WHERE " : " AND ").append("label LIKE ? ESCAPE '!'");
            args.add("%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        clause.append(" ORDER BY label LIMIT ? OFFSET ?");
        args.add(Integer.toString(limit));
        args.add(Integer.toString(offset));
        return queryAssets(clause.toString(), args.toArray(new String[0]));
    }

    Asset asset(long id) {
        if (id == 0) return null;
        List<Asset> matches = queryAssets(" WHERE id=?", new String[]{Long.toString(id)});
        return matches.isEmpty() ? null : matches.get(0);
    }

    private List<Asset> queryAssets(String clause, String[] arguments) {
        List<Asset> assets = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, label, ownership FROM asset" + clause, arguments)) {
            while (cursor.moveToNext()) {
                assets.add(new Asset(cursor.getLong(0), cursor.getString(1), cursor.getString(2)));
            }
        }
        return assets;
    }

    long balance(long storageId) {
        return balance(getReadableDatabase(), storageId);
    }

    private long balance(SQLiteDatabase db, long storageId) {
        try (Cursor cursor = db.rawQuery(
                "SELECT COALESCE(SUM(volume), 0) FROM movement WHERE storage_id=? AND sync_error IS NULL", args(storageId))) {
            cursor.moveToFirst();
            return cursor.getLong(0);
        }
    }

    long issuedTo(long assetId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(-SUM(volume), 0) FROM movement WHERE asset_id=? AND sync_error IS NULL",
                new String[]{Long.toString(assetId)})) {
            cursor.moveToFirst();
            return cursor.getLong(0);
        }
    }

    FuelTotals fuelTotals(long assetId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(CASE WHEN kind=? THEN -volume ELSE 0 END),0), "
                        + "COALESCE(SUM(CASE WHEN kind=? THEN -volume ELSE 0 END),0) "
                        + "FROM movement WHERE asset_id=? AND sync_error IS NULL",
                new String[]{ISSUE, OUTSIDE, Long.toString(assetId)})) {
            cursor.moveToFirst();
            return new FuelTotals(cursor.getLong(0), cursor.getLong(1));
        }
    }

    long record(long storageId, boolean issue, long volume, Long assetId, String reference, String reading) {
        if (volume <= 0) {
            throw new IllegalArgumentException("Enter a quantity greater than zero.");
        }
        if (issue && assetId == null) {
            throw new IllegalArgumentException("Choose the vehicle or machine receiving fuel.");
        }

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (storage(storageId) == null) {
                throw new IllegalArgumentException("Set up fuel storage before recording fuel.");
            }
            if (issue && volume > balance(db, storageId)) {
                throw new IllegalArgumentException("This issue exceeds the recorded stock. Check the quantity.");
            }
            ContentValues values = movementValues(issue ? ISSUE : RECEIPT, issue ? -volume : volume,
                    issue ? assetId : null, reference, issue ? reading : "");
            values.put("storage_id", storageId);
            long id = db.insertOrThrow("movement", null, values);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    private ContentValues movementValues(String kind, long volume, Long assetId,
                        String reference, String reading) {
        ContentValues values = new ContentValues();
        String publicId = publicId();
        values.put("public_id", publicId);
        values.put("slip_code", "FUEL-" + publicId.substring(0, 12).toUpperCase(Locale.ROOT));
        values.put("kind", kind);
        values.put("volume", volume);
        values.put("asset_id", assetId);
        values.put("reference", reference);
        values.put("reading", reading);
        values.put("recorded_at", System.currentTimeMillis());
        return values;
    }

    long recordOutside(long assetId, String station, String reference, long volume,
                       Long authorised, String attachment) {
        if (volume <= 0 || station.isEmpty() || reference.isEmpty()) {
            throw new IllegalArgumentException("Enter the station, receipt number and actual litres.");
        }
        ContentValues values = movementValues(OUTSIDE, -volume, assetId, reference, "");
        values.put("station", station);
        values.put("authorised", authorised);
        values.put("attachment", attachment);
        return getWritableDatabase().insertOrThrow("movement", null, values);
    }

    List<String> stations() {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT station FROM movement WHERE station IS NOT NULL ORDER BY station", null)) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    List<Movement> pending(int limit) {
        return movements(" WHERE m.kind IN (?,?,?) AND m.erp_reference IS NULL AND m.sync_error IS NULL ORDER BY m.id LIMIT " + limit,
                new String[]{RECEIPT, ISSUE, OUTSIDE});
    }

    void linkErp(long movementId, String reference) {
        ContentValues values = new ContentValues();
        values.put("erp_reference", reference);
        getWritableDatabase().update("movement", values, "id=? AND kind<>?",
                new String[]{Long.toString(movementId), OPENING});
    }

    StockCheck recordCheck(long storageId, long counted, String note) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("storage_id", storageId);
            values.put("public_id", publicId());
            long expected = balance(db, storageId);
            long recordedAt = System.currentTimeMillis();
            values.put("expected", expected);
            values.put("counted", counted);
            values.put("note", note);
            values.put("recorded_at", recordedAt);
            db.insertOrThrow("stock_check", null, values);
            db.setTransactionSuccessful();
            return new StockCheck(expected, counted, note, recordedAt);
        } finally {
            db.endTransaction();
        }
    }

    List<StockCheck> checks(long storageId) {
        List<StockCheck> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT expected,counted,note,recorded_at "
                + "FROM stock_check WHERE storage_id=? ORDER BY id DESC LIMIT 30", args(storageId))) {
            while (cursor.moveToNext()) {
                result.add(new StockCheck(cursor.getLong(0), cursor.getLong(1), cursor.getString(2), cursor.getLong(3)));
            }
        }
        return result;
    }

    private String[] args(long id) {
        return new String[]{Long.toString(id)};
    }

    List<Movement> history(Long assetId, int limit) {
        String where = assetId == null ? "" : " WHERE m.asset_id=?";
        String[] args = assetId == null ? null : new String[]{Long.toString(assetId)};
        return movements(where + " ORDER BY m.recorded_at DESC, m.id DESC LIMIT " + limit, args);
    }

    Movement latestFuelIssue(long assetId) {
        List<Movement> matches = movements(
                " WHERE m.asset_id=? AND m.kind IN (?,?) AND m.sync_error IS NULL"
                        + " ORDER BY m.recorded_at DESC, m.id DESC LIMIT 1",
                new String[]{Long.toString(assetId), ISSUE, OUTSIDE});
        return matches.isEmpty() ? null : matches.get(0);
    }

    Movement movement(long id) {
        List<Movement> matches = movements(" WHERE m.id=?", new String[]{Long.toString(id)});
        return matches.isEmpty() ? null : matches.get(0);
    }

    private List<Movement> movements(String clause, String[] args) {
        List<Movement> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT m.id,m.kind,m.volume,a.label,a.ownership,m.reference,m.reading,m.recorded_at,"
                        + "m.storage_id,m.station,m.authorised,m.attachment,m.erp_reference,m.slip_code,m.sync_error "
                        + "FROM movement m LEFT JOIN asset a ON m.asset_id=a.id" + clause, args)) {
            while (cursor.moveToNext()) {
                result.add(new Movement(cursor.getLong(0), cursor.getString(1), cursor.getLong(2),
                        cursor.getString(3), cursor.getString(4), cursor.getString(5),
                        cursor.getString(6), cursor.getLong(7), cursor.getLong(8), cursor.getString(9),
                        cursor.isNull(10) ? null : cursor.getLong(10), cursor.getString(11), cursor.getString(12), cursor.getString(13), cursor.getString(14)));
            }
        }
        return result;
    }

    static final class FuelTotals {
        final long companyStock;
        final long outsideStations;

        FuelTotals(long companyStock, long outsideStations) {
            this.companyStock = companyStock;
            this.outsideStations = outsideStations;
        }
    }

    static final class Storage {
        final long id;
        final String site;
        final String name;

        Storage(long id, String site, String name) {
            this.id = id;
            this.site = site;
            this.name = name;
        }
    }

    static final class StockCheck {
        final long expected;
        final long counted;
        final String note;
        final long recordedAt;

        StockCheck(long expected, long counted, String note, long recordedAt) {
            this.expected = expected;
            this.counted = counted;
            this.note = note;
            this.recordedAt = recordedAt;
        }
    }

    static final class Asset {
        final long id;
        final String label;
        final String ownership;

        Asset(long id, String label, String ownership) {
            this.id = id;
            this.label = label;
            this.ownership = ownership;
        }

        @Override
        public String toString() {
            return label + " (" + ownership + ")";
        }
    }

    static final class Movement {
        final long id;
        final String kind;
        final long volume;
        final String asset;
        final String ownership;
        final String reference;
        final String reading;
        final long recordedAt;

        final long storageId;
        final String station;
        final Long authorised;
        final String attachment;
        final String erpReference;
        final String slipCode;
        final String syncError;

        Movement(long id, String kind, long volume, String asset, String ownership, String reference,
                 String reading, long recordedAt, long storageId, String station, Long authorised,
                 String attachment, String erpReference, String slipCode, String syncError) {
            this.id = id;
            this.kind = kind;
            this.volume = volume;
            this.asset = asset;
            this.ownership = ownership;
            this.reference = reference;
            this.reading = reading;
            this.storageId = storageId;
            this.station = station;
            this.authorised = authorised;
            this.attachment = attachment;
            this.erpReference = erpReference;
            this.slipCode = slipCode;
            this.syncError = syncError;
            this.recordedAt = recordedAt;
        }

        String slip() {
            return slipCode;
        }
    }
}
