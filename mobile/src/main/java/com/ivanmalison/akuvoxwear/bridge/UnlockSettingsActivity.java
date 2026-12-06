package com.ivanmalison.akuvoxwear.bridge;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Built in code because the injected bridge carries no resources into SmartPlus. */
public final class UnlockSettingsActivity extends Activity {
    private static final int ID_PIN_BY_DEFAULT = 1001;
    private static final int ID_PIN_TITLE = 1002;
    private static final int ID_PIN_INTERVAL = 1003;

    private Switch pinByDefault;
    private EditText pinTitle;
    private EditText pinInterval;
    private Button testPinButton;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UnlockSettings settings = UnlockSettings.load(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        layout.setPadding(padding, padding, padding, padding);

        TextView heading = new TextView(this);
        heading.setText("Unlock settings");
        heading.setTextAppearance(android.R.style.TextAppearance_Material_Headline);
        layout.addView(heading);

        pinByDefault = new Switch(this);
        pinByDefault.setId(ID_PIN_BY_DEFAULT);
        pinByDefault.setText("Pin a Mova reminder by default");
        pinByDefault.setChecked(settings.pinByDefault());
        pinByDefault.setPadding(0, dp(16), 0, dp(4));
        layout.addView(pinByDefault);
        layout.addView(note("Plain Unlock on the watch, tile, complication, and phone shortcut follows this. "
                + "+ Pin and No pin always do what they say."));

        layout.addView(label("Reminder title"));
        pinTitle = new EditText(this);
        pinTitle.setId(ID_PIN_TITLE);
        pinTitle.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        pinTitle.setSingleLine(true);
        pinTitle.setText(settings.pinTitle());
        layout.addView(pinTitle);

        layout.addView(label("Alert after and then every (minutes)"));
        pinInterval = new EditText(this);
        pinInterval.setId(ID_PIN_INTERVAL);
        pinInterval.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinInterval.setText(Integer.toString(settings.pinIntervalMinutes()));
        layout.addView(pinInterval);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = dp(20);

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(view -> save());
        actions.addView(save);

        testPinButton = new Button(this);
        testPinButton.setText("Test reminder");
        testPinButton.setOnClickListener(view -> testPin());
        LinearLayout.LayoutParams testParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        testParams.leftMargin = dp(12);
        actions.addView(testPinButton, testParams);
        layout.addView(actions, actionsParams);

        statusText = note(DoorUnlocker.isMovaAvailable(this)
                ? "Mova is reachable. Test reminder pins without opening the door."
                : "Mova reminder provider is not reachable. Install or update Mova 7.9.0+.");
        statusText.setPadding(0, dp(12), 0, 0);
        layout.addView(statusText);

        ScrollView scroll = new ScrollView(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.setOnApplyWindowInsetsListener((view, windowInsets) -> {
                Insets insets = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            scroll.setFitsSystemWindows(true);
        }
        scroll.addView(layout);
        setContentView(scroll);
    }

    private UnlockSettings readValidatedSettings() {
        String title = pinTitle.getText().toString().trim();
        if (title.isEmpty()) {
            pinTitle.setError("Enter a title");
            return null;
        }
        pinTitle.setError(null);
        int minutes;
        try {
            minutes = Integer.parseInt(pinInterval.getText().toString().trim());
        } catch (NumberFormatException exception) {
            minutes = 0;
        }
        if (minutes < 1) {
            pinInterval.setError("Enter at least 1 minute");
            return null;
        }
        pinInterval.setError(null);
        return new UnlockSettings(pinByDefault.isChecked(), title, minutes);
    }

    private void save() {
        UnlockSettings updated = readValidatedSettings();
        if (updated == null) {
            return;
        }
        updated.save(this);
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void testPin() {
        UnlockSettings current = readValidatedSettings();
        if (current == null) {
            return;
        }
        testPinButton.setEnabled(false);
        statusText.setText("Asking Mova to pin…");
        DoorUnlocker.testPin(this, current, (success, pin, message) -> runOnUiThread(() -> {
            testPinButton.setEnabled(true);
            statusText.setText(message);
            Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
        }));
    }

    private TextView label(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextAppearance(android.R.style.TextAppearance_Material_Subhead);
        label.setPadding(0, dp(20), 0, 0);
        return label;
    }

    private TextView note(String text) {
        TextView note = new TextView(this);
        note.setText(text);
        note.setTextAppearance(android.R.style.TextAppearance_Material_Caption);
        return note;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
