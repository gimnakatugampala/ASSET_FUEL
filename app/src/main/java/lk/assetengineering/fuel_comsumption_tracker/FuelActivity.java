package lk.assetengineering.fuel_comsumption_tracker;

import androidx.activity.ComponentActivity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

abstract class FuelActivity extends ComponentActivity {
    static final int INK = 0xff142825;
    static final int MUTED = 0xff53635e;
    static final int GREEN = 0xff14634f;
    static final int SURFACE = 0xffedf1ed;
    static final int OUTLINE = 0xffdde4dc;

    static final int TINT = 0xffe5f2e9;

    static final int COUNTER_PAPER = 0xfff4f1ea;
    static final int COUNTER_WHITE = 0xffffffff;
    static final int COUNTER_INK = 0xff1f2a27;
    static final int COUNTER_DIM = 0xff66706c;
    static final int COUNTER_DEEP = 0xff04342c;
    static final int COUNTER_MINT = 0xffe1f5ee;
    static final int COUNTER_LINE = 0xffe6e2d8;
    static final int COUNTER_GOLD = 0xffef9f27;

    private final Handler syncTimer = new Handler(Looper.getMainLooper());
    private final Runnable syncTick = new Runnable() {
        @Override
        public void run() {
            syncNow();
            syncTimer.postDelayed(this, 15_000);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (usesSharedTabletLedger()) syncTimer.post(syncTick);
    }

    @Override
    protected void onPause() {
        syncTimer.removeCallbacks(syncTick);
        super.onPause();
    }

    boolean usesSharedTabletLedger() {
        return true;
    }

    final void syncNow() {
        FuelSync.run(this, (message, changed) -> {
            if (!isFinishing() && !isDestroyed()) syncResult(message, changed);
        });
    }

    void syncResult(String message, boolean changed) {
        // The fuel desk shows connection and stock updates.
    }

    final void hideKeyboard(View view) {
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(view.getWindowToken(), 0);
        view.clearFocus();
    }

    final void viewPhoto(String uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException | SecurityException error) {
            notifyUser("The receipt photo could not be opened.");
        }
    }

