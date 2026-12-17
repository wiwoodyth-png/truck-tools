package com.syu.carlink;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/** Stand-in for the seller's Car Link: like the real one, Back finishes it and onDestroy "ends CarPlay". */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView t = new TextView(this);
        t.setText("Fake Car Link");
        setContentView(t);
        Log.i("FakeCarLink", "onCreate");
    }
    @Override protected void onPause() { super.onPause(); Log.i("FakeCarLink", "onPause (session kept)"); }
    @Override protected void onDestroy() { super.onDestroy(); Log.i("FakeCarLink", "onDestroy: CARPLAY SESSION ENDED"); }
}
