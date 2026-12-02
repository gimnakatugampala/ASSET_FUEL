package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.print.PrintJob;
import android.text.Editable;
import android.text.TextWatcher;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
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

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends FuelActivity {
    static final String STAFF_WORKSPACE = "staff_workspace";
    private static final String TABLET_SETUP_ACTION = "lk.assetengineering.fuel_comsumption_tracker.TABLET_SETUP";
    private static final String OUTSIDE_FUEL_ACTION = "lk.assetengineering.fuel_comsumption_tracker.OUTSIDE_FUEL";
    private static final int PAGE_SIZE = 20;
    private static final int HOME_GREEN = 0xff11634f;
    private static final int HOME_CREAM = 0xfff2efe6;
    private static final int HOME_GOLD = 0xfffaedd8;

    private FuelStore store;
    private long storageId;
    private boolean wideCounter;
    private enum Page { HOME, SETUP, TABLET_SETUP, ASSET, AMOUNT, CONFIRM_ISSUE, SAVED, HISTORY }

    private Page page = Page.HOME;
    private LinearLayout form;
    private LinearLayout history;
    private TextView balance;
    private TextView status;
    private TextView syncStatus;
    private TextView amountDisplay;
    private String lastSyncMessage;
    private String amount = "";
    private String document = "";
    private String meter = "";
    private long savedId;
    private PrintJob savedPrintJob;
    private boolean savedPrintUnavailable;
    private TextView printStatus;
    private FuelStore.Asset selectedAsset;
    private FuelStore.Asset historyAsset;
    private boolean issue = true;
    private int historyLimit = PAGE_SIZE;
    private String assetSearch = "";
    private int assetListLimit = PAGE_SIZE;
    private final ActivityResultLauncher<ScanOptions> scanner =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() != null) selectScannedAsset(result.getContents());
            });

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        String launchAction = getIntent().getAction();
        if (OUTSIDE_FUEL_ACTION.equals(launchAction)) {
            startActivity(new android.content.Intent(this, OperationsActivity.class)
                    .putExtra("screen", OperationsActivity.OUTSIDE)
                    .putExtra("standalone", true));
            finish();
            return;
        }
        if (TABLET_SETUP_ACTION.equals(launchAction)) page = Page.TABLET_SETUP;
        if (page != Page.TABLET_SETUP && getResources().getConfiguration().smallestScreenWidthDp < 600
                && !getIntent().getBooleanExtra(STAFF_WORKSPACE, false)) {
            startActivity(new android.content.Intent(this, AdminActivity.class));
            finish();
            return;
        }
        store = new FuelStore(this);
        storageId = getPreferences(MODE_PRIVATE).getLong("storage", 0);
        if (store.storage(storageId) == null && !store.storages().isEmpty()) {
            storageId = store.storages().get(0).id;
        }
        if (savedState != null) {
            String previous = savedState.getString("page", Page.HOME.name());
            try {
                page = "REVIEW".equals(previous) ? Page.AMOUNT
                        : "ASSET_LIST".equals(previous) ? Page.ASSET : Page.valueOf(previous);
            } catch (IllegalArgumentException error) {
                page = Page.HOME;
            }
            issue = savedState.getBoolean("issue", true);
            amount = savedState.getString("quantity", "");
            assetSearch = savedState.getString("assetSearch", "");
            document = savedState.getString("reference", "");
            meter = savedState.getString("reading", "");
            savedId = savedState.getLong("savedId");
            for (FuelStore.Asset asset : store.assets()) {
                if (asset.id == savedState.getLong("asset")) selectedAsset = asset;
                if (asset.id == savedState.getLong("filter")) historyAsset = asset;
            }
        }
        if (storageId == 0 && (page == Page.ASSET || page == Page.AMOUNT || page == Page.CONFIRM_ISSUE)) {
            page = Page.SETUP;
        }
        if (page == Page.CONFIRM_ISSUE && (selectedAsset == null || amount.isEmpty())) {
            page = selectedAsset == null ? Page.ASSET : Page.AMOUNT;
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (page == Page.HOME) finish();
                else back();
            }
        });
        buildScreen();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", page.name());
        state.putBoolean("issue", issue);
        state.putString("quantity", amount);
        state.putString("assetSearch", assetSearch);
        state.putString("reference", document);
        state.putString("reading", meter);
        state.putLong("savedId", savedId);
        if (selectedAsset != null) state.putLong("asset", selectedAsset.id);
        if (historyAsset != null) state.putLong("filter", historyAsset.id);
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.close();
        super.onDestroy();
    }

    private void buildScreen() {
        LinearLayout root = column();
        boolean fuelDesk = storageId != 0 && (page == Page.HOME || page == Page.ASSET
                || page == Page.CONFIRM_ISSUE || (page == Page.AMOUNT && issue));
        root.setBackgroundColor(fuelDesk ? HOME_CREAM : SURFACE);
        root.setFocusableInTouchMode(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, window) -> {
            Insets bars = window.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left + dp(fuelDesk ? 0 : 20), bars.top + dp(fuelDesk ? 0 : 18),
                    bars.right + dp(fuelDesk ? 0 : 20), bars.bottom + dp(fuelDesk ? 0 : 18));
            return window;
        });

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        wideCounter = getResources().getConfiguration().screenWidthDp >= 620;
        LinearLayout workspace = column();
        scroll.addView(workspace, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        ViewCompat.requestApplyInsets(root);

        balance = null;
        history = null;
        status = null;
        syncStatus = null;
        printStatus = null;
        if (page == Page.HOME) {
            showHome(workspace, wideCounter);
            return;
        }
        LinearLayout counter = fuelDesk ? workspace : counterShell();
        if (!fuelDesk) fillHeight(workspace, counter, 0);
        add(counter, counterBar(null, page != Page.SAVED), 0);
        form = column();
        int inset = dp(wideCounter ? 26 : 15);
        form.setPadding(inset, inset, inset, inset);
        fillHeight(counter, form, 0);
        if (page == Page.SETUP) setupForm();
        if (page == Page.TABLET_SETUP) showTabletSetup();
        if (page == Page.ASSET) showAsset();
        if (page == Page.AMOUNT) showAmount();
        if (page == Page.CONFIRM_ISSUE) showIssueConfirmation();
        if (page == Page.SAVED) showSaved();
        if (page == Page.HISTORY) {
            history = form;
            refreshHistory();
        }
    }

    private void showHome(LinearLayout home, boolean wide) {
        FuelStore.Storage storage = store.storage(storageId);
        add(home, counterBar(storage, false), 0);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        int padding = dp(wide ? 24 : 14);
        body.setPadding(padding, padding, padding, padding);
        fillHeight(home, body, 0);

        LinearLayout jobs = column();
        if (storage == null) {
            TextView heading = label("Set up this tablet", 30, true, COUNTER_INK);
            ViewCompat.setAccessibilityHeading(heading, true);
            add(jobs, heading, 0);
            add(jobs, label("Connect to your store or add the first storage point.", 17, false, COUNTER_DIM), 8);
            add(jobs, action("Set up tablet", true, () -> go(Page.SETUP)), 16);
            add(body, jobs, 0);
            return;
        }

        View give = homeJobCard(R.drawable.ic_job_issue, "Give fuel", "Scan a vehicle or machine QR label",
                HOME_GREEN, COUNTER_WHITE, () -> openFuelMode(true));
        View receive = homeJobCard(R.drawable.ic_job_receive, "Add fuel", "Barrel or delivery received",
                HOME_GOLD, 0xff59421e, () -> openFuelMode(false));
        if (wide) {
            fillHeight(jobs, give, 0);
            fillHeight(jobs, receive, 14);
            body.addView(jobs, new LinearLayout.LayoutParams(0, -1, 1.65f));
            LinearLayout.LayoutParams railSize = new LinearLayout.LayoutParams(0, -1, 1f);
            railSize.setMarginStart(dp(20));
            body.addView(counterRail(true), railSize);
        } else {
            add(jobs, give, 0);
            add(jobs, receive, 12);
            add(body, jobs, 0);
            add(body, counterRail(false), 14);
        }

        if (store.storages().size() > 1) add(home, button("Change store", false, this::chooseStorage), 12);
        updateStock();
    }

    private TextView brandLabel(int color) {
        TextView mark = label("ASSET FUEL", 13, true, color);
        mark.setLetterSpacing(0.15f);
        return mark;
    }

    private LinearLayout counterShell() {
        LinearLayout counter = column();
        counter.setBackground(shape(COUNTER_PAPER, COUNTER_LINE, 24));
        counter.setClipToOutline(true);
        counter.setElevation(dp(2));
        return counter;
    }

    private View counterBar(FuelStore.Storage storage, boolean showBack) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        boolean homeHeader = page == Page.HOME;
        boolean issueHeader = page == Page.ASSET || page == Page.CONFIRM_ISSUE || (page == Page.AMOUNT && issue);
        header.setBackgroundColor(homeHeader || issueHeader ? HOME_GREEN : COUNTER_DEEP);
        header.setPadding(dp(20), dp(homeHeader ? 7 : 13), dp(20), dp(homeHeader ? 7 : 13));
        if (issueHeader) {
            TextView back = label("‹", 28, false, COUNTER_WHITE);
            back.setGravity(Gravity.CENTER);
            back.setContentDescription("Back");
            back.setOnClickListener(view -> back());
            header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            ImageView logo = counterIcon(R.drawable.ic_counter_drop, COUNTER_WHITE, Color.TRANSPARENT, 7, 9);
            header.addView(logo, new LinearLayout.LayoutParams(dp(32), dp(32)));
        }
        String title = page == Page.ASSET ? "Choose vehicle or machine"
                : page == Page.CONFIRM_ISSUE ? "Check and confirm" : issueHeader ? "Enter litres" : "Asset Fuel";
        TextView name = label(title, homeHeader || issueHeader ? 17 : 20, true, COUNTER_WHITE);
        ViewCompat.setAccessibilityHeading(name, true);
        LinearLayout.LayoutParams brand = new LinearLayout.LayoutParams(0, -2, 1);
        brand.setMarginStart(dp(9));
        header.addView(name, brand);
        if (storage != null) {
            TextView site = label(storage.site + " / " + storage.name, 13, false, 0xffd7e8db);
            site.setGravity(android.view.Gravity.END);
            site.setMaxWidth(dp(Math.min(300, getResources().getConfiguration().screenWidthDp / 2)));
            header.addView(site);
        }
        if (showBack && !issueHeader) header.addView(button("Back", false, this::back));
        return header;
    }

    private View homeJobCard(int icon, String title, String detail, int fill, int ink, Runnable action) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER);
        card.setMinimumHeight(dp(150));
        card.setPadding(dp(14), dp(16), dp(14), dp(16));
        card.addView(counterIcon(icon, ink, Color.TRANSPARENT, 5, 0),
                new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView heading = label(title, 30, true, ink);
        heading.setGravity(Gravity.CENTER);
        add(card, heading, 6);
        TextView subtitle = label(detail, 14, false, ink);
        subtitle.setGravity(Gravity.CENTER);
        add(card, subtitle, 3);
        decorateCard(card, title, action, fill, 16);
        return card;
    }

    private View jobCard(int icon, String title, String detail, boolean primary, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.setPadding(dp(22), dp(18), dp(22), dp(18));
        card.setMinimumHeight(dp(120));
        int ink = primary ? COUNTER_WHITE : COUNTER_INK;
        ImageView artwork = counterIcon(icon, primary ? COUNTER_GOLD : COUNTER_DEEP,
                primary ? 0x24ffffff : COUNTER_MINT, 9, 11);
        card.addView(artwork, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout words = column();
        TextView name = label(title, 28, true, ink);
        name.setLetterSpacing(-0.035f);
        add(words, name, 0);
        add(words, label(detail, 16, false, primary ? 0xffdeebe2 : COUNTER_DIM), 2);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, -2, 1);
        gap.setMarginStart(dp(13));
        card.addView(words, gap);
        TextView arrow = label("→", 24, false, ink);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(arrow);
        decorateCard(card, title, action, primary ? COUNTER_DEEP : COUNTER_WHITE, 14);
        return card;
    }

    private View counterRail(boolean wide) {
        LinearLayout rail = column();
        LinearLayout stock = column();
        stock.setPadding(dp(16), dp(14), dp(16), dp(14));
        stock.setBackground(shape(COUNTER_WHITE, COUNTER_LINE, 12));
        add(stock, label("Recorded stock", 14, false, COUNTER_DIM), 0);
        balance = label("", wide ? 50 : 36, true, HOME_GREEN);
        balance.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        balance.setLetterSpacing(-0.045f);
        add(stock, balance, 0);
        syncStatus = label(syncMessage(), 13, false, COUNTER_DIM);
        syncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(stock, syncStatus, 2);
        rail.addView(stock, new LinearLayout.LayoutParams(-1, -2));
        add(rail, utilityCard(R.drawable.ic_job_outside, "Outside station fuel", COUNTER_MINT,
                () -> openOperations(OperationsActivity.OUTSIDE)), 9);
        add(rail, utilityCard(R.drawable.ic_store_stock, "Check stock", COUNTER_WHITE,
                () -> openOperations(OperationsActivity.CHECK)), 9);
        add(rail, utilityCard(R.drawable.ic_job_outside, "Past slips", COUNTER_WHITE, () -> go(Page.HISTORY)), 9);
        return rail;
    }

    private View utilityCard(int icon, String title, int fill, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setPadding(dp(12), dp(7), dp(12), dp(7));
        card.setMinimumHeight(dp(48));
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.addView(counterIcon(icon, COUNTER_DEEP, Color.TRANSPARENT, 0, 0),
                new LinearLayout.LayoutParams(dp(23), dp(23)));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, -2, 1);
        gap.setMarginStart(dp(9));
        card.addView(label(title, 15, true, COUNTER_INK), gap);
        TextView arrow = label("›", 21, false, COUNTER_DIM);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(arrow);
        decorateCard(card, title, action, fill, 10);
        return card;
    }

    private ImageView counterIcon(int drawable, int color, int fill, int padding, int radius) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawable);
        icon.setColorFilter(color);
        icon.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        if (fill != Color.TRANSPARENT) icon.setBackground(shape(fill, fill, radius));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private void decorateCard(LinearLayout card, String title, Runnable action, int fill, int radius) {
        card.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x30a5ae9d),
                shape(fill, fill == COUNTER_DEEP ? fill : COUNTER_LINE, radius), null));
        card.setContentDescription(title);
        card.setFocusable(true);
        card.setOnClickListener(view -> action.run());
        ViewCompat.setScreenReaderFocusable(card, true);
        ViewCompat.setAccessibilityDelegate(card, new androidx.core.view.AccessibilityDelegateCompat() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    private void updateStock() {
        if (balance != null) {
            balance.setText(FuelStore.litres(store.balance(storageId)));
        }
    }

    private void go(Page next) {
        page = next;
        buildScreen();
    }

    private void back() {
        if (page == Page.CONFIRM_ISSUE) go(Page.AMOUNT);
        else if (page == Page.AMOUNT && issue) go(Page.ASSET);
        else if ((page == Page.ASSET || page == Page.AMOUNT) && (selectedAsset != null || !amount.isEmpty())) {
            new AlertDialog.Builder(this).setTitle("Leave this job?")
                    .setMessage("This fuel entry has not been saved.")
                    .setNegativeButton("Keep working", null)
                    .setPositiveButton("Leave job", (dialog, which) -> go(Page.HOME)).show();
        } else go(Page.HOME);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store == null) return;
        if (storageId == 0 && !store.storages().isEmpty()) {
            if (page == Page.SETUP) page = Page.HOME;
            selectStorage(store.storages().get(0).id);
        } else if (page == Page.CONFIRM_ISSUE) {
            buildScreen();
        } else {
            updateStock();
            if (history != null) refreshHistory();
        }
    }

    @Override
    boolean usesSharedTabletLedger() {
        return store != null;
    }

    private String syncMessage() {
        if (lastSyncMessage != null) return lastSyncMessage;
        return FuelSync.configured(this) ? "Checking connection…" : "Entries stay on this tablet";
    }

    @Override
    void syncResult(String message, boolean changed) {
        lastSyncMessage = message;
        if (syncStatus != null) {
            syncStatus.setText(page == Page.SAVED ? savedSyncMessage() : message);
        }
        if (!changed) return;
        if (storageId == 0 && !store.storages().isEmpty()) {
            if (page == Page.SETUP) page = Page.HOME;
            selectStorage(store.storages().get(0).id);
        } else if (page == Page.CONFIRM_ISSUE) {
            buildScreen();
        } else {
            updateStock();
            if (history != null) refreshHistory();
        }
    }

    private void connectionSettings() {
        android.content.SharedPreferences settings = FuelSync.settings(this);
        LinearLayout inputs = column();
        inputs.setPadding(dp(20), 0, dp(20), dp(12));
        EditText server = field(inputs, "Shared server address", "https://fuel.example.com", false, 200);
        server.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(settings.getString("server", ""));
        EditText token = field(inputs, "Tablet access token", "", false, 200);
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(settings.getString("token", ""));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Shared ledger connection")
                .setView(inputs).setNegativeButton("Cancel", null).setPositiveButton("Save & Sync", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String address;
            try {
                address = FuelSync.normaliseUrl(value(server));
            } catch (IllegalArgumentException error) {
                server.setError(error.getMessage());
                return;
            }
            if (value(token).length() < 16) {
                token.setError("Enter the access token provided by the office.");
                return;
            }
            settings.edit().putString("server", address).putString("token", value(token)).apply();
            lastSyncMessage = "Checking shared ledger…";
            syncStatus.setText(lastSyncMessage);
            dialog.dismiss();
            syncNow();
        }));
        dialog.show();
    }

    private void showTabletSetup() {
        add(form, sectionBanner("Tablet setup", "Connection and registration"), 0);
        add(form, label("For the person setting up this tablet.", 17, false, MUTED), 6);
        add(form, button("Connect tablet to server", true, this::connectionSettings), 16);
        add(form, button("Manage storage points", false, () -> openOperations(OperationsActivity.STORAGE)), 8);
        add(form, button("Register vehicle or machine", false, this::registerAsset), 8);
        add(form, button("Show an asset QR label", false, this::chooseLabelAsset), 8);
        if (!FuelSync.configured(this)) {
            add(form, button("Offline ERP review", false, () -> openOperations(OperationsActivity.REVIEW)), 8);
        }
        syncStatus = label(syncMessage(), 14, false, MUTED);
        syncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(form, syncStatus, 12);
    }

    private void chooseLabelAsset() {
        List<FuelStore.Asset> assets = store.assets();
        if (assets.isEmpty()) {
            notifyUser("Register a vehicle or machine first.");
            return;
        }
        pickAsset(assets, asset -> AssetQr.showLabel(this, asset));
    }

    private void openFuelMode(boolean issueMode) {
        if (storageId == 0) {
            go(Page.SETUP);
            return;
        }
        issue = issueMode;
        selectedAsset = null;
        amount = "";
        document = "";
        meter = "";
        savedId = 0;
        go(issue ? Page.ASSET : Page.AMOUNT);
    }

    private void openOperations(String screen) {
        startActivity(new android.content.Intent(this, OperationsActivity.class)
                .putExtra("screen", screen).putExtra("storage", storageId));
    }

    private void chooseStorage() {
        List<FuelStore.Storage> storages = store.storages();
        String[] labels = new String[storages.size()];
        for (int i = 0; i < storages.size(); i++) {
            FuelStore.Storage storage = storages.get(i);
            labels[i] = storage.site + " / " + storage.name;
        }
        new AlertDialog.Builder(this).setTitle("Choose storage").setItems(labels, (dialog, which) -> {
            long next = storages.get(which).id;
            if (next == storageId) return;
            selectStorage(next);
        }).setNegativeButton("Cancel", null).show();
    }

    private void selectStorage(long next) {
        storageId = next;
        getPreferences(MODE_PRIVATE).edit().putLong("storage", storageId).apply();
        buildScreen();
    }

    private void setupForm() {
        form.setFocusableInTouchMode(true);
        add(form, sectionBanner("Set up fuel storage", "Prepare the tablet for your store"), 0);
        add(form, label("Use the physically checked balance before recording your first issue.",
                16, false, MUTED), 6);
        add(form, button("Connect to an existing site", false, this::connectionSettings), 12);
        EditText site = field(form, "Site name", "e.g. Extraction Site X", false, 50);
        EditText storage = field(form, "Storage name", "e.g. Diesel barrel stock", false, 50);
        EditText opening = field(form, "Opening balance in litres", "e.g. 200", true, 11);
        add(form, button("Save storage", true, () -> {
            if (value(site).isEmpty()) {
                site.setError("Enter a site name.");
                return;
            }
            if (value(storage).isEmpty()) {
                storage.setError("Enter a storage name.");
                return;
            }
            long openingStock;
            try {
                openingStock = FuelStore.parseLitres(value(opening));
            } catch (IllegalArgumentException error) {
                opening.setError(error.getMessage());
                return;
            }
            try {
                long id = store.setOpeningStock(value(site), value(storage), openingStock);
                hideKeyboard(opening);
                page = Page.HOME;
                selectStorage(id);
            } catch (SQLiteException error) {
                notifyUser("Could not save storage. Please try again.");
            }
        }), 18);
    }

    private void showAsset() {
        View scan = homeJobCard(R.drawable.ic_counter_scan, "Scan asset QR label", "Vehicles and machines",
                HOME_GREEN, COUNTER_WHITE, () -> scanner.launch(AssetQr.options()));
        LinearLayout scanPane = column();
        if (wideCounter) scanPane.addView(scan, new LinearLayout.LayoutParams(-1, dp(300)));
        else add(scanPane, scan, 0);
        add(scanPane, button("Cancel", false, this::back), 10);
        fillHeight(form, splitPane(scanPane, assetSearchPane(), wideCounter, 1f, 1.35f), 0);
    }

    private void taskTitle(String title) {
        String context = page == Page.AMOUNT ? (issue ? "GIVE FUEL" : "ADD FUEL")
                : page == Page.HISTORY ? "SAVED RECORDS" : page == Page.SAVED ? "COMPLETE" : "GIVE FUEL";
        TextView eyebrow = label(context, 13, true, COUNTER_DIM);
        eyebrow.setLetterSpacing(0.13f);
        add(form, eyebrow, 0);
        TextView heading = label(title, wideCounter ? 43 : 32, true, COUNTER_INK);
        heading.setLetterSpacing(-0.04f);
        ViewCompat.setAccessibilityHeading(heading, true);
        add(form, heading, 6);
    }

    private Button action(String caption, boolean primary, Runnable callback) {
        Button view = button(caption, primary, callback);
        view.setTextSize(20);
        view.setMinHeight(dp(64));
        if (primary) {
            view.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x28ffffff),
                    shape(COUNTER_DEEP, COUNTER_DEEP, 15), null));
        }
        return view;
    }

    private void showAmount() {
        FuelStore.Storage storage = store.storage(storageId);
        LinearLayout summary = issue ? column() : counterPanel(COUNTER_DEEP);
        if (issue) {
            if (selectedAsset != null) {
                add(summary, assetRow(selectedAsset, "Tap to change vehicle or machine", () -> go(Page.ASSET)), 0);
            }
        } else {
            taskTitle("Enter litres");
            add(summary, label("RECEIVING STORE", 14, true, 0xffbdd9c8), 0);
            add(summary, label(storage.name, 32, true, COUNTER_WHITE), 9);
            add(summary, label(storage.site, 17, false, 0xffd7e8db), 6);
        }

        LinearLayout number = new LinearLayout(this);
        number.setGravity(android.view.Gravity.CENTER_VERTICAL);
        number.setPadding(dp(18), dp(12), dp(18), dp(12));
        number.setMinimumHeight(dp(issue ? 126 : wideCounter ? 174 : 104));
        number.setBackground(issue ? shape(0xff0b352c, 0xff0b352c, 14)
                : shape(0xff2b5040, 0xff496b57, 20));
        amountDisplay = label("", wideCounter ? 60 : 44, true, COUNTER_WHITE);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(amountDisplay,
                22, wideCounter ? 60 : 44, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        amountDisplay.setMaxLines(1);
        amountDisplay.setLetterSpacing(-0.05f);
        amountDisplay.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        number.addView(amountDisplay, new LinearLayout.LayoutParams(0, -1, 1));
        amountDisplay.setGravity(android.view.Gravity.CENTER_VERTICAL);
        number.addView(label("litres", 19, true, 0xffcbded1));
        if (wideCounter) add(summary, number, 18);
        else add(summary, number, 12);
        updateAmount();

        LinearLayout keypad = issue ? column() : counterPanel(0xffe6e9df);
        if (!issue) {
            TextView keypadCaption = label("ENTER QUANTITY", 12, true, COUNTER_DIM);
            keypadCaption.setLetterSpacing(0.12f);
            add(keypad, keypadCaption, 0);
            add(keypad, button("Full barrel (200 L)", false, () -> {
                amount = "200";
                status.setText("");
                updateAmount();
            }), 0);
        }
        addKeypad(keypad);
        status = label("", 16, true, 0xff973921);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (wideCounter) {
            addAmountActions(summary);
            fillHeight(form, splitPane(summary, keypad, true, issue ? 1.65f : 1f, 1f), issue ? 0 : 18);
        } else {
            add(form, summary, 14);
            add(form, keypad, 12);
            addAmountActions(form);
        }
    }

    private void addAmountActions(LinearLayout parent) {
        add(parent, status, 8);
        Button save = action(issue ? "Check and confirm" : "Save and print", true, this::confirmAmount);
        save.setTextColor(COUNTER_DEEP);
        save.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x281b372d),
                shape(COUNTER_GOLD, COUNTER_GOLD, 16), null));
        add(parent, save, 24);
        add(parent, button(document.isEmpty() && meter.isEmpty() ? "Optional details" : "Edit details",
                false, this::editOptionalDetails), 9);
    }

    private void addKeypad(LinearLayout keypad) {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "Delete"};
        for (int start = 0; start < keys.length; start += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setMinimumHeight(dp(wideCounter && !issue ? 88 : 60));
            for (int i = start; i < start + 3; i++) {
                String key = keys[i];
                Button digit = button(key, false, () -> typeAmount(key));
                digit.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x301b372d),
                        shape(COUNTER_WHITE, 0xffccd5c5, 18), null));
                digit.setTextSize(key.length() == 1 ? (wideCounter ? 34 : 25) : 16);
                if (key.equals(".")) digit.setContentDescription("Decimal point");
                if (key.equals("Delete")) digit.setContentDescription("Delete last digit");
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
                if (i > start) size.setMarginStart(dp(9));
                row.addView(digit, size);
            }
            if (wideCounter) add(keypad, row, 9);
            else add(keypad, row, 7);
        }
    }

    private void typeAmount(String key) {
        if (key.equals("Delete")) {
            if (!amount.isEmpty()) amount = amount.substring(0, amount.length() - 1);
        } else if (key.equals(".")) {
            if (!amount.contains(".")) amount = amount.isEmpty() ? "0." : amount + ".";
        } else {
            int point = amount.indexOf('.');
            if ((point < 0 && amount.length() < 7) || (point >= 0 && amount.length() - point <= 3)) {
                amount = amount.equals("0") ? key : amount + key;
            }
        }
        if (status != null) status.setText("");
        updateAmount();
    }

    private void updateAmount() {
        amountDisplay.setText(amount.isEmpty() ? "0" : amount);
        amountDisplay.setContentDescription((amount.isEmpty() ? "0" : amount) + " litres");
    }

    private long volume() {
        return FuelStore.parseLitres(amount.endsWith(".") ? amount.substring(0, amount.length() - 1) : amount);
    }

    private void confirmAmount() {
        if (amount.isEmpty() || volume() <= 0) {
            status.setText("Enter the number of litres first.");
            return;
        }
        long available = store.balance(storageId);
        if (issue && volume() > available) {
            status.setText("Only " + FuelStore.litres(available) + " available at this store. Check the amount.");
            return;
        }
        if (issue) {
            go(selectedAsset == null ? Page.ASSET : Page.CONFIRM_ISSUE);
            return;
        }
        FuelStore.Storage storage = store.storage(storageId);
        LinearLayout summary = column();
        summary.setPadding(dp(24), dp(8), dp(24), dp(16));
        summary.addView(label(FuelStore.litres(volume()), 42, true, GREEN));
        add(summary, label("Add to " + storage.name, 22, true, INK), 6);
        add(summary, label(storage.site, 16, false, MUTED), 4);
        AlertDialog confirm = new AlertDialog.Builder(this).setTitle("Is this correct?")
                .setView(summary).create();
        add(summary, action("Yes, save and print", true, () -> {
            confirm.dismiss();
            saveAndPrint();
        }), 16);
        add(summary, action("Go back", false, confirm::dismiss), 8);
        confirm.show();
    }

    private void showIssueConfirmation() {
        FuelStore.Storage storage = store.storage(storageId);
        long quantity = volume();
        long available = store.balance(storageId);
        LinearLayout review = column();
        review.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout summary = counterPanel(COUNTER_WHITE);
        summary.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView recipient = label("Give to " + selectedAsset.label, 19, true, COUNTER_INK);
        recipient.setGravity(Gravity.CENTER);
        add(summary, recipient, 0);
        TextView litres = label(FuelStore.litres(quantity), wideCounter ? 64 : 46, true, COUNTER_INK);
        litres.setGravity(Gravity.CENTER);
        add(summary, litres, 6);
        TextView source = label("From " + storage.site + " / " + storage.name, 15, false, COUNTER_DIM);
        source.setGravity(Gravity.CENTER);
        add(summary, source, 4);
        TextView projected = label("Recorded stock after issue: " + FuelStore.litres(available - quantity),
                16, true, HOME_GREEN);
        projected.setGravity(Gravity.CENTER);
        add(summary, projected, 12);

        status = label("", 16, true, 0xff973921);
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (quantity > available) status.setText("Stock has changed. Go back and check the litres.");
        add(review, summary, 0);
        add(review, status, 6);
        Button confirm = action("Confirm and print", true, this::saveAndPrint);
        confirm.setTextColor(COUNTER_DEEP);
        confirm.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x281b372d),
                shape(COUNTER_GOLD, COUNTER_GOLD, 16), null));
        confirm.setEnabled(quantity <= available);
        add(review, confirm, 12);
        add(review, button("Go back and change litres", false, this::back), 8);
        int width = Math.min(560, getResources().getConfiguration().screenWidthDp - (wideCounter ? 52 : 30));
        LinearLayout.LayoutParams panel = new LinearLayout.LayoutParams(dp(width), -2);
        panel.gravity = Gravity.CENTER_HORIZONTAL;
        form.addView(review, panel);
    }

    private void editOptionalDetails() {
        LinearLayout details = column();
        details.setPadding(dp(20), 0, dp(20), dp(12));
        EditText reference = field(details, issue ? "Issue document number" : "Delivery note or PO number", "", false, 60);
        reference.setText(document);
        EditText reading = issue ? field(details, "Odometer or operating hours", "", true, 16) : null;
        if (reading != null) reading.setText(meter);
        new AlertDialog.Builder(this).setTitle("Optional details").setView(details)
                .setNegativeButton("Cancel", null).setPositiveButton("Done", (dialog, which) -> {
                    document = value(reference);
                    meter = reading == null ? "" : value(reading);
                    go(Page.AMOUNT);
                }).show();
    }

    private void showSaved() {
        FuelStore.Movement saved = store.movement(savedId);
        if (saved == null) {
            add(form, sectionBanner("Slip unavailable", "Look for the entry in Past slips"), 0);
            add(form, button("Open Past slips", true, () -> go(Page.HISTORY)), 12);
            add(form, button("Back to fuel desk", false, () -> go(Page.HOME)), 8);
            return;
        }
        add(form, sectionBanner("Fuel saved on this tablet", "Slip " + saved.slip()), 0);
        LinearLayout receipt = counterPanel(COUNTER_WHITE);
        receipt.setGravity(Gravity.CENTER_VERTICAL);
        add(receipt, label(FuelStore.litres(Math.abs(saved.volume)), wideCounter ? 58 : 40, true, HOME_GREEN), 0);
        add(receipt, label(saved.asset == null ? "Received into stock" : "Issued to " + saved.asset,
                24, true, COUNTER_INK), 6);
        FuelStore.Storage storage = store.storage(saved.storageId);
        if (storage != null) {
            add(receipt, label("Recorded stock: " + FuelStore.litres(store.balance(storage.id)),
                    16, false, COUNTER_DIM), 8);
        }
        syncStatus = label(savedSyncMessage(), 14, false, COUNTER_DIM);
        syncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(receipt, syncStatus, 8);
        printStatus = label("", 15, true, COUNTER_INK);
        printStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(receipt, printStatus, 10);
        refreshPrintStatus();
        LinearLayout actions = column();
        if (saved.asset != null) {
            add(actions, jobCard(R.drawable.ic_counter_scan, "Next vehicle: scan label", "Start a new fuel issue",
                    true, () -> {
                        openFuelMode(true);
                        if (page == Page.ASSET) scanner.launch(AssetQr.options());
                    }), 0);
        }
        add(actions, button("Reprint slip", false, () -> print(saved)), 12);
        add(actions, button("Done", false, () -> go(Page.HOME)), 8);
        fillHeight(form, splitPane(receipt, actions, wideCounter, 1.2f, 1f), 18);
    }

    private final Runnable refreshPrintStatusTask = this::refreshPrintStatus;

    private void refreshPrintStatus() {
        if (page != Page.SAVED || printStatus == null) return;
        printStatus.removeCallbacks(refreshPrintStatusTask);
        String message = "Slip ready to print";
        if (savedPrintUnavailable) {
            message = "Printing unavailable. Reprint now or later from Past slips.";
        } else if (savedPrintJob != null) {
            if (savedPrintJob.isCompleted()) message = "Print job completed";
            else if (savedPrintJob.isCancelled()) message = "Printing cancelled. The slip is saved.";
            else if (savedPrintJob.isFailed()) message = "Printing failed. The slip is saved.";
            else if (savedPrintJob.isBlocked()) message = "Printer needs attention. The slip is saved.";
            else message = savedPrintJob.isQueued() || savedPrintJob.isStarted()
                    ? "Print job sent" : "Waiting for printer selection";
            if (!savedPrintJob.isCompleted() && !savedPrintJob.isCancelled() && !savedPrintJob.isFailed()) {
                printStatus.postDelayed(refreshPrintStatusTask, 1500);
            }
        }
        if (!message.contentEquals(printStatus.getText())) printStatus.setText(message);
    }

    private String savedSyncMessage() {
        FuelStore.Movement movement = store.movement(savedId);
        if (movement != null && movement.syncError != null) {
            return "Needs review: " + movement.syncError;
        }
        if (store.movementSynced(savedId)) return "Synced to the office";
        return FuelSync.configured(this) ? "Pending upload" : "Server connection not set up";
    }

    private void selectScannedAsset(String contents) {
        if (store == null || page != Page.ASSET) return;
        FuelStore.Asset asset = AssetQr.find(store.assets(), contents);
        if (asset == null) {
            notifyUser("This QR code does not match a vehicle or machine. Try again or choose from the list.");
            return;
        }
        selectAsset(asset);
    }

    private void selectAsset(FuelStore.Asset asset) {
        selectedAsset = asset;
        go(Page.AMOUNT);
    }

    private View assetSearchPane() {
        LinearLayout searchPane = column();
        EditText search = field(searchPane, "Choose from the list", "Search registration or machine ID", false, 55);
        search.setText(assetSearch);
        search.setTextSize(16);
        LinearLayout entries = column();
        List<FuelStore.Asset> assets = store.assets();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                assetSearch = text.toString();
                assetListLimit = PAGE_SIZE;
                renderAssetList(entries, assets, search);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        renderAssetList(entries, assets, search);
        add(searchPane, entries, 10);
        return searchPane;
    }

    private void renderAssetList(LinearLayout entries, List<FuelStore.Asset> assets, EditText search) {
        entries.removeAllViews();
        String query = assetSearch.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (FuelStore.Asset asset : assets) {
            if (!asset.label.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (shown == assetListLimit) {
                add(entries, button("Show more vehicles", false, () -> {
                    assetListLimit += PAGE_SIZE;
                    renderAssetList(entries, assets, search);
                }), 10);
                return;
            }
            add(entries, assetRow(asset, null, () -> {
                hideKeyboard(search);
                selectAsset(asset);
            }), shown == 0 ? 0 : 10);
            shown++;
        }
        if (shown == 0) add(entries, label("No matching vehicles or machines.", 18, false, COUNTER_DIM), 0);
    }

    private View assetRow(FuelStore.Asset asset, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.addView(counterIcon(R.drawable.ic_store_stock, HOME_GREEN, Color.TRANSPARENT, 3, 0),
                new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout words = column();
        add(words, label(asset.label, 17, true, COUNTER_INK), 0);
        if (detail != null) add(words, label(detail, 12, false, COUNTER_DIM), 2);
        LinearLayout.LayoutParams stretch = new LinearLayout.LayoutParams(0, -2, 1);
        stretch.setMarginStart(dp(10));
        row.addView(words, stretch);
        boolean rented = "Rented".equalsIgnoreCase(asset.ownership);
        TextView ownership = label(rented ? "Rented" : "Company", 12, true, rented ? 0xff664818 : HOME_GREEN);
        ownership.setPadding(dp(8), dp(4), dp(8), dp(4));
        ownership.setBackground(shape(rented ? HOME_GOLD : COUNTER_MINT,
                rented ? HOME_GOLD : COUNTER_MINT, 10));
        row.addView(ownership);
        decorateCard(row, asset.label + ", " + ownership.getText() + (detail == null ? "" : ", " + detail),
                action, COUNTER_WHITE, 10);
        return row;
    }

    private void registerAsset() {
        LinearLayout inputs = column();
        inputs.setPadding(dp(24), 0, dp(24), dp(8));
        EditText label = field(inputs, "Registration number or machine ID", "e.g. Tipper ABC-1234", false, 55);
        android.widget.RadioGroup owners = new android.widget.RadioGroup(this);
        android.widget.RadioButton company = new android.widget.RadioButton(this);
        company.setId(View.generateViewId());
        company.setText("Company owned");
        android.widget.RadioButton rented = new android.widget.RadioButton(this);
        rented.setId(View.generateViewId());
        rented.setText("Rented");
        owners.addView(company);
        owners.addView(rented);
        owners.check(company.getId());
        add(inputs, owners, 8);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Register vehicle or machine")
                .setView(inputs).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = value(label);
            if (name.isEmpty()) {
                label.setError("Enter a registration number or machine ID.");
                return;
            }
            try {
                store.addAsset(name, owners.getCheckedRadioButtonId() == rented.getId() ? "Rented" : "Company owned");
                dialog.dismiss();
                if (page == Page.ASSET) {
                    for (FuelStore.Asset asset : store.assets()) {
                        if (asset.label.equals(name)) {
                            selectAsset(asset);
                            break;
                        }
                    }
                } else {
                    notifyUser("Vehicle or machine registered.");
                }
                syncNow();
            } catch (SQLiteConstraintException error) {
                label.setError("This vehicle or machine is already registered.");
            } catch (SQLiteException error) {
                label.setError("Could not save this vehicle or machine.");
            }
        }));
        dialog.show();
    }

    private void saveAndPrint() {
        if (issue ? page != Page.CONFIRM_ISSUE : page != Page.AMOUNT) return;
        if (issue && selectedAsset == null) {
            go(Page.ASSET);
            return;
        }
        try {
            savedId = store.record(storageId, issue, volume(), selectedAsset == null ? null : selectedAsset.id,
                    document, meter);
        } catch (IllegalArgumentException error) {
            status.setText(error.getMessage());
            return;
        } catch (SQLiteException error) {
            status.setText("Could not save this entry. Please try again.");
            return;
        }
        FuelStore.Movement movement = store.movement(savedId);
        savedPrintJob = null;
        savedPrintUnavailable = false;
        go(Page.SAVED);
        syncNow();
        print(movement);
    }

    private void refreshHistory() {
        if (history == null) return;
        history.removeAllViews();
        add(history, sectionBanner("Past slips", "Find, check and reprint saved records"), 0);
        LinearLayout filters = counterPanel(COUNTER_MINT);
        add(filters, label("Find a slip", 24, true, COUNTER_INK), 0);
        add(filters, button(historyAsset == null ? "Filter by vehicle or machine" : historyAsset.label,
                false, this::chooseHistoryFilter), 13);
        if (historyAsset != null) {
            add(filters, label(FuelStore.litres(store.issuedTo(historyAsset.id)) + " issued in total",
                    19, true, COUNTER_DEEP), 14);
        }

        LinearLayout entries = column();
        Long filter = historyAsset == null ? null : historyAsset.id;
        List<FuelStore.Movement> movements = store.history(filter, historyLimit + 1);
        if (movements.isEmpty()) {
            LinearLayout empty = counterPanel(COUNTER_WHITE);
            add(empty, label("No entries yet.", 19, false, COUNTER_DIM), 0);
            add(entries, empty, 0);
        }
        for (int i = 0; i < Math.min(movements.size(), historyLimit); i++) {
            addMovement(entries, movements.get(i), i == 0 ? 0 : 10);
        }
        if (movements.size() > historyLimit) {
            add(entries, button("Show more entries", false, () -> {
                historyLimit += PAGE_SIZE;
                refreshHistory();
            }), 10);
        }
        fillHeight(history, splitPane(filters, entries, wideCounter, 0.85f, 1.55f), 18);
    }

    private void chooseHistoryFilter() {
        List<FuelStore.Asset> assets = store.assets();
        String[] choices = new String[assets.size() + 1];
        choices[0] = "All movements";
        for (int i = 0; i < assets.size(); i++) choices[i + 1] = assets.get(i).toString();
        new AlertDialog.Builder(this).setTitle("Filter fuel history").setItems(choices, (dialog, which) -> {
            historyAsset = which == 0 ? null : assets.get(which - 1);
            historyLimit = PAGE_SIZE;
            refreshHistory();
        }).setNegativeButton("Cancel", null).show();
    }

    private void addMovement(LinearLayout entries, FuelStore.Movement movement, int top) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setBackground(shape(COUNTER_WHITE, COUNTER_LINE, 15));
        LinearLayout details = column();
        String name = movement.asset == null ? movement.kind : movement.asset;
        FuelStore.Storage source = store.storage(movement.storageId);
        String location = source == null ? movement.station : source.site + " / " + source.name;
        String quantity = FuelStore.litres(Math.abs(movement.volume));
        if (source != null) quantity = (movement.volume < 0 ? "−" : "+") + quantity;
        details.addView(label(name + "  ·  " + quantity, 19, true, COUNTER_INK));
        add(details, label(movement.slip() + "  ·  " + formatTime(movement.recordedAt),
                13, false, MUTED), 3);
        add(details, label(location, 13, false, MUTED), 3);
        if (movement.authorised != null) {
            add(details, label(OperationsActivity.formatDifference(-movement.volume - movement.authorised),
                    13, false, MUTED), 3);
        }
        if (FuelStore.ADJUSTMENT.equals(movement.kind)) {
            add(details, label(movement.reference, 13, false, MUTED), 3);
        }
        if (movement.syncError != null) {
            add(details, label("Excluded from totals · " + movement.syncError, 13, true, MUTED), 3);
        }
        if (movement.erpReference != null) {
            add(details, label("ERP " + movement.erpReference, 13, false, MUTED), 3);
        }
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        if (source != null && movement.syncError == null
                && (FuelStore.RECEIPT.equals(movement.kind) || FuelStore.ISSUE.equals(movement.kind))) {
            Button reprint = button("Reprint", false, () -> print(movement));
            reprint.setContentDescription("Reprint " + movement.slip());
            row.addView(reprint);
        } else if (movement.attachment != null) {
            Button photo = button("Receipt photo", false, () -> viewPhoto(movement.attachment));
            photo.setContentDescription("Receipt photo for " + movement.slip());
            row.addView(photo);
        }
        add(entries, row, top);
    }

    private void print(FuelStore.Movement movement) {
        boolean currentSlip = page == Page.SAVED && movement.id == savedId;
        try {
            PrintJob job = FuelSlip.print(this, store.storage(movement.storageId), movement);
            if (currentSlip) {
                savedPrintJob = job;
                savedPrintUnavailable = job == null;
            }
        } catch (RuntimeException error) {
            if (currentSlip) {
                savedPrintJob = null;
                savedPrintUnavailable = true;
            }
            notifyUser("Print unavailable. The entry is saved. Use Reprint to try again.");
        }
        if (currentSlip) refreshPrintStatus();
    }

    static String formatTime(long timestamp) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(timestamp));
    }
}
