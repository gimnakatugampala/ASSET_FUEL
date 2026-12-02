package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.util.List;

public class OperationsActivity extends FuelActivity {
    static final String STORAGE = "storage";
    static final String OUTSIDE = "outside";
    static final String CHECK = "check";
    static final String REVIEW = "review";
    private static final int PICK_RECEIPT = 1;
    private static final int REVIEW_PAGE_SIZE = 30;

    private FuelStore store;
    private long storageId;
    private String screen;
    private LinearLayout body;
    private LinearLayout footer;
    private LinearLayout outsideDetails;
    private boolean restoreDetails;
    private int outsideStep = 1;
    private String outsideSavedSlip;
    private LinearLayout assetStep;
    private LinearLayout receiptStep;
    private LinearLayout reviewStep;
    private TextView outsideProgress;
    private TextView outsideHeading;
    private Button outsideNext;
    private Button backButton;
    private FuelStore.Asset asset;
    private Uri attachment;
    private Button attachmentButton;
    private Button outsideAssetButton;
    private final ActivityResultLauncher<ScanOptions> scanner =
            registerForActivityResult(new ScanContract(), result -> {
                String contents = result.getContents();
                if (contents == null || outsideAssetButton == null) return;
                FuelStore.Asset scanned = AssetQr.find(store.assets(), contents);
                if (scanned == null) {
                    notifyUser("QR code does not match a registered vehicle or machine.");
                } else {
                    asset = scanned;
                    advanceOutsideAsset();
                }
            });
    private EditText station;
    private EditText receipt;
    private EditText actual;
    private EditText authorised;
    private int reviewLimit = REVIEW_PAGE_SIZE;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new FuelStore(this);
        screen = getIntent().getStringExtra("screen");
        storageId = getIntent().getLongExtra("storage", 0);

        if (state != null) {
            restoreDetails = state.getBoolean("details");
            outsideStep = Math.max(1, Math.min(3, state.getInt("outsideStep", 1)));
            outsideSavedSlip = state.getString("outsideSavedSlip");
            String uri = state.getString("attachment");
            if (uri != null) attachment = Uri.parse(uri);
            long assetId = state.getLong("asset");
            for (FuelStore.Asset item : store.assets()) {
                if (item.id == assetId) asset = item;
            }
        }

        if (asset == null) outsideStep = 1;

