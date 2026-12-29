package app.vivy.qa.arith;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import java.util.UUID;

public final class Multiply extends Service {
    private static native int apply(int n);

    @Override public IBinder onBind(Intent intent) {
        if (!android.os.Process.isIsolated()) return null;
        System.loadLibrary("multiply");
        return new Messenger(new Handler(Looper.getMainLooper(), msg -> {
            if (msg.what != 1 || msg.replyTo == null) return true;
            try {
                Bundle data = msg.getData();
                String nonce = data.getString("nonce");
                if (!UUID.fromString(nonce).toString().equals(nonce)) return true;
                if (!"multiply".equals(data.getString("entry"))) return true;
                int input = Integer.parseInt(data.getString("stdin"));
                if (input < -1000000 || input > 1000000) return true;
                int value = apply(input);
                android.util.Log.i("ArithmeticFixture", "isolated=true result=" + value);
                Bundle result = new Bundle();
                result.putString("nonce", nonce);
                result.putString("status", "ok");
                result.putString("output", Integer.toString(value));
                Message reply = Message.obtain(null, 1);
                reply.setData(result);
                msg.replyTo.send(reply);
            } catch (RuntimeException | RemoteException ignored) { }
            return true;
        })).getBinder();
    }
}
