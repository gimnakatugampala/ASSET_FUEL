package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.view.Gravity;
import android.view.View;
import android.widget.AutoCompleteTextView;
import android.widget.ArrayAdapter;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.content.FileProvider;

import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.util.List;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class OperationsActivity extends FuelActivity {
    static final String STORAGE = "storage";
    static final String OUTSIDE = "outside";
    static final String CHECK = "check";
    static final String REVIEW = "review";
    private static final int PICK_RECEIPT = 1;
    private static final int REVIEW_PAGE_SIZE = 30;
    private static final int ASSET_PAGE_SIZE = 20;
    private static final int OUTSIDE_GREEN = 0xff0f6e56;
    private static final int OUTSIDE_CREAM = 0xfff4f1ea;

    private FuelStore store;
    private long storageId;
    private String screen;
    private LinearLayout body;
    private LinearLayout footer;
    private int outsideStep = 1;
    private String outsideSavedSlip;
    private long outsideSavedId;
    private boolean duplicateReceipt;
    private boolean unclearReceipt;
    private LinearLayout assetStep;
    private EditText assetQuery;
    private FuelStore.Asset pendingAsset;
    private int assetOffset;
    private String outsideAssetSearch = "";
    private LinearLayout assetPicker, assetConfirmation, reviewStep, outsideDetails;
    private TextView outsideProgress, outsideHeading, deskTitle;
    private Button outsideNext, attachmentButton, viewAttachmentButton;
    private boolean restoreDetails;

    private void setDeskTitle(String title) { deskTitle.setText(title); }

    private LinearLayout captureStep;
    private LinearLayout receiptStep;
    private ImageView receiptPreview;
    private final ExecutorService photoLoader = Executors.newSingleThreadExecutor();
    private Button backButton;
    private FuelStore.Asset asset;
    private Uri attachment;
    private Uri pendingCapture;
    private final ActivityResultLauncher<Uri> receiptCamera = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), captured -> {
                Uri photo = pendingCapture;
                pendingCapture = null;
                if (photo == null) return;
                if (captured) {
                    attachment = photo;
                    updateReceiptPhoto();
                } else {
                    getContentResolver().delete(photo, null, null);
                }
            });
    private final ActivityResultLauncher<ScanOptions> scanner =
            registerForActivityResult(new ScanContract(), result -> {
                String contents = result.getContents();
                if (contents == null || outsideStep != 1 || assetStep == null) return;
                FuelStore.Asset scanned = AssetQr.find(store.assets(), contents);
                if (scanned == null) {
                    notifyUser("QR code does not match a registered vehicle or machine.");
                } else {
                    confirmOutsideAsset(scanned);
                }
            });
    private EditText station;
    private EditText receipt;
    private EditText actual;
    private EditText authorised;
    private EditText measuredStock;
    private EditText stockNote;
    private FuelStore.StockCheck savedStockCheck;
    private int reviewLimit = REVIEW_PAGE_SIZE;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new FuelStore(this);
        screen = getIntent().getStringExtra("screen");
        storageId = getIntent().getLongExtra("storage", 0);

        if (state != null) {
            restoreDetails = state.getBoolean("details");
            if (state.containsKey("checkTime")) {
                savedStockCheck = new FuelStore.StockCheck(state.getLong("checkExpected"),
                        state.getLong("checkCounted"), state.getString("checkNote", ""), state.getLong("checkTime"));
            }
            outsideStep = Math.max(1, Math.min(4, state.getInt("outsideStep", 1)));
            if (!state.getBoolean("outsideCaptureStep") && outsideStep > 1) outsideStep++;
            outsideStep = Math.min(4, outsideStep);
            outsideSavedSlip = state.getString("outsideSavedSlip");
            outsideSavedId = state.getLong("outsideSavedId");
            duplicateReceipt = state.getBoolean("duplicateReceipt");
            unclearReceipt = state.getBoolean("unclearReceipt");
            String uri = state.getString("attachment");
            if (uri != null) attachment = Uri.parse(uri);
            String pending = state.getString("pendingCapture");
            if (pending != null) pendingCapture = Uri.parse(pending);
            long assetId = state.getLong("asset");
            asset = store.asset(assetId);
            pendingAsset = store.asset(state.getLong("pendingAsset"));
            assetOffset = Math.max(0, state.getInt("assetOffset"));
            outsideAssetSearch = state.getString("assetQuery", "");
        }

        if (asset == null) outsideStep = 1;

        LinearLayout root = column();
        boolean outside = OUTSIDE.equals(screen);
        boolean fieldDesk = outside || CHECK.equals(screen);
        root.setBackgroundColor(fieldDesk ? OUTSIDE_CREAM : SURFACE);
        root.setFocusableInTouchMode(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, window) -> {
            Insets insets = window.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(insets.left + dp(fieldDesk ? 0 : 22), insets.top + dp(fieldDesk ? 0 : 14),
                    insets.right + dp(fieldDesk ? 0 : 22), insets.bottom + dp(14));
            return window;
        });
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView brand = label(outside ? "Outside station fuel" : fieldDesk ? "Check stock" : "ASSET FUEL",
                fieldDesk ? 17 : 14, true, fieldDesk ? COUNTER_WHITE : GREEN);
        deskTitle = brand;
        if (fieldDesk) {
            header.setMinimumHeight(dp(56));
            header.setBackgroundColor(OUTSIDE_GREEN);
            header.setPadding(dp(18), dp(4), dp(18), dp(4));
        } else brand.setLetterSpacing(0.12f);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        backButton = button(exitLabel(), false, this::leaveScreen);
        header.addView(backButton);
        if (fieldDesk) {
            header.removeView(backButton);
            backButton.setText("‹");
            backButton.setContentDescription("Back");
            backButton.setTextColor(COUNTER_WHITE);
            backButton.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            backButton.setMinWidth(dp(48));
            backButton.setMinimumWidth(dp(48));
            header.addView(backButton, 0, new LinearLayout.LayoutParams(dp(48), dp(48)));
            Button home = button("Home", false, outside ? this::outsideHome : this::finish);
            home.setTextColor(COUNTER_WHITE);
            home.setBackground(shape(OUTSIDE_GREEN, 0x88ffffff, 8));
            header.addView(home);
        }
        add(root, header, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = fieldDesk ? column() : panel();
        if (fieldDesk) body.setPadding(dp(28), 0, dp(28), dp(12));
        scroll.addView(body);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
        size.topMargin = dp(12);
        root.addView(scroll, size);
        footer = column();
        if (outside) footer.setPadding(dp(18), 0, dp(18), 0);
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
                if (outsideStep == 1 && pendingAsset != null) confirmOutsideAsset(pendingAsset);
            }
        } else if (CHECK.equals(screen)) {
            if (savedStockCheck != null) showStockCheckSaved();
            else {
                showChecks();
                if (state != null && measuredStock != null) {
                    measuredStock.setText(state.getString("measuredStock", ""));
                    stockNote.setText(state.getString("stockNote", ""));
                }
            }
        }
        else if (REVIEW.equals(screen)) showReview();
        else finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (asset != null) state.putLong("asset", asset.id);
        if (pendingAsset != null) state.putLong("pendingAsset", pendingAsset.id);
        if (assetQuery != null) state.putString("assetQuery", value(assetQuery));
        state.putBoolean("details", outsideDetails != null && outsideDetails.getVisibility() == android.view.View.VISIBLE);
        state.putInt("assetOffset", assetOffset);
        if (attachment != null) state.putString("attachment", attachment.toString());
        if (pendingCapture != null) state.putString("pendingCapture", pendingCapture.toString());
        state.putBoolean("outsideCaptureStep", true);
        state.putInt("outsideStep", outsideStep);
        state.putString("outsideSavedSlip", outsideSavedSlip);
        state.putLong("outsideSavedId", outsideSavedId);
        state.putBoolean("duplicateReceipt", duplicateReceipt);
        state.putBoolean("unclearReceipt", unclearReceipt);
        if (station != null) {
            state.putString("station", value(station));
            state.putString("receipt", value(receipt));
            state.putString("actual", value(actual));
            state.putString("authorised", value(authorised));
        }
        if (savedStockCheck != null) {
            state.putLong("checkExpected", savedStockCheck.expected);
            state.putLong("checkCounted", savedStockCheck.counted);
            state.putString("checkNote", savedStockCheck.note);
            state.putLong("checkTime", savedStockCheck.recordedAt);
        } else if (measuredStock != null) {
            state.putString("measuredStock", value(measuredStock));
            state.putString("stockNote", value(stockNote));
        }
    }

    @Override
    protected void onDestroy() {
        photoLoader.shutdownNow();
        store.close();
        super.onDestroy();
    }

    private String exitLabel() {
        return getIntent().getBooleanExtra("standalone", false) ? "Close" : "Back to jobs";
    }

    private void leaveScreen() {
        if (!OUTSIDE.equals(screen) || outsideSavedSlip != null) {
            finish();
        } else if (duplicateReceipt || unclearReceipt) {
            duplicateReceipt = false;
            unclearReceipt = false;
            updateOutsideStep();
        } else if (outsideStep == 1 && pendingAsset != null) {
            showOutsideAssetPicker();
        } else if (outsideStep > 1) {
            outsideStep--;
            updateOutsideStep();
        } else outsideHome();
    }

    private void outsideHome() {
        if (outsideSavedSlip != null || (asset == null && attachment == null && value(station).isEmpty()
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
        add(body, outsideProgress, 0);
        outsideHeading = label("", 34, true, COUNTER_DEEP);
        ViewCompat.setAccessibilityHeading(outsideHeading, true);
        add(body, outsideHeading, 6);

        assetStep = column();
        add(body, assetStep, 16);
        buildOutsideAssetPicker();
        assetConfirmation = counterPanel(COUNTER_WHITE);
        add(assetStep, assetConfirmation, 0);
        assetConfirmation.setVisibility(android.view.View.GONE);

        LinearLayout captureTarget = counterPanel(COUNTER_WHITE);
        captureTarget.setGravity(Gravity.CENTER);
        captureTarget.setMinimumHeight(dp(240));
        ImageView receiptIcon = new ImageView(this);
        receiptIcon.setImageResource(R.drawable.ic_job_outside);
        receiptIcon.setColorFilter(GREEN);
        captureTarget.addView(receiptIcon, new LinearLayout.LayoutParams(dp(72), dp(72)));
        TextView hint = label("Capture the full station receipt", 16, false, COUNTER_DIM);
        hint.setGravity(Gravity.CENTER);
        add(captureTarget, hint, 12);
        LinearLayout captureActions = column();
        captureActions.setGravity(Gravity.CENTER_VERTICAL);
        add(captureActions, button("Capture receipt", true, this::captureReceipt), 0);
        attachmentButton = button("Choose an existing photo", false, this::pickReceipt);
        add(captureActions, attachmentButton, 8);
        viewAttachmentButton = button("View attached photo", false,
                () -> { if (attachment != null) viewPhoto(attachment.toString()); });
        add(captureActions, viewAttachmentButton, 8);
        captureStep = splitPane(captureTarget, captureActions,
                getResources().getConfiguration().screenWidthDp >= 720, 1.65f, 1f);
        add(body, captureStep, 14);
        updateReceiptPhoto();

        LinearLayout reviewFields = column();
        LinearLayout original = counterPanel(COUNTER_WHITE);
        add(original, label("Original receipt", 16, true, COUNTER_INK), 0);
        receiptPreview = new ImageView(this);
        receiptPreview.setContentDescription("Attached station receipt");
        receiptPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        original.addView(receiptPreview, new LinearLayout.LayoutParams(-1, dp(210)));
        add(original, button("View original", false, () -> viewPhoto(attachment.toString())), 8);
        receiptStep = splitPane(reviewFields, original, getResources().getConfiguration().screenWidthDp >= 720, 1.6f, 1f);
        add(body, receiptStep, 0);
        refreshReceiptPreview();
        station = field(reviewFields, "Filling station and branch", "e.g. Central Fuel Station", false, 70);
        List<String> stations = store.stations();
        if (!stations.isEmpty()) {
            add(reviewFields, button("Use a previous station", false, () ->
                    new AlertDialog.Builder(this).setTitle("Filling station")
                            .setItems(stations.toArray(new String[0]),
                                    (dialog, which) -> station.setText(stations.get(which)))
                            .setNegativeButton("Cancel", null).show()), 6);
        }
        receipt = field(reviewFields, "Receipt number", "", false, 60);
        actual = field(reviewFields, "Litres shown on receipt", "e.g. 48", true, 11);
        actual.setTextSize(24);
        outsideDetails = column();
        authorised = field(outsideDetails, "Authorised litres", "", true, 11);
        optionalDetails(reviewFields, outsideDetails, restoreDetails, 8);

        reviewStep = column();
        add(body, reviewStep, 14);
        outsideNext = button("Next · Check entry", true, this::nextOutside);
        outsideNext.setTextSize(19);
        outsideNext.setMinHeight(dp(60));
        add(footer, outsideNext, 12);
        if (outsideStep == 1) updateOutsideStep();
    }

    private void updateOutsideStep() {
        outsideProgress.setText(outsideStep == 1 ? "Step 1 of 4" : asset.label + "  ·  Step " + outsideStep + " of 4");
        outsideHeading.setText(outsideStep == 1 ? "Choose vehicle or machine" :
                outsideStep == 2 ? "Capture station receipt" :
                outsideStep == 3 ? "Enter receipt details" : "Check before saving");
        setDeskTitle(outsideHeading.getText().toString());
        outsideHeading.setVisibility(android.view.View.GONE);
        backButton.setContentDescription(outsideStep == 1 ? exitLabel() : "Back");
        assetStep.setVisibility(outsideStep == 1 ? android.view.View.VISIBLE : android.view.View.GONE);
        captureStep.setVisibility(outsideStep == 2 ? android.view.View.VISIBLE : android.view.View.GONE);
        receiptStep.setVisibility(outsideStep == 3 ? android.view.View.VISIBLE : android.view.View.GONE);
        reviewStep.setVisibility(outsideStep == 4 ? android.view.View.VISIBLE : android.view.View.GONE);
        outsideNext.setVisibility(outsideStep == 1 ? android.view.View.GONE : android.view.View.VISIBLE);
        outsideNext.setText(outsideStep == 4 ? "Save outside fuel entry" : outsideStep == 3 ? "Check entry"
                : attachment == null ? "Enter details without photo" : "Enter receipt details");
        if (outsideStep == 4) {
            reviewStep.removeAllViews();
            reviewStep.setPadding(dp(18), dp(14), dp(18), dp(14));
            reviewStep.setBackground(shape(TINT, TINT, 16));
            add(reviewStep, label(FuelStore.litres(FuelStore.parseLitres(value(actual))), 40, true, GREEN), 0);
            add(reviewStep, label(asset.toString(), 22, true, INK), 5);
            add(reviewStep, label(value(station), 17, false, MUTED), 8);
            add(reviewStep, label("Receipt " + value(receipt), 17, false, MUTED), 5);
            add(reviewStep, label("Company store stock stays unchanged.", 15, false, MUTED), 8);
            if (attachment != null) {
                add(reviewStep, button("View receipt photo", false, () -> viewPhoto(attachment.toString())), 8);
            } else add(reviewStep, label("No receipt photo attached", 15, false, MUTED), 8);
            if (!value(authorised).isEmpty()) {
                long approved = FuelStore.parseLitres(value(authorised));
                long difference = FuelStore.parseLitres(value(actual)) - approved;
                add(reviewStep, label("Authorised " + FuelStore.litres(approved)
                        + " · Difference " + FuelStore.litres(difference), 16, false, MUTED), 5);
            }
        }
    }

    private void nextOutside() {
        if (outsideStep == 4) {
            saveOutside();
            return;
        }
        if (outsideStep == 2) {
            outsideStep = 3;
            updateOutsideStep();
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
        outsideStep = 4;
        updateOutsideStep();
    }

    private void buildOutsideAssetPicker() {
        assetPicker = column();
        LinearLayout scan = counterPanel(COUNTER_WHITE);
        add(scan, label("Scan asset QR label", 24, true, COUNTER_INK), 0);
        add(scan, button("Open camera", true, () -> scanner.launch(AssetQr.options())), 12);
        LinearLayout search = counterPanel(COUNTER_WHITE);
        assetQuery = field(search, "Search vehicles and machines", "Registration or machine ID", false, 55);
        assetQuery.setText(outsideAssetSearch);
        LinearLayout pages = new LinearLayout(this);
        add(search, pages, 6);
        LinearLayout entries = column();
        add(search, entries, 6);
        Runnable render = () -> renderOutsideAssets(pages, entries);
        assetQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                assetOffset = 0;
                render.run();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        render.run();
        boolean wide = getResources().getConfiguration().screenWidthDp >= 620;
        add(assetPicker, splitPane(scan, search, wide, 1f, 1.5f), 0);
        add(assetStep, assetPicker, 0);
    }

    private void renderOutsideAssets(LinearLayout pages, LinearLayout entries) {
        pages.removeAllViews();
        entries.removeAllViews();
        List<FuelStore.Asset> assets = store.searchAssets(value(assetQuery), ASSET_PAGE_SIZE + 1, assetOffset);
        if (assets.isEmpty()) {
            add(entries, label("No matching vehicles or machines.", 16, false, COUNTER_DIM), 6);
            return;
        }
        if (assetOffset > 0) pages.addView(button("Previous", false, () -> {
            assetOffset -= ASSET_PAGE_SIZE;
            renderOutsideAssets(pages, entries);
        }));
        if (assets.size() > ASSET_PAGE_SIZE) pages.addView(button("Next", false, () -> {
            assetOffset += ASSET_PAGE_SIZE;
            renderOutsideAssets(pages, entries);
        }));
        for (int i = 0; i < Math.min(assets.size(), ASSET_PAGE_SIZE); i++) {
            FuelStore.Asset candidate = assets.get(i);
            add(entries, button(candidate.label + " · " + candidate.ownership, false, () -> {
                hideKeyboard(assetQuery);
                confirmOutsideAsset(candidate);
            }), 6);
        }
    }

    private void showOutsideAssetPicker() {
        pendingAsset = null;
        assetPicker.setVisibility(android.view.View.VISIBLE);
        assetConfirmation.setVisibility(android.view.View.GONE);
        outsideHeading.setText("Choose vehicle or machine");
    }

    private void confirmOutsideAsset(FuelStore.Asset selected) {
        pendingAsset = selected;
        outsideHeading.setText("Confirm vehicle or machine");
        assetPicker.setVisibility(android.view.View.GONE);
        assetConfirmation.setVisibility(android.view.View.VISIBLE);
        assetConfirmation.removeAllViews();
        add(assetConfirmation, label(selected.label, 30, true, COUNTER_INK), 0);
        add(assetConfirmation, label(selected.ownership, 16, false, COUNTER_DIM), 4);
        add(assetConfirmation, button("Use this asset", true, () -> {
            asset = selected;
            showOutsideAssetPicker();
            outsideStep = 2;
            updateOutsideStep();
        }), 14);
        add(assetConfirmation, button("Choose again", false, this::showOutsideAssetPicker), 8);
    }

    private void showOutsideSaved() {
        setDeskTitle("Saved");
        body.removeAllViews();
        footer.removeAllViews();
        outsideNext = null;
        LinearLayout result = column();
        result.setGravity(Gravity.CENTER_VERTICAL);
        FuelStore.Movement saved = store.movement(outsideSavedId);
        add(result, label("Outside fuel recorded", 28, true, COUNTER_INK), 0);
        if (saved != null) add(result, label(FuelStore.litres(Math.abs(saved.volume)) + " given to " + saved.asset, 20, true, GREEN), 12);
        add(result, label("Record " + outsideSavedSlip, 16, false, COUNTER_DIM), 8);
        add(result, label("Company store stock stays unchanged.", 16, false, COUNTER_DIM), 8);
        LinearLayout actions = column();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        add(actions, button("Done", true, this::finish), 0);
        if (attachment != null) add(actions, button("View receipt photo", false, () -> viewPhoto(attachment.toString())), 8);
        add(body, splitPane(result, actions, getResources().getConfiguration().screenWidthDp >= 720, 1.65f, 1f), 0);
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
            outsideSavedId = id;
            outsideSavedSlip = store.movement(id).slip();
            showOutsideSaved();
            syncNow();
        } catch (IllegalArgumentException error) {
            actual.setError(error.getMessage());
        } catch (SQLiteConstraintException error) {
            outsideStep = 3;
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

    private void captureReceipt() {
        File directory = new File(getFilesDir(), "receipts");
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Could not create receipt directory");
            }
            File photo = File.createTempFile("receipt-", ".jpg", directory);
            pendingCapture = FileProvider.getUriForFile(this, getPackageName() + ".receipts", photo);
            receiptCamera.launch(pendingCapture);
        } catch (IOException | RuntimeException error) {
            if (pendingCapture != null) getContentResolver().delete(pendingCapture, null, null);
            pendingCapture = null;
            notifyUser("Camera unavailable. Choose a photo or enter the receipt details.");
        }
    }

    private void refreshReceiptPreview() {
        if (receiptPreview == null) return;
        Uri photo = attachment;
        ((View) receiptPreview.getParent()).setVisibility(photo == null ? View.GONE : View.VISIBLE);
        if (photo == null || photo.equals(receiptPreview.getTag())) return;
        receiptPreview.setTag(photo);
        receiptPreview.setImageDrawable(null);
        photoLoader.execute(() -> {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try {
                try (InputStream input = getContentResolver().openInputStream(photo)) {
                    BitmapFactory.decodeStream(input, null, options);
                }
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1200)
                    options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                try (InputStream input = getContentResolver().openInputStream(photo)) {
                    Bitmap preview = BitmapFactory.decodeStream(input, null, options);
                    runOnUiThread(() -> {
                        if (!isDestroyed() && photo.equals(attachment)) receiptPreview.setImageBitmap(preview);
                    });
                }
            } catch (IOException | SecurityException ignored) {
                runOnUiThread(() -> { if (!isDestroyed() && photo.equals(attachment)) notifyUser("Receipt preview unavailable."); });
            }
        });
    }

    private void updateReceiptPhoto() {
        refreshReceiptPreview();
        attachmentButton.setText(attachment == null ? "Choose an existing photo" : "Receipt photo attached · Replace");
        viewAttachmentButton.setVisibility(
                attachment == null ? android.view.View.GONE : android.view.View.VISIBLE);
        if (outsideNext != null) updateOutsideStep();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RECEIPT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            attachment = uri;
            updateReceiptPhoto();
        } catch (SecurityException error) {
            notifyUser("Could not retain access to that photo. Choose another file.");
        }
    }

    private void showChecks() {
        FuelStore.Storage storage = store.storage(storageId);
        if (storage == null) {
            add(body, label("Set up a storage point before recording a count.", 18, true, COUNTER_INK), 0);
            add(body, button("Set up storage", true, () -> {
                startActivity(new Intent(this, OperationsActivity.class).putExtra("screen", STORAGE));
                finish();
            }), 16);
            return;
        }

        body.removeAllViews();
        boolean wide = getResources().getConfiguration().screenWidthDp >= 720;
        LinearLayout overview = column();
        LinearLayout quantities = new LinearLayout(this);
        LinearLayout recorded = stockCard("Recorded");
        TextView recordedAmount = label("", 36, true, COUNTER_INK);
        add(recorded, recordedAmount, 2);
        addWeighted(quantities, recorded, false);
        LinearLayout measured = stockCard("Measured");
        measuredStock = new EditText(this);
        measuredStock.setSingleLine();
        measuredStock.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        measuredStock.setShowSoftInputOnFocus(false);
        measuredStock.setId(android.view.View.generateViewId());
        ((TextView) measured.getChildAt(0)).setLabelFor(measuredStock.getId());
        measuredStock.setHint("—");
        measuredStock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, recordedAmount.getTextSize());
        measuredStock.setTypeface(recordedAmount.getTypeface());
        measuredStock.setTextColor(COUNTER_INK);
        measuredStock.setPadding(0, 0, 0, 0);
        measuredStock.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        measuredStock.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(11)});
        LinearLayout entry = new LinearLayout(this);
        entry.setGravity(android.view.Gravity.CENTER_VERTICAL);
        entry.addView(measuredStock, new LinearLayout.LayoutParams(-2, -2));
        entry.addView(label(" L", 30, true, COUNTER_INK));
        add(measured, entry, 2);
        addWeighted(quantities, measured, true);
        add(overview, quantities, 0);

        TextView difference = label("", 15, true, COUNTER_INK);
        difference.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        difference.setPadding(dp(16), dp(12), dp(16), dp(12));
        add(overview, difference, 14);
        stockNote = new EditText(this);
        stockNote.setSingleLine(true);
        stockNote.setHint("Reason (optional)");
        stockNote.setContentDescription("Reason (optional)");
        stockNote.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, difference.getTextSize());
        stockNote.setTextColor(COUNTER_INK);
        stockNote.setHintTextColor(COUNTER_DIM);
        stockNote.setPadding(dp(14), dp(12), dp(14), dp(12));
        stockNote.setMinHeight(dp(44));
        stockNote.setBackground(shape(COUNTER_WHITE, COUNTER_LINE, 12));
        stockNote.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
        add(overview, stockNote, 14);

        Runnable compare = () -> {
            long expected = store.balance(storageId);
            recordedAmount.setText(FuelStore.litres(expected));
            difference.setVisibility(android.view.View.GONE);
            String text = value(measuredStock);
            if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
            try {
                long delta = FuelStore.parseLitres(text) - expected;
                int tint = delta == 0 ? COUNTER_MINT : 0xfffaeeda;
                difference.setBackground(shape(tint, tint, 12));
                difference.setText(delta == 0 ? "✓   The measured stock matches the recorded stock."
                        : "⚠   " + formatDifference(delta) + ". A supervisor will review it.");
                difference.setVisibility(android.view.View.VISIBLE);
            } catch (IllegalArgumentException ignored) {
                // The measured quantity is still being entered.
            }
        };
        measuredStock.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { compare.run(); }
            @Override public void afterTextChanged(Editable text) {}
        });
        compare.run();

        LinearLayout keypad = column();
        add(keypad, label("Enter measured litres", 14, false, COUNTER_DIM), 0);
        add(keypad, FuelKeypad.create(this, key -> {
            measuredStock.setError(null);
            String next = FuelKeypad.edit(value(measuredStock).replace(',', '.'), key);
            measuredStock.setText(next);
            measuredStock.setSelection(next.length());
        }), 12);
        List<FuelStore.StockCheck> recent = store.checks(storageId);
        if (!recent.isEmpty()) {
            add(keypad, button("Recent checks", false, () -> showRecentChecks(recent)), 14);
        }
        LinearLayout actions = column();
        add(actions, button("Send for review", true, this::saveStockCheck), 0);
        add(actions, button("Cancel", false, this::finish), 12);
        if (wide) {
            fillHeight(overview, new android.view.View(this), 0);
            add(overview, actions, 16);
            fillHeight(body, splitPane(overview, keypad, true, 604, 340), 0);
        } else {
            add(body, overview, 0);
            add(body, keypad, 16);
            add(body, actions, 20);
        }
    }

    private LinearLayout stockCard(String caption) {
        LinearLayout card = column();
        card.setBackground(shape(COUNTER_WHITE, COUNTER_LINE, 14));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));
        add(card, label(caption, 13, false, COUNTER_DIM), 0);
        return card;
    }

    private void showRecentChecks(List<FuelStore.StockCheck> recent) {
        LinearLayout entries = column();
        entries.setPadding(dp(20), dp(10), dp(20), dp(20));
        for (FuelStore.StockCheck check : recent) {
            add(entries, label(formatDifference(check.counted - check.expected), 17, true, COUNTER_INK), 12);
            add(entries, label(MainActivity.formatTime(check.recordedAt) + " · Measured "
                    + FuelStore.litres(check.counted) + " · Recorded " + FuelStore.litres(check.expected)
                    + (check.note.isEmpty() ? "" : "\n" + check.note), 14, false, COUNTER_DIM), 3);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(entries);
        new AlertDialog.Builder(this).setTitle("Recent stock checks").setView(scroll)
                .setPositiveButton("Done", null).show();
    }

    private void saveStockCheck() {
        if (savedStockCheck != null) return;
        String measured = value(measuredStock);
        if (measured.endsWith(".")) measuredStock.setText(measured.substring(0, measured.length() - 1));
        Long litres = litresFrom(measuredStock);
        if (litres == null) return;
        try {
            savedStockCheck = store.recordCheck(storageId, litres, value(stockNote));
            hideKeyboard(measuredStock);
            showStockCheckSaved();
            syncNow();
        } catch (SQLiteException error) {
            notifyUser("Could not save the stock check.");
        }
    }

    private void showStockCheckSaved() {
        setDeskTitle("Saved");
        body.removeAllViews();
        FuelStore.StockCheck check = savedStockCheck;
        LinearLayout result = column();
        result.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = label("Stock count recorded", 30, true, COUNTER_INK);
        ViewCompat.setAccessibilityHeading(title, true);
        add(result, title, 0);
        TextView outcome = label("✓   Count saved on this tablet", 17, true, GREEN);
        outcome.setPadding(dp(16), dp(14), dp(16), dp(14));
        outcome.setBackground(shape(COUNTER_MINT, COUNTER_MINT, 12));
        add(result, outcome, 16);
        long delta = check.counted - check.expected;
        TextView difference = label(delta == 0 ? "Measured stock matches the recorded stock."
                : formatDifference(delta) + ". A supervisor will review it.", 18, true, COUNTER_INK);
        difference.setPadding(dp(16), dp(14), dp(16), dp(14));
        difference.setBackground(shape(COUNTER_WHITE, COUNTER_WHITE, 12));
        add(result, difference, 12);

        LinearLayout actions = column();
        actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout snapshot = stockCard("STOCK COUNT");
        FuelStore.Storage storage = store.storage(storageId);
        if (storage != null) add(snapshot, label(location(storage), 18, true, COUNTER_INK), 12);
        add(snapshot, label(MainActivity.formatTime(check.recordedAt), 14, false, COUNTER_DIM), 5);
        add(snapshot, label("Recorded   " + FuelStore.litres(check.expected), 17, false, COUNTER_INK), 16);
        add(snapshot, label("Measured   " + FuelStore.litres(check.counted), 24, true, GREEN), 6);
        if (!check.note.isEmpty()) add(snapshot, label(check.note, 15, false, COUNTER_DIM), 12);
        add(actions, snapshot, 0);
        add(actions, button("Done", true, this::finish), 12);
        boolean wide = getResources().getConfiguration().screenWidthDp >= 720;
        if (wide) fillHeight(body, splitPane(result, actions, true, 480, 452), 0);
        else {
            add(body, result, 0);
            add(body, actions, 18);
        }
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
