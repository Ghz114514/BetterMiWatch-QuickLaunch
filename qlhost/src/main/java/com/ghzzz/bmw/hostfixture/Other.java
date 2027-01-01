package com.ghzzz.bmw.hostfixture;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.util.Log;
import com.ghzzz.bmw.ql.nativeprefs.QuickWire;

/** Same UID, package, signer, version and permission as Home, but not the allowed Activity. */
public final class Other extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i = QuickWire.request(Home.Q, new ResultReceiver(null), null, null);
        startActivityForResult(i,Home.REJECT,ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code,result,data);
        if (code != Home.REJECT || result != RESULT_CANCELED || data != null) throw new AssertionError();
        Log.i(Home.TAG,"PASS rejected same UID, wrong Activity");
        finish();
    }
}
