package lk.assetengineering.fuel_comsumption_tracker;

import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.function.Consumer;

final class FuelKeypad {
    private static final String[] KEYS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "Delete"};

    private FuelKeypad() {}

    static LinearLayout create(FuelActivity desk, Consumer<String> onKey) {
        LinearLayout pad = desk.column();
        float digitSize = desk.label("", 22, false, FuelActivity.COUNTER_INK).getTextSize();
        for (int start = 0; start < KEYS.length; start += 3) {
            LinearLayout row = new LinearLayout(desk);
            for (int i = start; i < start + 3; i++) {
                String key = KEYS[i];
                Button digit = desk.button("Delete".equals(key) ? "⌫" : key, false, () -> onKey.accept(key));
                digit.setTextSize(TypedValue.COMPLEX_UNIT_PX, digitSize);
                if ("Delete".equals(key)) digit.setContentDescription("Delete last digit");
                if (".".equals(key)) digit.setContentDescription("Decimal point");
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, desk.dp(56), 1);
                if (i != start) size.setMarginStart(desk.dp(8));
                row.addView(digit, size);
            }
            desk.add(pad, row, start == 0 ? 0 : 8);
        }
        return pad;
    }

    static String edit(String value, String key) {
        if ("Delete".equals(key)) return value.isEmpty() ? "" : value.substring(0, value.length() - 1);
        if (".".equals(key)) return value.contains(".") ? value : (value.isEmpty() ? "0." : value + ".");
        String next = "0".equals(value) ? key : value + key;
        return next.matches("[0-9]{1,7}(\\.[0-9]{0,3})?") ? next : value;
    }
}
