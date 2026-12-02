package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public class AdminActivity extends FuelActivity {
    private static final String SERVER = "server";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(SURFACE);
        LinearLayout root = column();
        root.setFocusableInTouchMode(true);
        scroll.addView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, window) -> {
            Insets insets = window.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(insets.left + dp(18), insets.top + dp(24), insets.right + dp(18), insets.bottom + dp(18));
            return window;
        });

        LinearLayout card = panel();
        add(root, card, 0);
        add(card, sectionBanner("Admin dashboard", "Fuel movements across your sites"), 0);
        add(card, label("View fuel movements by vehicle or machine, site stock, and items awaiting ERP review.",
                16, false, MUTED), 6);
        add(card, button("Open dashboard", true, this::openDashboard), 18);
        add(card, button("Set dashboard address", false, this::configure), 8);
        add(card, label("Sign in with the office credentials when the dashboard opens.", 14, false, MUTED), 12);

        LinearLayout tablet = panel();
        add(root, tablet, 14);
        tablet.addView(label("Setting up a staff tablet?", 19, true, INK));
        add(tablet, button("Open staff tablet workspace", false, () -> {
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.STAFF_WORKSPACE, true));
            finish();
        }), 10);
        setContentView(scroll);
        ViewCompat.requestApplyInsets(root);
    }

    @Override
    boolean usesSharedTabletLedger() {
        return false;
    }

    private SharedPreferences settings() {
        return getSharedPreferences("fuel_admin_dashboard", MODE_PRIVATE);
    }

    private String address() {
        return settings().getString(SERVER, FuelSync.settings(this).getString(SERVER, ""));
    }

    private void openDashboard() {
        String address = address();
        if (address.isEmpty()) {
            configure();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address + "/")));
        } catch (ActivityNotFoundException error) {
            notifyUser("Open the dashboard address in a browser.");
        }
    }

    private void configure() {
        LinearLayout inputs = column();
        inputs.setPadding(dp(20), 0, dp(20), dp(12));
        EditText server = field(inputs, "Shared server address", "https://fuel.example.com", false, 200);
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(address());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Admin dashboard address")
                .setView(inputs).setNegativeButton("Cancel", null).setPositiveButton("Save & Open", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String address;
            try {
                address = FuelSync.normaliseUrl(value(server));
            } catch (IllegalArgumentException error) {
                server.setError(error.getMessage());
                return;
            }
            settings().edit().putString(SERVER, address).apply();
            dialog.dismiss();
            openDashboard();
        }));
        dialog.show();
    }
}