        LinearLayout root = column();
        root.setBackgroundColor(SURFACE);
        root.setFocusableInTouchMode(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, window) -> {
            Insets insets = window.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(insets.left + dp(22), insets.top + dp(14), insets.right + dp(22),
                    insets.bottom + dp(14));
            return window;
        });
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView brand = label("ASSET FUEL", 14, true, GREEN);
        brand.setLetterSpacing(0.12f);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        backButton = button(exitLabel(), false, this::leaveScreen);
        header.addView(backButton);
        add(root, header, 0);
        ScrollView scroll = new ScrollView(this);
        if (CHECK.equals(screen)) scroll.setFillViewport(true);
        body = CHECK.equals(screen) ? counterPanel(COUNTER_PAPER) : panel();
        scroll.addView(body);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
        size.topMargin = dp(12);
        root.addView(scroll, size);
        footer = column();
        add(root, footer, 0);
        setContentView(root);
        ViewCompat.requestApplyInsets(root);

        if (STORAGE.equals(screen)) showStorage();
        else if (OUTSIDE.equals(screen)) {
            if (outsideSavedSlip != null) showOutsideSaved();
            else showOutside();
            getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
                @Override public void handleOnBackPressed() { leaveScreen(); }
            });
            if (state != null && station != null) {
                station.setText(state.getString("station", ""));
                receipt.setText(state.getString("receipt", ""));
                actual.setText(state.getString("actual", ""));
                authorised.setText(state.getString("authorised", ""));
                updateOutsideStep();
            }
        } else if (CHECK.equals(screen)) showChecks();
        else if (REVIEW.equals(screen)) showReview();
        else finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (asset != null) state.putLong("asset", asset.id);
        if (attachment != null) state.putString("attachment", attachment.toString());
        state.putInt("outsideStep", outsideStep);
        state.putString("outsideSavedSlip", outsideSavedSlip);
        state.putBoolean("details", outsideDetails != null && outsideDetails.getVisibility() == android.view.View.VISIBLE);
        if (station != null) {
            state.putString("station", value(station));
            state.putString("receipt", value(receipt));
            state.putString("actual", value(actual));
            state.putString("authorised", value(authorised));
        }
    }

    @Override
    protected void onDestroy() {
        store.close();
        super.onDestroy();
    }

    private String exitLabel() {
        return getIntent().getBooleanExtra("standalone", false) ? "Close" : "Back to jobs";
    }

    private void leaveScreen() {
        if (OUTSIDE.equals(screen) && outsideSavedSlip == null && outsideStep > 1) {
            outsideStep--;
            updateOutsideStep();
            return;
        }
        if (!OUTSIDE.equals(screen) || outsideSavedSlip != null || (asset == null && attachment == null && value(station).isEmpty()
                && value(receipt).isEmpty() && value(actual).isEmpty() && value(authorised).isEmpty())) {
            finish();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Leave without saving?")
                .setMessage("The filling station entry has not been saved.")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard entry", (dialog, which) -> finish()).show();
    }

    private void heading(String title, String subtitle) {
        body.removeAllViews();
        add(body, sectionBanner(title, subtitle), 0);
    }

    private void showStorage() {
        heading("Storage register", "Storage points and recorded fuel balances");
        for (FuelStore.Storage storage : store.storages()) {
            LinearLayout entry = counterPanel(COUNTER_MINT);
            add(entry, label(location(storage), 18, true, COUNTER_INK), 0);
            add(entry, label(FuelStore.litres(store.balance(storage.id)), 29, true, COUNTER_DEEP), 5);
            add(body, entry, 12);
        }
        EditText site = field(body, "Site name", "", false, 50);
        EditText storage = field(body, "Storage name", "", false, 50);
        EditText opening = field(body, "Physically checked opening litres", "0", true, 11);
        add(body, button("Add storage point", true, () -> {
            if (value(site).isEmpty()) {
                site.setError("Enter a site name.");
                return;
            }
            if (value(storage).isEmpty()) {
                storage.setError("Enter a storage name.");
                return;
            }
            Long litres = litresFrom(opening);
            if (litres == null) return;
            try {
                store.setOpeningStock(value(site), value(storage), litres);
                hideKeyboard(opening);
                showStorage();
                syncNow();
            } catch (SQLiteConstraintException error) {
                storage.setError("This storage point is already registered at this site.");
            } catch (SQLiteException error) {
                notifyUser("Could not save the storage point.");
            }
        }), 16);
    }

    private void showOutside() {
        outsideProgress = label("", 14, true, COUNTER_DIM);
        add(body, sectionBanner("Outside fuel", "Record a filling station receipt"), 0);
        add(body, outsideProgress, 16);
        outsideHeading = label("", 34, true, COUNTER_DEEP);
        ViewCompat.setAccessibilityHeading(outsideHeading, true);
        add(body, outsideHeading, 6);

        assetStep = column();
        add(body, assetStep, 16);
        add(assetStep, button("Scan QR code", true, () -> scanner.launch(AssetQr.options())), 0);
        outsideAssetButton = button("Choose from list", false, this::chooseOutsideAsset);
        add(assetStep, outsideAssetButton, 10);

        receiptStep = column();
        add(body, receiptStep, 0);
        station = field(receiptStep, "Filling station and branch", "e.g. Central Fuel Station", false, 70);
        List<String> stations = store.stations();
        if (!stations.isEmpty()) {
            add(receiptStep, button("Use a previous station", false, () ->
                    new AlertDialog.Builder(this).setTitle("Filling station")
                            .setItems(stations.toArray(new String[0]),
                                    (dialog, which) -> station.setText(stations.get(which)))
                            .setNegativeButton("Cancel", null).show()), 6);
        }
        receipt = field(receiptStep, "Receipt number", "", false, 60);
        actual = field(receiptStep, "Litres shown on receipt", "e.g. 48", true, 11);
        actual.setTextSize(24);
        attachmentButton = button(attachment == null ? "Attach receipt photo" : "Receipt photo attached · Replace",
                false, this::pickReceipt);
        add(receiptStep, attachmentButton, 12);
        outsideDetails = column();
        authorised = field(outsideDetails, "Authorised litres", "", true, 11);
        optionalDetails(receiptStep, outsideDetails, restoreDetails, 8);

        reviewStep = column();
        add(body, reviewStep, 14);
        outsideNext = button("Next · Check entry", true, this::nextOutside);
        outsideNext.setTextSize(19);
        outsideNext.setMinHeight(dp(60));
        add(footer, outsideNext, 12);
        if (outsideStep == 1) updateOutsideStep();
    }

    private void updateOutsideStep() {
        outsideProgress.setText("Outside fuel  ·  Step " + outsideStep + " of 3");
        outsideHeading.setText(outsideStep == 1 ? "Which vehicle or machine?" :
                outsideStep == 2 ? "Enter the receipt details" : "Check before saving");
        backButton.setText(outsideStep == 1 ? exitLabel() : "Back");
        assetStep.setVisibility(outsideStep == 1 ? android.view.View.VISIBLE : android.view.View.GONE);
        receiptStep.setVisibility(outsideStep == 2 ? android.view.View.VISIBLE : android.view.View.GONE);
        reviewStep.setVisibility(outsideStep == 3 ? android.view.View.VISIBLE : android.view.View.GONE);
        outsideNext.setVisibility(outsideStep == 1 ? android.view.View.GONE : android.view.View.VISIBLE);
        outsideNext.setText(outsideStep == 3 ? "Save outside fuel entry" : "Next · Check entry");
        if (outsideStep == 3) {
            reviewStep.removeAllViews();
            reviewStep.setPadding(dp(18), dp(14), dp(18), dp(14));
            reviewStep.setBackground(shape(TINT, TINT, 16));
            add(reviewStep, label(FuelStore.litres(FuelStore.parseLitres(value(actual))), 40, true, GREEN), 0);
            add(reviewStep, label(asset.toString(), 22, true, INK), 5);
            add(reviewStep, label(value(station), 17, false, MUTED), 8);
            add(reviewStep, label("Receipt " + value(receipt), 17, false, MUTED), 5);
            if (attachment != null) add(reviewStep, label("Receipt photo attached", 16, false, MUTED), 5);
            if (!value(authorised).isEmpty()) add(reviewStep,
                    label("Authorised " + FuelStore.litres(FuelStore.parseLitres(value(authorised))), 16, false, MUTED), 5);
        }
    }

    private void nextOutside() {
        if (outsideStep == 3) {
            saveOutside();
            return;
        }
        if (value(station).isEmpty()) {
            station.setError("Enter the filling station and branch.");
            station.requestFocus();
            return;
        }
        if (value(receipt).isEmpty()) {
            receipt.setError("Enter the receipt number.");
            receipt.requestFocus();
            return;
        }
        Long litres = litresFrom(actual);
        if (litres == null) return;
        if (litres <= 0) {
            actual.setError("Enter more than zero litres.");
            actual.requestFocus();
            return;
        }
        if (!value(authorised).isEmpty() && litresFrom(authorised) == null) return;
        hideKeyboard(actual);
        outsideStep = 3;
        updateOutsideStep();
    }

    private void advanceOutsideAsset() {
        outsideStep = 2;
        updateOutsideStep();
    }

    private void chooseOutsideAsset() {
        List<FuelStore.Asset> assets = store.assets();
        if (assets.isEmpty()) {
            notifyUser("Ask your supervisor to register the vehicle or machine first.");
            return;
        }
        pickAsset(assets, selected -> {
            asset = selected;
            advanceOutsideAsset();
        });
    }

    private void showOutsideSaved() {
        heading("Saved", "Outside fuel entry " + outsideSavedSlip);
        footer.removeAllViews();
        backButton.setVisibility(android.view.View.GONE);
        add(footer, button(exitLabel(), true, this::finish), 12);
    }

    private void saveOutside() {
        if (asset == null) {
            notifyUser("Choose the vehicle or machine first.");
            return;
        }
        if (value(station).isEmpty()) {
            station.setError("Enter the filling station and branch.");
            return;
        }
        if (value(receipt).isEmpty()) {
            receipt.setError("Enter the receipt number.");
            return;
        }
        Long litres = litresFrom(actual);
        if (litres == null) return;
        Long approved = null;
        if (!value(authorised).isEmpty()) {
            approved = litresFrom(authorised);
            if (approved == null) return;
        }
        try {
            long id = store.recordOutside(asset.id, value(station), value(receipt), litres, approved,
                    attachment == null ? null : attachment.toString());
            outsideSavedSlip = store.movement(id).slip();
            showOutsideSaved();
            syncNow();
        } catch (IllegalArgumentException error) {
            actual.setError(error.getMessage());
        } catch (SQLiteConstraintException error) {
            outsideStep = 2;
            updateOutsideStep();
            receipt.setError("This receipt is already recorded for that station.");
        } catch (SQLiteException error) {
            notifyUser("Could not save the outside fuel entry.");
        }
    }

    private void pickReceipt() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(intent, PICK_RECEIPT);
        } catch (ActivityNotFoundException error) {
            notifyUser("No photo picker is available on this tablet.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RECEIPT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            attachment = uri;
            attachmentButton.setText("Receipt photo attached · Replace");
        } catch (SecurityException error) {
            notifyUser("Could not retain access to that photo. Choose another file.");
        }
    }

    private void showChecks() {
        FuelStore.Storage storage = store.storage(storageId);
        if (storage == null) {
            heading("Physical stock check", "Set up a storage point before recording a physical count.");
            add(body, button("Set up storage", true, () -> {
                startActivity(new Intent(this, OperationsActivity.class).putExtra("screen", STORAGE));
                finish();
            }), 14);
            return;
        }
        body.removeAllViews();
        boolean wide = getResources().getConfiguration().screenWidthDp >= 620;
        TextView title = label("Check stock", wide ? 43 : 32, true, COUNTER_INK);
        title.setLetterSpacing(-0.04f);
        ViewCompat.setAccessibilityHeading(title, true);
        add(body, sectionBanner("Check stock", location(storage)), 0);

        LinearLayout input = counterPanel(COUNTER_WHITE);
        add(input, label("Count the fuel", 24, true, COUNTER_INK), 0);
        add(input, label("Enter how many litres you measured.", 16, false, COUNTER_DIM), 5);
        EditText measured = field(input, "Measured litres", "e.g. 188", true, 11);
        measured.setTextSize(27);
        EditText note = field(input, "Note (optional)", "", false, 120);
        Button save = button("Save stock check", true, () -> {
            Long litres = litresFrom(measured);
            if (litres == null) return;
            try {
                store.recordCheck(storageId, litres, value(note));
                hideKeyboard(measured);
                showChecks();
                notifyUser("Stock check saved.");
                syncNow();
            } catch (SQLiteException error) {
                notifyUser("Could not save the stock check.");
            }
        });
        save.setMinHeight(dp(64));
        save.setTextSize(19);
        add(input, save, 16);

        LinearLayout overview = column();
        LinearLayout recorded = counterPanel(COUNTER_MINT);
        add(recorded, label("Recorded stock", 16, true, COUNTER_DIM), 0);
        add(recorded, label(FuelStore.litres(store.balance(storageId)), 48, true, COUNTER_DEEP), 3);
        add(overview, recorded, 0);
        LinearLayout checks = counterPanel(COUNTER_WHITE);
        add(checks, label("Recent checks", 23, true, COUNTER_INK), 0);
        List<FuelStore.StockCheck> recent = store.checks(storageId);
        if (recent.isEmpty()) {
            add(checks, label("No stock checks yet.", 16, false, COUNTER_DIM), 8);
        }
        for (FuelStore.StockCheck check : recent) {
            add(checks, label(formatDifference(check.counted - check.expected), 18, true, COUNTER_INK), 12);
            add(checks, label(MainActivity.formatTime(check.recordedAt) + "  ·  Counted "
                    + FuelStore.litres(check.counted) + "  ·  Recorded " + FuelStore.litres(check.expected)
                    + (check.note.isEmpty() ? "" : "\n" + check.note), 15, false, COUNTER_DIM), 3);
        }
        fillHeight(overview, checks, 14);
        fillHeight(body, splitPane(input, overview, wide, 1.12f, 1f), 18);
    }

    private void showReview() {
        boolean shared = FuelSync.configured(this);
        heading("ERP review", shared
                ? "Use the shared office dashboard to link posted ERP document numbers."
                : "After posting in Business Central, link the ERP document number here.");
        List<FuelStore.Movement> pending = store.pending(reviewLimit + 1);
        if (pending.isEmpty()) {
            add(body, label("No entries awaiting an ERP reference.", 16, false, MUTED), 14);
            return;
        }
        for (int i = 0; i < Math.min(reviewLimit, pending.size()); i++) {
            FuelStore.Movement item = pending.get(i);
            add(body, label(item.slip() + "  ·  " + item.kind + "  ·  "
                    + FuelStore.litres(Math.abs(item.volume)), 16, true, INK), 14);
            FuelStore.Storage source = store.storage(item.storageId);
            String details = source == null ? item.station : location(source);
            if (item.asset != null) details += "  ·  " + item.asset;
            if (!item.reference.isEmpty()) details += "\nSource document " + item.reference;
            if (item.authorised != null) {
                details += "\nAuthorised " + FuelStore.litres(item.authorised) + "  ·  "
                        + formatDifference(-item.volume - item.authorised);
            }
            add(body, label(details, 14, false, MUTED), 3);
            LinearLayout actions = new LinearLayout(this);
            if (!shared) addWeighted(actions, button("Link ERP document", false, () -> linkErp(item)), false);
            if (item.attachment != null) {
                addWeighted(actions, button("View receipt photo", false, () -> viewPhoto(item.attachment)), true);
            }
            if (actions.getChildCount() > 0) add(body, actions, 6);
        }
        if (pending.size() > reviewLimit) {
            add(body, button("Show more", false, () -> {
                reviewLimit += REVIEW_PAGE_SIZE;
                showReview();
            }), 12);
        }
    }

    private void linkErp(FuelStore.Movement item) {
        LinearLayout input = column();
        input.setPadding(dp(20), 0, dp(20), dp(12));
        EditText reference = field(input, "Posted ERP document number", "", false, 60);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(item.slip()).setView(input)
                .setNegativeButton("Cancel", null).setPositiveButton("Link", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (value(reference).isEmpty()) {
                reference.setError("Enter the ERP document number.");
                return;
            }
            try {
                store.linkErp(item.id, value(reference));
                dialog.dismiss();
                showReview();
            } catch (SQLiteException error) {
                reference.setError("Could not save the document link.");
            }
        }));
        dialog.show();
    }

    private Long litresFrom(EditText field) {
        try {
            return FuelStore.parseLitres(value(field));
        } catch (IllegalArgumentException error) {
            field.setError(error.getMessage());
            return null;
        }
    }

    static String formatDifference(long difference) {
        if (difference == 0) return "Matched";
        return FuelStore.litres(Math.abs(difference)) + (difference < 0 ? " short" : " over");
    }

    private String location(FuelStore.Storage storage) {
        return storage.site + " / " + storage.name;
    }
}