    final void notifyUser(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    final EditText field(LinearLayout parent, String title, String hint, boolean numeric, int max) {
        TextView caption = label(title, 14, true, INK);
        add(parent, caption, 12);
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        caption.setLabelFor(field.getId());
        field.setSingleLine(true);
        field.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        field.setTextSize(18 * deskScale());
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        field.setMinHeight(dp(60));
        field.setBackground(shape(COUNTER_PAPER, COUNTER_LINE, 14));
        add(parent, field, 4);
        return field;
    }

    final LinearLayout sectionBanner(String title, String description) {
        LinearLayout banner = column();
        banner.setPadding(dp(22), dp(20), dp(22), dp(20));
        banner.setBackground(shape(COUNTER_DEEP, COUNTER_DEEP, 20));
        TextView brand = label("ASSET FUEL", 12, true, 0xffbdd9c8);
        brand.setLetterSpacing(0.14f);
        add(banner, brand, 0);
        TextView heading = label(title, 30, true, COUNTER_WHITE);
        ViewCompat.setAccessibilityHeading(heading, true);
        add(banner, heading, 6);
        if (!description.isEmpty()) add(banner, label(description, 16, false, 0xffd7e8db), 6);
        return banner;
    }

    final void step(LinearLayout parent, int number, String title, int top) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView badge = label(Integer.toString(number), 15, true, GREEN);
        badge.setGravity(android.view.Gravity.CENTER);
        badge.setBackground(shape(TINT, TINT, 16));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(badge, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView caption = label(title, 18, true, INK);
        ViewCompat.setAccessibilityHeading(caption, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMarginStart(dp(10));
        row.addView(caption, params);
        add(parent, row, top);
    }

    final void optionalDetails(LinearLayout parent, LinearLayout details, boolean expanded, int top) {
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        Button toggle = button(expanded ? "Hide optional details" : "Add optional details", false, () -> {});
        toggle.setOnClickListener(view -> {
            boolean show = details.getVisibility() != View.VISIBLE;
            details.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "Hide optional details" : "Add optional details");
        });
        add(parent, toggle, top);
        add(parent, details, 0);
    }

    final void pickAsset(List<FuelStore.Asset> assets, Consumer<FuelStore.Asset> select) {
        LinearLayout content = column();
        content.setPadding(dp(20), 0, dp(20), dp(12));
        content.setFocusableInTouchMode(true);
        EditText search = field(content, "Search by registration or machine ID", "Type to find an asset", false, 55);
        ListView list = new ListView(this);
        ArrayAdapter<FuelStore.Asset> adapter = new ArrayAdapter<FuelStore.Asset>(
                this, android.R.layout.simple_list_item_1, new ArrayList<>(assets)) {
            @Override
            public View getView(int position, View recycled, android.view.ViewGroup parent) {
                TextView item = (TextView) super.getView(position, recycled, parent);
                item.setMinHeight(dp(54));
                item.setTextSize(18);
                item.setTextColor(INK);
                return item;
            }
        };
        list.setAdapter(adapter);
        TextView empty = label("No matching vehicles or machines.", 16, false, MUTED);
        add(content, empty, 8);
        list.setEmptyView(empty);
        LinearLayout.LayoutParams listSize = new LinearLayout.LayoutParams(-1, dp(232));
        listSize.topMargin = dp(8);
        content.addView(list, listSize);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Choose vehicle or machine")
                .setView(content).setNegativeButton("Cancel", null).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            FuelStore.Asset item = adapter.getItem(position);
            if (item != null) select.accept(item);
            dialog.dismiss();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                String query = text.toString().trim().toLowerCase(Locale.ROOT);
                adapter.clear();
                for (FuelStore.Asset asset : assets) {
                    if (asset.label.toLowerCase(Locale.ROOT).contains(query)) adapter.add(asset);
                }
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        dialog.show();
        content.requestFocus();
    }

    final String value(EditText field) {
        return field.getText().toString().trim();
    }

    final Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(16 * deskScale());
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(primary ? COUNTER_DEEP : COUNTER_DEEP);
        button.setMinHeight(dp(52));
        button.setMinimumHeight(dp(52));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x30146351), shape(primary ? COUNTER_GOLD : COUNTER_WHITE,
                primary ? COUNTER_GOLD : COUNTER_LINE, 14), null));
        button.setStateListAnimator(null);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    final GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    final TextView label(String value, int size, boolean bold, int color) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size * deskScale());
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    final LinearLayout panel() {
        LinearLayout panel = column();
        panel.setPadding(dp(22), dp(20), dp(22), dp(20));
        panel.setBackground(shape(COUNTER_WHITE, COUNTER_LINE, 22));
        return panel;
    }

    final LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    final void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    final void addWeighted(LinearLayout parent, View child, boolean gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (gap) params.setMarginStart(dp(8));
        parent.addView(child, params);
    }

    final void fillHeight(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
        size.topMargin = dp(top);
        parent.addView(child, size);
    }

    final LinearLayout splitPane(View left, View right, boolean wide, float leftWeight, float rightWeight) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (wide) {
            row.addView(left, new LinearLayout.LayoutParams(0, -1, leftWeight));
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, -1, rightWeight);
            gap.setMarginStart(dp(18));
            row.addView(right, gap);
        } else {
            add(row, left, 0);
            add(row, right, 14);
        }
        return row;
    }

    final LinearLayout counterPanel(int fill) {
        LinearLayout result = column();
        result.setPadding(dp(24), dp(22), dp(24), dp(22));
        result.setBackground(shape(fill, fill == COUNTER_WHITE ? COUNTER_LINE : fill, 22));
        return result;
    }

    private float deskScale() {
        if (this instanceof AdminActivity) return 1f;
        return Math.max(1f, Math.min(1.5f, getResources().getConfiguration().screenWidthDp / 1024f));
    }

    final int dp(int units) {
        return Math.round(getResources().getDisplayMetrics().density * units * deskScale());
    }
}
