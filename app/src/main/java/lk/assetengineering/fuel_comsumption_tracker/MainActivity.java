package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.print.PrintJob;
import android.print.PrintJobId;
import android.print.PrintManager;
import android.content.pm.PackageManager;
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

import androidx.activity.result.contract.ActivityResultContracts;
import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.BarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

public class MainActivity extends FuelActivity {
    static final String STAFF_WORKSPACE = "staff_workspace";
    private static final String TABLET_SETUP_ACTION = "lk.assetengineering.fuel_comsumption_tracker.TABLET_SETUP";
    private static final String OUTSIDE_FUEL_ACTION = "lk.assetengineering.fuel_comsumption_tracker.OUTSIDE_FUEL";
    private static final int PAGE_SIZE = 20;
    private static final int HOME_GREEN = 0xff0f6e56;
    private static final int HOME_CREAM = 0xfff4f1ea;
    private static final int HOME_GOLD = 0xfffaeeda;
    private static final int HOME_MINT = 0xffe1f5ee;
    private static final int HOME_WHITE = Color.WHITE;

    private FuelStore store;
    private long storageId;
    private boolean wideCounter;
    private enum Page { HOME, SETUP, CONNECT, OPENING, CONFIRM_STORE, TABLET_SETUP,
        ASSET, CONFIRM_ASSET, DELIVERY, AMOUNT, CONFIRM, SAVED, PRINTER, HISTORY, HISTORY_ASSET, SLIP }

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
    private boolean historyOpenedFromDashboard;
    private boolean issue = true;
    private int historyLimit = PAGE_SIZE;
    private long historySlipId;
    private String assetSearch = "";
    private int assetListOffset;
    private String assetOwnerFilter = "";
    private BarcodeView liveScanner;
    private final ActivityResultLauncher<String> cameraPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (page == Page.CONFIRM_ASSET && selectedAsset == null) buildScreen();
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
        store = new FuelStore(this);
        storageId = getPreferences(MODE_PRIVATE).getLong("storage", 0);
        if (store.storage(storageId) == null) storageId = 0;
        if (savedState != null) {
            String previous = savedState.getString("page", Page.HOME.name());
            try {
                page = "REVIEW".equals(previous) ? Page.AMOUNT
                        : "ASSET_LIST".equals(previous) ? Page.ASSET
                        : "CONFIRM_ISSUE".equals(previous) ? Page.CONFIRM : Page.valueOf(previous);
            } catch (IllegalArgumentException error) {
                page = Page.HOME;
            }
            issue = savedState.getBoolean("issue", true);
            amount = savedState.getString("quantity", "");
            assetSearch = savedState.getString("assetSearch", "");
            assetListOffset = Math.max(0, savedState.getInt("assetListOffset"));
            document = savedState.getString("reference", "");
            meter = savedState.getString("reading", "");
            savedId = savedState.getLong("savedId");
            assetOwnerFilter = savedState.getString("assetOwnerFilter", "");
            savedPrintUnavailable = savedState.getBoolean("printUnavailable");
            PrintJobId jobId = savedState.getParcelable("printJob");
            if (jobId != null) {
                for (PrintJob job : getSystemService(PrintManager.class).getPrintJobs()) {
                    if (jobId.equals(job.getId())) savedPrintJob = job;
                }
            }
            historySlipId = savedState.getLong("historySlipId");
            historyOpenedFromDashboard = savedState.getBoolean("historyOpenedFromDashboard");
            historyLimit = Math.max(PAGE_SIZE, savedState.getInt("historyLimit", PAGE_SIZE));
            selectedAsset = store.asset(savedState.getLong("asset"));
            historyAsset = store.asset(savedState.getLong("filter"));
        }
        if (storageId == 0 && (page == Page.ASSET || page == Page.CONFIRM_ASSET
                || page == Page.DELIVERY || page == Page.AMOUNT || page == Page.CONFIRM)) {
            page = Page.SETUP;
        }
        if (page == Page.CONFIRM && (amount.isEmpty() || (issue && selectedAsset == null))) {
            page = issue && selectedAsset == null ? Page.ASSET : Page.AMOUNT;
        }
        if (storageId == 0 && (page == Page.HOME || page == Page.SETUP || page == Page.CONNECT)
                && !store.storages().isEmpty()) page = Page.CONFIRM_STORE;
        if (storageId == 0 && page == Page.HOME) page = Page.SETUP;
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
        state.putInt("assetListOffset", assetListOffset);
        state.putString("reference", document);
        state.putString("reading", meter);
        state.putLong("savedId", savedId);
        state.putString("assetOwnerFilter", assetOwnerFilter);
        state.putBoolean("printUnavailable", savedPrintUnavailable);
        if (savedPrintJob != null) state.putParcelable("printJob", savedPrintJob.getId());
        state.putLong("historySlipId", historySlipId);
        state.putBoolean("historyOpenedFromDashboard", historyOpenedFromDashboard);
        state.putInt("historyLimit", historyLimit);
        if (selectedAsset != null) state.putLong("asset", selectedAsset.id);
        if (historyAsset != null) state.putLong("filter", historyAsset.id);
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.close();
        super.onDestroy();
    }

    private void buildScreen() {
        if (liveScanner != null) {
            liveScanner.pause();
            liveScanner = null;
        }
        if (printStatus != null) printStatus.removeCallbacks(refreshPrintStatusTask);
        LinearLayout root = column();
        boolean fuelDesk = page == Page.DELIVERY || page == Page.PRINTER || isSetupPage() || page == Page.HISTORY || page == Page.HISTORY_ASSET || page == Page.SLIP
                || storageId != 0 && (page == Page.HOME || page == Page.ASSET || page == Page.CONFIRM_ASSET || page == Page.SAVED
                || page == Page.CONFIRM || page == Page.AMOUNT);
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
        int inset = dp(wideCounter ? 28 : 15);
        form.setPadding(inset, inset, inset, inset);
        fillHeight(counter, form, 0);
        if (page == Page.SETUP) showFirstLaunch();
        if (page == Page.CONNECT) showConnectionForm();
        if (page == Page.OPENING) showOpeningForm();
        if (page == Page.CONFIRM_STORE) showStoreConfirmation();
        if (page == Page.TABLET_SETUP) showTabletSetup();
        if (page == Page.ASSET) showAsset();
        if (page == Page.CONFIRM_ASSET) showScannedAssetConfirmation();
        if (page == Page.DELIVERY) showDeliveryChoices();
        if (page == Page.AMOUNT) showAmount();
        if (page == Page.CONFIRM) showConfirmation();
        if (page == Page.SAVED) showSaved();
        if (page == Page.PRINTER) showPrinterProblem();
        if (page == Page.HISTORY) {
            history = form;
            refreshHistory();
        }
        if (page == Page.SLIP) showSlip();
        if (page == Page.HISTORY_ASSET) add(form, assetSearchPane(), 0);
    }

    private void showHome(LinearLayout home, boolean wide) {
        FuelStore.Storage storage = store.storage(storageId);
        add(home, counterBar(storage, false), 0);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        int padding = wide ? dp(28) : dp(14);
        body.setPadding(padding, padding, padding, padding);
        fillHeight(home, body, 0);

        LinearLayout jobs = column();
        if (storage == null) {
            TextView heading = label("Set up this tablet", 30, true, COUNTER_INK);
            ViewCompat.setAccessibilityHeading(heading, true);
            add(jobs, heading, 0);
            add(jobs, label("Connect to your store or add the first storage point.", 17, false, COUNTER_DIM), 8);
            add(jobs, action("Set up tablet", true, () -> go(
                    store.storages().isEmpty() ? Page.SETUP : Page.CONFIRM_STORE)), 16);
            add(body, jobs, 0);
            return;
        }

        View give = homeJobCard(R.drawable.ic_fuel_desk_arrow, "Give fuel", "Scan a vehicle or machine QR label",
                HOME_GREEN, COUNTER_WHITE, () -> openFuelMode(true));
        View receive = homeJobCard(R.drawable.ic_fuel_desk_plus, "Add fuel", "Record a fuel delivery",
                HOME_GOLD, 0xff59421e, () -> openFuelMode(false));
        if (wide) {
            fillHeight(jobs, give, 0);
            fillHeight(jobs, receive, 16);
            body.addView(jobs, new LinearLayout.LayoutParams(0, -1, 1.62f));
            LinearLayout.LayoutParams railSize = new LinearLayout.LayoutParams(0, -1, 1f);
            railSize.setMarginStart(dp(24));
            body.addView(counterRail(true), railSize);
        } else {
            add(jobs, give, 0);
            add(jobs, receive, 12);
            add(body, jobs, 0);
            add(body, counterRail(false), 14);
        }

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
        boolean entryHeader = page == Page.DELIVERY || page == Page.PRINTER || page == Page.ASSET || page == Page.CONFIRM_ASSET || page == Page.CONFIRM || page == Page.AMOUNT
                || page == Page.HISTORY || page == Page.HISTORY_ASSET || page == Page.SLIP || isSetupPage();
        boolean savedHeader = page == Page.SAVED;
        header.setBackgroundColor(homeHeader || entryHeader || savedHeader ? HOME_GREEN : COUNTER_DEEP);
        header.setPadding(homeHeader ? dp(24) : dp(12), dp(4),
                dp(24), dp(4));
        header.setMinimumHeight(dp(56));
        if (entryHeader) {
            TextView back = label("‹", 28, false, COUNTER_WHITE);
            back.setGravity(Gravity.CENTER);
            back.setContentDescription("Back");
            back.setOnClickListener(view -> back());
            header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            ImageView logo = counterIcon(homeHeader ? R.drawable.ic_job_issue : R.drawable.ic_counter_drop,
                    COUNTER_WHITE, Color.TRANSPARENT, 5, 0);
            int logoSize = homeHeader ? dp(26) : dp(32);
            header.addView(logo, new LinearLayout.LayoutParams(logoSize, logoSize));
        }
        String title = page == Page.PRINTER ? "Printer problem" : page == Page.DELIVERY ? "Add fuel" : page == Page.ASSET ? "Choose vehicle or machine"
                : page == Page.CONFIRM_ASSET ? "Scan asset QR"
                : page == Page.CONFIRM ? "Check and confirm"
                : page == Page.HISTORY ? (historyAsset == null ? "Past slips" : "Asset fuel history")
                : page == Page.HISTORY_ASSET ? "Vehicle issue history"
                : page == Page.SLIP ? "Slip details"
                : page == Page.SETUP ? "Set up tablet" : page == Page.CONNECT ? "Connect to an existing store"
                : page == Page.OPENING ? "Set up a new store" : page == Page.CONFIRM_STORE ? "Confirm your store"
                : page == Page.AMOUNT ? (issue ? "Enter litres" : "Add fuel")
                : savedHeader ? "Saved" : "Asset Fuel";
        TextView name = label(title, homeHeader ? 20 : entryHeader ? 17 : 20,
                true, COUNTER_WHITE);
        ViewCompat.setAccessibilityHeading(name, true);
        LinearLayout.LayoutParams brand = new LinearLayout.LayoutParams(0, -2, 1);
        brand.setMarginStart(homeHeader ? dp(8) : dp(9));
        header.addView(name, brand);
        if (storage != null) {
            TextView site = label(storage.site + " / " + storage.name,
                    13, false, 0xffd7e8db);
            site.setGravity(android.view.Gravity.END);
            site.setMaxWidth(dp(Math.min(300, getResources().getConfiguration().screenWidthDp / 2)));
            if (homeHeader && store.storages().size() > 1) {
                site.setText(storage.site + " / " + storage.name + "  ▾");
                site.setContentDescription("Change store. Current store: " + storage.site + " / " + storage.name);
                site.setMinHeight(dp(48));
                site.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                site.setFocusable(true);
                site.setOnClickListener(view -> chooseStorage());
            }
            header.addView(site);
        }
        boolean issuing = page == Page.ASSET || page == Page.CONFIRM_ASSET
                || issue && (page == Page.AMOUNT || page == Page.CONFIRM);
        boolean editingFuel = issuing || page == Page.DELIVERY || page == Page.AMOUNT || page == Page.CONFIRM;
        if (editingFuel || savedHeader || page == Page.PRINTER || page == Page.SLIP
                || page == Page.HISTORY || page == Page.HISTORY_ASSET) {
            if (wideCounter && issuing) {
                header.addView(label("Give fuel", 13, false, 0xffd7e8db));
            }
            TextView home = label("Home", 14, true, COUNTER_WHITE);
            home.setGravity(Gravity.CENTER);
            home.setMinHeight(dp(48));
            home.setPadding(dp(14), 0, dp(14), 0);
            home.setBackground(shape(0x22ffffff, 0x44ffffff, 12));
            home.setFocusable(true);
            home.setOnClickListener(view -> {
                if (editingFuel) leaveFuelEntry();
                else go(Page.HOME);
            });
            LinearLayout.LayoutParams homeSpacing = new LinearLayout.LayoutParams(-2, -2);
            homeSpacing.setMarginStart(dp(10));
            header.addView(home, homeSpacing);
        }
        if (showBack && !entryHeader) header.addView(button("Back", false, this::back));
        return header;
    }

    private boolean isSetupPage() {
        return page == Page.SETUP || page == Page.CONNECT || page == Page.OPENING || page == Page.CONFIRM_STORE;
    }

    private View homeJobCard(int icon, String title, String detail, int fill, int ink, Runnable action) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER);
        card.setMinimumHeight(dp(150));
        card.setPadding(dp(14), dp(16), dp(14), dp(16));
        int iconSize = dp(36);
        card.addView(counterIcon(icon, ink, Color.TRANSPARENT, 2, 0),
                new LinearLayout.LayoutParams(iconSize, iconSize));
        TextView heading = label(title, wideCounter && page == Page.HOME ? 36 : 28,
                true, ink);
        heading.setGravity(Gravity.CENTER);
        add(card, heading, 6);
        TextView subtitle = label(detail, 15, false, ink);
        subtitle.setGravity(Gravity.CENTER);
        add(card, subtitle, 3);
        decorateCard(card, title, action, fill, 20);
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
        if (wide) stock.setMinimumHeight(dp(156));
        stock.setBackground(shape(HOME_WHITE, COUNTER_LINE, 12));
        add(stock, label("Recorded stock", 14, false, COUNTER_DIM), 0);
        balance = label("", wide ? 50 : 36, true, HOME_GREEN);
        balance.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        balance.setLetterSpacing(-0.045f);
        add(stock, balance, 0);
        syncStatus = label(homeSyncMessage(), 13, false, COUNTER_DIM);
        syncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(stock, syncStatus, 2);
        rail.addView(stock, new LinearLayout.LayoutParams(-1, -2));
        int gap = 12;
        add(rail, utilityCard(R.drawable.ic_job_outside, "Outside station fuel", "Record a station receipt",
                HOME_MINT, () -> openOperations(OperationsActivity.OUTSIDE)), gap);
        add(rail, utilityCard(R.drawable.ic_store_stock, "Check stock", null, HOME_WHITE,
                () -> openOperations(OperationsActivity.CHECK)), gap);
        add(rail, utilityCard(R.drawable.ic_job_outside, "Past slips", null, HOME_WHITE, this::openPastSlips), gap);
        add(rail, utilityCard(R.drawable.ic_job_issue, "Vehicle issue history", null, HOME_WHITE,
                this::chooseHistoryFilter), gap);
        return rail;
    }

    private View utilityCard(int icon, String title, String detail, int fill, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setPadding(dp(12), dp(7), dp(12), dp(7));
        card.setMinimumHeight(dp(detail == null ? 56 : 72));
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.addView(counterIcon(icon, COUNTER_DEEP, Color.TRANSPARENT, 0, 0),
                new LinearLayout.LayoutParams(dp(23), dp(23)));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, -2, 1);
        gap.setMarginStart(dp(9));
        LinearLayout words = column();
        add(words, label(title, 16, true, COUNTER_INK), 0);
        if (detail != null) add(words, label(detail, 13, false, COUNTER_DIM), 2);
        card.addView(words, gap);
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
        if (page == Page.SETUP && storageId == 0) finish();
        else if (page == Page.PRINTER) go(Page.SAVED);
        else if (page == Page.SLIP) go(Page.HISTORY);
        else if (page == Page.CONNECT) go(storageId == 0 ? Page.SETUP : Page.TABLET_SETUP);
        else if (page == Page.OPENING) go(Page.SETUP);
        else if (page == Page.HISTORY_ASSET) {
            go(historyOpenedFromDashboard && historyAsset == null ? Page.HOME : Page.HISTORY);
        }
        else if (page == Page.HISTORY && historyAsset != null) {
            historyAsset = null;
            historyLimit = PAGE_SIZE;
            boolean returnToDashboard = historyOpenedFromDashboard;
            historyOpenedFromDashboard = false;
            go(returnToDashboard ? Page.HOME : Page.HISTORY);
        }
        else if (page == Page.CONFIRM) go(Page.AMOUNT);
        else if (page == Page.CONFIRM_ASSET || (page == Page.AMOUNT && issue)) go(Page.ASSET);
        else if (page == Page.AMOUNT && !issue) go(Page.DELIVERY);
        else if (page == Page.ASSET || page == Page.DELIVERY) leaveFuelEntry();
        else go(Page.HOME);
    }

    private void leaveFuelEntry() {
        if (selectedAsset == null && amount.isEmpty() && document.isEmpty() && meter.isEmpty()) {
            go(Page.HOME);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Leave this job?")
                .setMessage("This fuel entry has not been saved.")
                .setNegativeButton("Keep working", null)
                .setPositiveButton("Leave job", (dialog, which) -> go(Page.HOME)).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (liveScanner != null) liveScanner.resume();
        if (store == null) return;
        if (offerImportedStorage()) return;
        if (page == Page.CONFIRM || page == Page.SLIP) {
            buildScreen();
        } else {
            updateStock();
            if (history != null) refreshHistory();
        }
    }

    @Override
    protected void onPause() {
        if (liveScanner != null) liveScanner.pause();
        super.onPause();
    }

    @Override
    boolean usesSharedTabletLedger() {
        return store != null;
    }

    private String syncMessage() {
        if (lastSyncMessage != null) return lastSyncMessage;
        return FuelSync.configured(this) ? "Checking connection…" : "Entries stay on this tablet";
    }

    private String homeSyncMessage() {
        return "Shared ledger up to date".equals(lastSyncMessage) ? "Everything uploaded" : syncMessage();
    }

    @Override
    void syncResult(String message, boolean changed) {
        lastSyncMessage = message;
        if (syncStatus != null) {
            syncStatus.setText(page == Page.SAVED ? savedSyncMessage() : page == Page.HOME ? homeSyncMessage() : message);
        }
        if (!changed) return;
        if (offerImportedStorage()) return;
        if (page == Page.CONFIRM || page == Page.SLIP) {
            buildScreen();
        } else {
            updateStock();
            if (history != null) refreshHistory();
        }
    }

    private boolean offerImportedStorage() {
        if (storageId != 0 || (page != Page.HOME && page != Page.SETUP && page != Page.CONNECT)
                || store.storages().isEmpty()) return false;
        go(Page.CONFIRM_STORE);
        return true;
    }

    private void showFirstLaunch() {
        LinearLayout setup = centeredForm();
        add(setup, label("Set up this tablet", 30, true, COUNTER_INK), 0);
        add(setup, label("Use the connection details from your office, or enter the opening balance for a new store.", 16, false, COUNTER_DIM), 8);
        add(setup, button("Connect to an existing store", true, () -> go(Page.CONNECT)), 16);
        add(setup, button("Set up a new store", false, () -> go(Page.OPENING)), 8);
    }

    private void showConnectionForm() {
        android.content.SharedPreferences settings = FuelSync.settings(this);
        LinearLayout inputs = counterPanel(COUNTER_WHITE);
        add(inputs, label("Use the connection details from the office.", 17, false, COUNTER_DIM), 0);
        EditText server = field(inputs, "Shared server address", "https://fuel.example.com", false, 200);
        server.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(settings.getString("server", ""));
        EditText token = field(inputs, "Tablet access token", "", false, 200);
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(settings.getString("token", ""));
        syncStatus = label(syncMessage(), 15, false, COUNTER_DIM);
        syncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(inputs, syncStatus, 12);
        add(inputs, button("Connect and sync", true, () -> {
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
            hideKeyboard(token);
            syncNow();
        }), 12);
        add(inputs, button("Back", false, this::back), 8);
        add(centeredForm(), inputs, 0);
    }

    private void showTabletSetup() {
        add(form, sectionBanner("Tablet setup", "Connection and registration"), 0);
        add(form, label("For the person setting up this tablet.", 17, false, MUTED), 6);
        add(form, button("Connect tablet to server", true, () -> go(Page.CONNECT)), 16);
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
        assetSearch = "";
        assetListOffset = 0;
        amount = "";
        document = "";
        meter = "";
        savedId = 0;
        assetOwnerFilter = "";
        go(issue ? Page.ASSET : Page.DELIVERY);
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

    private void showOpeningForm() {
        form.setFocusableInTouchMode(true);
        LinearLayout inputs = counterPanel(COUNTER_WHITE);
        add(inputs, label("Use the physically measured fuel balance.", 17, false, COUNTER_DIM), 0);
        EditText site = field(inputs, "Site name", "e.g. Extraction Site X", false, 50);
        EditText storage = field(inputs, "Storage name", "e.g. Diesel barrel stock", false, 50);
        EditText opening = field(inputs, "Opening balance in litres", "e.g. 200", true, 11);
        add(inputs, button("Save opening balance", true, () -> {
            if (page != Page.OPENING) return;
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
                store.setOpeningStock(value(site), value(storage), openingStock);
                hideKeyboard(opening);
                go(Page.CONFIRM_STORE);
            } catch (SQLiteException error) {
                notifyUser("Could not save storage. Please try again.");
            }
        }), 18);
        add(centeredForm(), inputs, 0);
    }

    private void showStoreConfirmation() {
        List<FuelStore.Storage> storages = store.storages();
        LinearLayout choices = centeredForm();
        add(choices, label(storages.isEmpty() ? "No stores are available yet." : "Choose the store for this tablet.",
                17, false, COUNTER_DIM), 0);
        for (FuelStore.Storage storage : storages) {
            String detail = storage.site + " · " + FuelStore.litres(store.balance(storage.id)) + " recorded";
            add(choices, jobCard(R.drawable.ic_store_stock, storage.name, detail, storages.size() == 1, () -> {
                page = Page.HOME;
                selectStorage(storage.id);
                syncNow();
            }), 12);
        }
        add(choices, button("Back to setup", false, () -> go(Page.SETUP)), 12);
    }

    private void showDeliveryChoices() {
        add(form, label("Expected deliveries", 16, true, COUNTER_INK), 0);
        add(form, label("No expected deliveries are available on this tablet.", 15, false, COUNTER_DIM), 8);
        add(form, button("+   Other delivery", false, () -> go(Page.AMOUNT)), 24);
        fillHeight(form, new View(this), 0);
        add(form, button("Cancel", false, this::leaveFuelEntry), 12);
    }

    private void showPrinterProblem() {
        LinearLayout actions = centeredForm();
        add(actions, label("The fuel entry is saved", 22, true, HOME_GREEN), 0);
        add(actions, label("Check the printer, paper and connection.", 16, false, COUNTER_DIM), 8);
        add(actions, button("Try printing again", true, () -> {
            FuelStore.Movement saved = store.movement(savedId);
            go(Page.SAVED);
            if (saved != null) print(saved);
        }), 16);
        add(actions, button("Print later from Past slips", false, () -> go(Page.HOME)), 8);
    }

    private LinearLayout centeredForm() {
        form.setGravity(Gravity.CENTER);
        LinearLayout card = column();
        form.addView(card, new LinearLayout.LayoutParams(wideCounter ? dp(550) : -1, -2));
        return card;
    }

    private void showAsset() {
        View scan = homeJobCard(R.drawable.ic_counter_scan, "Scan asset QR label", "Vehicles and machines",
                HOME_GREEN, COUNTER_WHITE, () -> startAssetScan());
        LinearLayout scanPane = column();
        if (wideCounter) scanPane.addView(scan, new LinearLayout.LayoutParams(-1, dp(300)));
        else add(scanPane, scan, 0);
        add(scanPane, button("Cancel", false, this::leaveFuelEntry), 10);
        fillHeight(form, splitPane(scanPane, assetSearchPane(), wideCounter, 1f, 2.3f), 0);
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
        LinearLayout summary = column();
        if (issue) {
            if (selectedAsset != null) {
                add(summary, assetRow(selectedAsset, "Tap to change vehicle or machine", () -> go(Page.ASSET)), 0);
            }
        } else {
            LinearLayout destination = counterPanel(COUNTER_WHITE);
            add(destination, label("Receiving store", 13, false, COUNTER_DIM), 0);
            add(destination, label(storage.name, 20, true, COUNTER_INK), 3);
            add(destination, label(storage.site, 14, false, COUNTER_DIM), 3);
            add(summary, destination, 0);
        }

        LinearLayout number = new LinearLayout(this);
        number.setGravity(android.view.Gravity.CENTER_VERTICAL);
        number.setPadding(dp(18), dp(12), dp(18), dp(12));
        number.setMinimumHeight(dp(wideCounter ? 126 : 104));
        number.setBackground(shape(0xff0b352c, 0xff0b352c, 14));
        amountDisplay = label("", wideCounter ? 60 : 44, true, COUNTER_WHITE);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(amountDisplay,
                22, wideCounter ? 60 : 44, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        amountDisplay.setMaxLines(1);
        amountDisplay.setLetterSpacing(-0.05f);
        amountDisplay.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        number.addView(amountDisplay, new LinearLayout.LayoutParams(0, -1, 1));
        amountDisplay.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        amountDisplay.setPadding(0, 0, dp(10), 0);
        number.addView(label("litres", 19, true, 0xffcbded1));
        if (wideCounter) add(summary, number, 18);
        else add(summary, number, 12);
        updateAmount();

        LinearLayout keypad = column();
        if (!issue) {
            Button fullBarrel = button("Full barrel (200 L)", false, () -> {
                amount = "200";
                status.setText("");
                updateAmount();
            });
            fullBarrel.setBackground(shape(HOME_GOLD, COUNTER_LINE, 12));
            add(keypad, fullBarrel, 0);
        }
        addKeypad(keypad);
        status = label("", 16, true, 0xff973921);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (wideCounter) {
            addAmountActions(summary);
            fillHeight(form, splitPane(summary, keypad, true, 1.65f, 1f), 0);
        } else {
            add(form, summary, 14);
            add(form, keypad, 12);
            addAmountActions(form);
        }
    }

    private void addAmountActions(LinearLayout parent) {
        String details = issue ? (document.isEmpty() && meter.isEmpty() ? "Optional details" : "Edit details")
                : (document.isEmpty() ? "Add delivery note or PO number" : "Delivery reference: " + document);
        add(parent, button(details, false, this::editOptionalDetails), 9);
        add(parent, status, 8);
        if (wideCounter) fillHeight(parent, new View(this), 0);
        add(parent, button(issue ? "Save and print" : "Check and confirm", true, this::confirmAmount), 12);
        add(parent, button("Cancel", false, this::leaveFuelEntry), 8);
    }

    private void addKeypad(LinearLayout keypad) {
        add(keypad, FuelKeypad.create(this, key -> {
            amount = FuelKeypad.edit(amount, key);
            status.setText("");
            updateAmount();
        }), 8);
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
        go(issue && selectedAsset == null ? Page.ASSET : Page.CONFIRM);
    }

    private void showConfirmation() {
        if (wideCounter) form.setGravity(Gravity.CENTER);
        FuelStore.Storage storage = store.storage(storageId);
        long quantity = volume();
        long available = store.balance(storageId);
        LinearLayout review = column();
        review.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout summary = counterPanel(COUNTER_WHITE);
        summary.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView recipient = label(issue ? "Give to " + selectedAsset.label : "Add to " + storage.name,
                19, true, COUNTER_INK);
        recipient.setGravity(Gravity.CENTER);
        add(summary, recipient, 0);
        TextView litres = label(FuelStore.litres(quantity), wideCounter ? 64 : 46, true, COUNTER_INK);
        litres.setGravity(Gravity.CENTER);
        add(summary, litres, 6);
        TextView source = label(issue ? "From " + storage.site + " / " + storage.name : storage.site,
                15, false, COUNTER_DIM);
        source.setGravity(Gravity.CENTER);
        add(summary, source, 4);
        long projectedStock = issue ? available - quantity : available + quantity;
        TextView projected = label("Recorded stock after " + (issue ? "issue: " : "delivery: ")
                + FuelStore.litres(projectedStock),
                16, true, HOME_GREEN);
        projected.setGravity(Gravity.CENTER);
        add(summary, projected, 12);

        status = label("", 16, true, 0xff973921);
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (!issue && !document.isEmpty()) {
            TextView reference = label("Delivery reference: " + document, 14, false, COUNTER_DIM);
            reference.setGravity(Gravity.CENTER);
            add(summary, reference, 8);
        }
        boolean canSave = !issue || quantity <= available;
        if (!canSave) status.setText("Stock has changed. Go back and check the litres.");
        add(review, summary, 0);
        add(review, status, 6);
        Button confirm = action("Confirm and print", true, this::saveAndPrint);
        confirm.setTextColor(COUNTER_DEEP);
        confirm.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x281b372d),
                shape(COUNTER_GOLD, COUNTER_GOLD, 16), null));
        confirm.setEnabled(canSave);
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
            add(form, button("Open Past slips", true, this::openPastSlips), 12);
            add(form, button("Back to fuel desk", false, () -> go(Page.HOME)), 8);
            return;
        }
        String quantity = FuelStore.litres(Math.abs(saved.volume));
        boolean fuelIssue = saved.asset != null;
        FuelStore.Storage storage = store.storage(saved.storageId);
        LinearLayout receipt = column();
        add(receipt, label(fuelIssue ? "Fuel issued successfully" : "Fuel received successfully",
                27, true, COUNTER_INK), 0);
        LinearLayout outcome = counterPanel(COUNTER_MINT);
        add(outcome, label(fuelIssue ? quantity + " given to " + saved.asset : quantity + " added to stock",
                17, true, HOME_GREEN), 0);
        add(receipt, outcome, 10);
        add(receipt, label("Slip " + saved.slip(), 15, false, COUNTER_DIM), 10);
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
        LinearLayout preview = counterPanel(COUNTER_WHITE);
        add(preview, label(fuelIssue ? "FUEL ISSUE SLIP" : "RECEIVING NOTE", 15, true, COUNTER_INK), 0);
        add(preview, label("No. " + saved.slip(), 14, true, HOME_GREEN), 8);
        if (fuelIssue) add(preview, label("Asset  " + saved.asset, 14, false, COUNTER_INK), 8);
        if (storage != null) add(preview, label("Store  " + storage.name, 14, false, COUNTER_INK), 8);
        add(preview, label("Date  " + formatTime(saved.recordedAt), 14, false, COUNTER_INK), 8);
        add(preview, label(quantity, 30, true, HOME_GREEN), 10);
        add(actions, preview, 0);
        add(actions, button("Done", true, () -> go(Page.HOME)), 8);
        add(actions, button(fuelIssue ? "Give fuel to another asset" : "Add more fuel",
                false, () -> openFuelMode(fuelIssue)), 6);
        add(actions, button("Reprint slip", false, () -> print(saved)), 6);
        add(actions, button("Printer problem", false, () -> go(Page.PRINTER)), 6);
        fillHeight(form, splitPane(receipt, actions, wideCounter, 1.35f, 1f), 0);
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
        selectedAsset = asset;
        go(Page.CONFIRM_ASSET);
    }

    private void startAssetScan() {
        selectedAsset = null;
        go(Page.CONFIRM_ASSET);
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            cameraPermission.launch(android.Manifest.permission.CAMERA);
    }

    private void showScannedAssetConfirmation() {
        if (selectedAsset == null) {
            LinearLayout camera = counterPanel(COUNTER_WHITE);
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                liveScanner = new BarcodeView(this);
                liveScanner.setDecoderFactory(new DefaultDecoderFactory(java.util.Collections.singletonList(BarcodeFormat.QR_CODE)));
                camera.addView(liveScanner, new LinearLayout.LayoutParams(-1, dp(320)));
                liveScanner.decodeContinuous(result -> {
                    if (page == Page.CONFIRM_ASSET && selectedAsset == null) selectScannedAsset(result.getText());
                });
                liveScanner.resume();
            } else add(camera, button("Allow camera access", false, this::startAssetScan), 0);
            add(camera, label("Point the camera at the vehicle or machine QR label", 16, false, COUNTER_DIM), 12);
            LinearLayout options = column();
            add(options, button("Choose from list instead", false, () -> go(Page.ASSET)), 0);
            fillHeight(form, splitPane(camera, options, wideCounter, 1.6f, 1f), 0);
            return;
        }
        LinearLayout scanPanel = counterPanel(COUNTER_WHITE);
        scanPanel.setGravity(Gravity.CENTER);
        scanPanel.setMinimumHeight(dp(wideCounter ? 380 : 150));
        scanPanel.addView(counterIcon(R.drawable.ic_counter_scan, HOME_GREEN, COUNTER_MINT, 16, 16),
                new LinearLayout.LayoutParams(dp(100), dp(100)));
        TextView scanHint = label("Point the camera at the vehicle or machine QR label",
                16, false, COUNTER_DIM);
        scanHint.setGravity(Gravity.CENTER);
        add(scanPanel, scanHint, 14);
        LinearLayout summary = counterPanel(COUNTER_WHITE);
        add(summary, label("Found in the tablet register", 14, true, HOME_GREEN), 0);
        add(summary, label(selectedAsset.label, 32, true, COUNTER_INK), 6);
        add(summary, label(selectedAsset.ownership, 17, false, COUNTER_DIM), 5);
        add(summary, label("Last fuel given", 16, true, COUNTER_INK), 18);
        FuelStore.Movement last = store.latestFuelIssue(selectedAsset.id);
        if (last == null) {
            add(summary, label("No previous fuel issue on this tablet.", 15, false, COUNTER_DIM), 5);
        } else {
            add(summary, label(FuelStore.litres(Math.abs(last.volume)) + " · " + formatTime(last.recordedAt),
                    18, true, HOME_GREEN), 5);
            FuelStore.Storage source = store.storage(last.storageId);
            String location = source == null ? last.station : source.site + " / " + source.name;
            if (location != null && !location.isEmpty()) add(summary, label(location, 15, false, COUNTER_DIM), 5);
        }
        LinearLayout actions = column();
        add(actions, summary, 0);
        add(actions, button("Confirm asset", true, () -> go(Page.AMOUNT)), 10);
        add(actions, button("Scan again", false, () -> {
            go(Page.ASSET);
            startAssetScan();
        }), 10);
        add(actions, button("Choose from list instead", false, () -> go(Page.ASSET)), 8);
        fillHeight(form, splitPane(scanPanel, actions, wideCounter, 1.55f, 1f), 0);
    }

    private void selectAsset(FuelStore.Asset asset) {
        selectedAsset = asset;
        go(Page.AMOUNT);
    }

    private View assetSearchPane() {
        LinearLayout searchPane = column();
        EditText search = field(searchPane, "Search vehicles and machines",
                "Registration or machine ID", false, 55);
        search.setText(assetSearch);
        search.setTextSize(16);
        LinearLayout pages = new LinearLayout(this);
        pages.setGravity(Gravity.CENTER_VERTICAL);
        add(searchPane, pages, 8);
        LinearLayout entries = column();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                assetSearch = text.toString();
                assetListOffset = 0;
                renderAssetList(entries, pages, search);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        renderAssetList(entries, pages, search);
        add(searchPane, entries, 10);
        return searchPane;
    }

    private void renderAssetList(LinearLayout entries, LinearLayout pages, EditText search) {
        entries.removeAllViews();
        pages.removeAllViews();
        List<FuelStore.Asset> assets = store.searchAssets(assetSearch.trim(), PAGE_SIZE + 1, assetListOffset);
        if (assets.isEmpty() && assetListOffset != 0) {
            assetListOffset = 0;
            assets = store.searchAssets(assetSearch.trim(), PAGE_SIZE + 1, 0);
        }
        int shown = Math.min(assets.size(), PAGE_SIZE);
        if (assetListOffset > 0 || assets.size() > PAGE_SIZE) {
            TextView range = label((assetListOffset + 1) + "–" + (assetListOffset + shown), 14, true, COUNTER_DIM);
            pages.addView(range, new LinearLayout.LayoutParams(0, -2, 1));
            if (assetListOffset > 0) pages.addView(button("Previous", false, () -> {
                assetListOffset -= PAGE_SIZE;
                renderAssetList(entries, pages, search);
            }));
            if (assets.size() > PAGE_SIZE) pages.addView(button("Next", false, () -> {
                assetListOffset += PAGE_SIZE;
                renderAssetList(entries, pages, search);
            }));
        }
        for (int i = 0; i < shown; i++) {
            FuelStore.Asset asset = assets.get(i);
            add(entries, assetRow(asset, null, () -> {
                hideKeyboard(search);
                if (page == Page.HISTORY_ASSET) {
                    historyAsset = asset;
                    historyLimit = PAGE_SIZE;
                    go(Page.HISTORY);
                } else selectAsset(asset);
            }), i == 0 ? 0 : 10);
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
        if (page != Page.CONFIRM) return;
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
        LinearLayout filters = counterPanel(COUNTER_WHITE);
        add(filters, label(historyAsset == null ? "Fuel slips" : historyAsset.label, 24, true, COUNTER_INK), 0);
        if (historyAsset != null) {
            FuelStore.FuelTotals totals = store.fuelTotals(historyAsset.id);
            add(filters, label(historyAsset.ownership, 15, false, COUNTER_DIM), 4);
            add(filters, label("Total fuel issued", 14, false, COUNTER_DIM), 14);
            add(filters, label(FuelStore.litres(totals.companyStock + totals.outsideStations),
                    36, true, HOME_GREEN), 3);
            add(filters, label("Company stores: " + FuelStore.litres(totals.companyStock),
                    15, false, COUNTER_DIM), 9);
            add(filters, label("Outside stations: " + FuelStore.litres(totals.outsideStations),
                    15, false, COUNTER_DIM), 5);
        }
        add(filters, button(historyAsset == null ? "Vehicle or machine fuel history" : "Choose another asset",
                false, this::chooseHistoryFilter), 13);

        LinearLayout entries = column();
        Long filter = historyAsset == null ? null : historyAsset.id;
        List<FuelStore.Movement> movements = store.history(filter, historyLimit + 1);
        if (movements.isEmpty()) {
            LinearLayout empty = counterPanel(COUNTER_WHITE);
            add(empty, label(historyAsset == null ? "No entries yet." : "No fuel issues for this asset yet.",
                    19, false, COUNTER_DIM), 0);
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
        if (historyAsset == null) {
            add(history, entries, 0);
            fillHeight(history, new View(this), 0);
            add(history, button("Back to home", false, () -> go(Page.HOME)), 12);
        } else fillHeight(history, splitPane(filters, entries, wideCounter, 0.85f, 1.55f), 0);
    }

    private void openPastSlips() {
        historyAsset = null;
        historyOpenedFromDashboard = false;
        historyLimit = PAGE_SIZE;
        go(Page.HISTORY);
    }

    private void chooseHistoryFilter() {
        if (page == Page.HOME) {
            historyAsset = null;
            historyOpenedFromDashboard = true;
        }
        assetSearch = "";
        assetListOffset = 0;
        go(Page.HISTORY_ASSET);
    }

    private void addMovement(LinearLayout entries, FuelStore.Movement movement, int top) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        LinearLayout details = column();
        String name = movement.asset == null ? movement.kind : movement.kind + " · " + movement.asset;
        details.addView(label(movement.slip(), 17, true, COUNTER_INK));
        add(details, label(name + "  ·  " + formatTime(movement.recordedAt),
                13, false, MUTED), 3);
        if (historyAsset != null) {
            FuelStore.Storage source = store.storage(movement.storageId);
            String location = source == null ? movement.station : source.site + " / " + source.name;
            if (location != null && !location.isEmpty()) add(details, label(location, 13, false, MUTED), 3);
        }
        if (movement.syncError != null) add(details, label("Needs review", 13, true, MUTED), 3);
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        TextView quantity = label(FuelStore.litres(Math.abs(movement.volume)) + "  ›", 18, true, HOME_GREEN);
        quantity.setPadding(dp(8), 0, 0, 0);
        row.addView(quantity);
        decorateCard(row, name + ", " + movement.slip() + ", " + FuelStore.litres(Math.abs(movement.volume)),
                () -> {
                    historySlipId = movement.id;
                    go(Page.SLIP);
                }, COUNTER_WHITE, 12);
        add(entries, row, top);
    }

    private void showSlip() {
        FuelStore.Movement movement = store.movement(historySlipId);
        String returnLabel = historyAsset == null ? "Back to Past slips" : "Back to asset history";
        if (movement == null) {
            add(form, label("This slip is unavailable on the tablet.", 18, false, MUTED), 0);
            add(form, button(returnLabel, false, this::back), 12);
            return;
        }
        FuelStore.Storage source = store.storage(movement.storageId);
        String location = source == null ? movement.station : source.site + " / " + source.name;
        LinearLayout details = counterPanel(COUNTER_WHITE);
        String title = FuelStore.ISSUE.equals(movement.kind) ? "FUEL ISSUE SLIP"
                : FuelStore.RECEIPT.equals(movement.kind) ? "RECEIVING NOTE" : movement.kind;
        add(details, label(title, 16, true, COUNTER_INK), 0);
        add(details, label(FuelStore.litres(Math.abs(movement.volume)), 42, true, HOME_GREEN), 4);
        add(details, label("Slip " + movement.slip(), 19, true, COUNTER_INK), 6);
        add(details, label(formatTime(movement.recordedAt), 15, false, COUNTER_DIM), 4);
        if (movement.asset != null) {
            add(details, label(movement.asset + (movement.ownership == null ? "" : " · " + movement.ownership),
                    17, true, COUNTER_INK), 12);
        }
        if (location != null && !location.isEmpty()) add(details, label(location, 15, false, COUNTER_DIM), 8);
        if (!movement.reference.isEmpty()) {
            String caption = FuelStore.OUTSIDE.equals(movement.kind) ? "Receipt number: " : "Reference: ";
            add(details, label(caption + movement.reference, 15, false, COUNTER_DIM), 8);
        }
        if (!movement.reading.isEmpty()) {
            add(details, label("Meter reading: " + movement.reading, 15, false, COUNTER_DIM), 8);
        }
        if (movement.authorised != null) {
            add(details, label("Authorised: " + FuelStore.litres(movement.authorised) + " · "
                    + OperationsActivity.formatDifference(-movement.volume - movement.authorised),
                    15, false, COUNTER_DIM), 8);
        }
        if (movement.syncError != null) {
            add(details, label("Excluded from totals · " + movement.syncError, 13, true, MUTED), 3);
        }
        if (movement.erpReference != null) {
            add(details, label("ERP " + movement.erpReference, 13, false, MUTED), 3);
        }
        LinearLayout actions = column();
        if (source != null && movement.syncError == null
                && (FuelStore.RECEIPT.equals(movement.kind) || FuelStore.ISSUE.equals(movement.kind))) {
            Button reprint = button("Reprint slip", true, () -> print(movement));
            reprint.setContentDescription("Reprint " + movement.slip());
            add(actions, reprint, 0);
            add(actions, label("Reprints use the original slip number.", 14, false, COUNTER_DIM), 6);
        }
        if (movement.attachment != null) {
            Button photo = button("Receipt photo", false, () -> viewPhoto(movement.attachment));
            add(actions, photo, 8);
        }
        add(actions, button(returnLabel, false, this::back), 12);
        form.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams paper = new LinearLayout.LayoutParams(wideCounter ? dp(320) : -1, -2);
        paper.gravity = Gravity.START;
        form.addView(details, paper);
        LinearLayout.LayoutParams controls = new LinearLayout.LayoutParams(wideCounter ? dp(360) : -1, -2);
        controls.topMargin = dp(24);
        form.addView(actions, controls);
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
