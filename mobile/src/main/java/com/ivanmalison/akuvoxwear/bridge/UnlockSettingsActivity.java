package com.ivanmalison.akuvoxwear.bridge;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Built in code because the injected bridge carries no resources into SmartPlus. */
public final class UnlockSettingsActivity extends Activity {
    private Switch pinByDefault;
    private EditText pinTitle;
    private EditText pinInterval;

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
        pinByDefault.setText("Pin a Mova reminder by default");
        pinByDefault.setChecked(settings.pinByDefault());
        pinByDefault.setPadding(0, dp(16), 0, dp(4));
        layout.addView(pinByDefault);
        layout.addView(note("Plain Unlock on the watch, tile, complication, and phone shortcut follows this. "
                + "+ Pin and No pin always do what they say."));

        layout.addView(label("Reminder title"));
        pinTitle = new EditText(this);
        pinTitle.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        pinTitle.setSingleLine(true);
        pinTitle.setText(settings.pinTitle());
        layout.addView(pinTitle);

        layout.addView(label("Alert after and then every (minutes)"));
        pinInterval = new EditText(this);
        pinInterval.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinInterval.setText(Integer.toString(settings.pinIntervalMinutes()));
        layout.addView(pinInterval);

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(view -> save());
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        saveParams.topMargin = dp(20);
        layout.addView(save, saveParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(layout);
        setContentView(scroll);
    }

    private void save() {
        String title = pinTitle.getText().toString().trim();
        if (title.isEmpty()) {
            pinTitle.setError("Enter a title");
            return;
        }
        int minutes;
        try {
            minutes = Integer.parseInt(pinInterval.getText().toString().trim());
        } catch (NumberFormatException exception) {
            minutes = 0;
        }
        if (minutes < 1) {
            pinInterval.setError("Enter at least 1 minute");
            return;
        }
        new UnlockSettings(pinByDefault.isChecked(), title, minutes).save(this);
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        finish();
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
