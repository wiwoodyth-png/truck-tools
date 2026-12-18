package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;

/**
 * A blank screen that goes straight to the back and stays there. Android only asks BackVeto
 * about finishing Car Link when some other activity exists in the same group of screens; this is
 * that other activity. It is never shown, is not in the recent apps list, and uses no memory to
 * speak of.
 */
public class AnchorActivity extends Activity {
    static volatile boolean alive;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        alive = true;
        moveTaskToBack(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        moveTaskToBack(true);   // if anything ever brings it forward, step back again
    }

    @Override
    protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }
}
