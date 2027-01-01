package com.botcore.vox.searchtest;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** Capture what actually crossed the app boundary. Never open or fetch the URL. */
public final class SearchReceiver extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent delivery = getIntent();
        if (Intent.ACTION_VIEW.equals(delivery.getAction()) && delivery.hasCategory(Intent.CATEGORY_BROWSABLE)) {
            Log.i("VOX_TEST_SEARCH", delivery.getDataString());
        }
        finish();
    }
}
