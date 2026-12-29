package app.vivy.qa.arith;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class Arithmetic extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView label = new TextView(this);
        label.setText("Arithmetic test · isolated multiplication");
        label.setGravity(android.view.Gravity.CENTER);
        setContentView(label);
    }
}
