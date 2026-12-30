package dev.synthetic.pastecheck;
import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import android.text.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

// Isolated emulator only. Never obtain a clip directly. The user pastes into an empty editor.
public final class Paste extends Activity {
    public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        TextView result = new TextView(this);
        EditText input = new EditText(this);
        input.setShowSoftInputOnFocus(false);
        input.setSaveEnabled(false);
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void afterTextChanged(Editable s) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.toString().getBytes(StandardCharsets.UTF_8));
                    StringBuilder text = new StringBuilder("Landed ");
                    for (byte v : digest) text.append(String.format("%02x", v & 255));
                    result.setText(text);
                } catch (Exception error) { throw new AssertionError(error); }
            }
        });
        layout.addView(result);
        layout.addView(input);
        setContentView(layout);
        input.requestFocus();
    }
}
