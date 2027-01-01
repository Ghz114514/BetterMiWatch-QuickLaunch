package com.ghzzz.bmw.hostfixture;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.util.Log;
import com.ghzzz.bmw.ql.nativeprefs.AttachGuard;
import com.ghzzz.bmw.ql.nativeprefs.HomeRows;
import com.ghzzz.bmw.ql.nativeprefs.QuickWire;
import java.util.HashSet;
import java.util.Set;

/** testOnly. Quick Launch native row binder with a platform PreferenceScreen. */
@SuppressWarnings("deprecation")
public final class Home extends PreferenceActivity {
    static final String TAG = "QuickHostTest";
    static final String Q = "com.ghzzz.bmw.ql.lab";
    static final String PERMISSION = Q + ".permission.REVIEW_TEST";
    static final int REJECT = 310;
    private static final int LAB_CODE = 13;
    private static final String LAB_VERSION = "0.3.9";
    private static final String NAME = Home.class.getName();
    private String mode;
    private boolean fault;
    private int attached;
    private Screen fragment;

    public final class Screen {
        public Activity getActivity() { return Home.this; }
        public PreferenceScreen getPreferenceScreen() { return Home.this.getPreferenceScreen(); }
        public final void onCreatePreferences(Bundle savedState, String key) {}
    }

    public static final class TestSwitch extends SwitchPreference {
        public TestSwitch(Context c) { super(c); }
        @Override protected void onAttachedToHierarchy(android.preference.PreferenceManager pm) {
            super.onAttachedToHierarchy(pm);
            Home host = (Home) getContext();
            if (host.is("throw") && !host.fault && ++host.attached == 2) {
                host.fault = true;
                throw new IllegalStateException("test interruption on second switch");
            }
        }
    }

    private boolean is(String value) { return value.equals(mode); }
    private HomeRows.Profile profile(String pkg, long version, String name, String permission,
                                     String activity, String normal, String toggle) {
        return new HomeRows.Profile(activity, pkg, version, name, permission, Preference.class.getName(),
                normal, toggle, a -> a == Home.this && !is("reject"));
    }

    private boolean quick() {
        return HomeRows.attach(fragment, profile(Q, LAB_CODE, expectedLab(), PERMISSION, NAME,
                Preference.class.getName(), TestSwitch.class.getName()));
    }

    private String expectedLab() {
        return LAB_VERSION + (is("aLab") ? "-a-lab" : "-q-lab");
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private Preference reserved;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "quickOnly";
        PreferenceScreen s = getPreferenceManager().createPreferenceScreen(this);
        setPreferenceScreen(s);
        getListView().setPadding(32, 72, 32, 86);
        getListView().setClipToPadding(false);
        fragment = new Screen();
        String pkg = getPackageName();
        AttachGuard guard = new AttachGuard();
        int[] calls = {0};
        AttachGuard.After bind = method -> calls[0]++;
        ClassLoader loader = getClassLoader();
        String type = Screen.class.getName();
        require(!guard.install(pkg, pkg, pkg, false, loader, type, bind), "secondary application");
        require(!guard.install(pkg, pkg, pkg+":other", true, loader, type, bind), "secondary process");
        require(!guard.install(pkg, "other", pkg, true, loader, type, bind), "other package");
        require(!guard.install(pkg, pkg, pkg, true, loader, "bad.Missing", bind), "wrong fragment");
        require(!guard.install(pkg, pkg, pkg, true, loader, type, m -> { throw new LinkageError(); }), "failure");
        require(guard.install(pkg, pkg, pkg, true, loader, type, bind), "retry");
        require(!guard.install(pkg, pkg, pkg, true, loader, type, bind) && calls[0] == 1, "duplicate");
        String row = Preference.class.getName(), toggle = TestSwitch.class.getName();
        require(!HomeRows.attach(fragment, profile(Q,LAB_CODE,expectedLab(),PERMISSION,"missing.Home",row,toggle)), "wrong page");
        require(!HomeRows.attach(fragment, profile(Q,LAB_CODE,expectedLab(),PERMISSION,NAME,"missing.Row",toggle)), "wrong widget");
        require(!HomeRows.attach(fragment, profile(Q,LAB_CODE-1,expectedLab(),PERMISSION,NAME,row,toggle)), "wrong code");
        String other = LAB_VERSION + (is("aLab") ? "-q-lab" : "-a-lab");
        require(!HomeRows.attach(fragment, profile(Q,LAB_CODE,other,PERMISSION,NAME,row,toggle)), "wrong flavor");
        require(!HomeRows.attach(fragment, profile(Q,LAB_CODE,expectedLab(),"test.unavailable",NAME,row,toggle)), "permission");
        require(!HomeRows.attach(fragment, profile(QuickWire.APP,LAB_CODE,LAB_VERSION+"-q-lsposed",PERMISSION,NAME,row,toggle)), "production gate");
        require(s.getPreferenceCount() == 0, "silent failure");
        if (is("collision")) {
            reserved = new Preference(this);
            reserved.setKey(QuickWire.Toggle.REVERSED.key());
            reserved.setTitle("保留原有项目");
            reserved.setPersistent(false);
            s.addPreference(reserved);
        }
        boolean wantQuick = !is("collision") && !is("reject");
        require(quick() == wantQuick, "quick attach");
        if (wantQuick) require(!quick(), "duplicated quick");
        require(s.getPreferenceCount() == (wantQuick ? 1 : 0) + (reserved == null ? 0 : 1), "initial count");
        Log.i(TAG,"PASS scope, retry, duplicate, class, version, permission and order " + mode);
        if (mode.startsWith("bad")) {
            Intent i = QuickWire.request(Q, new ResultReceiver(null), QuickWire.Toggle.ENABLED,
                    new QuickWire.State(0,true,false,true));
            switch(mode) {
                case "badKey": i.putExtra(QuickWire.OP,"preferred"); break;
                case "badType": i.putExtra(QuickWire.EXPECTED,1); break;
                case "badRevision": i.putExtra(QuickWire.REV,0); break;
                case "badExtra": i.putExtra("component","invalid"); break;
                case "badRead": i.putExtra(QuickWire.OP,QuickWire.SHOW); break;
                case "badAction": i.setAction("invalid"); break;
                case "badReply": i.removeExtra(QuickWire.REPLY); break;
                case "badIdentity": break;
                default: throw new AssertionError(mode);
            }
            startActivityForResult(i,REJECT,ActivityOptions.makeBasic()
                    .setShareIdentityEnabled(!is("badIdentity")).toBundle());
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code,result,data);
        require(result == RESULT_CANCELED && data == null,"unexpected result");
        if (code == REJECT) Log.i(TAG, "PASS rejected " + mode);
        else Log.i(TAG,"PASS empty activity result " + code);
    }

    @Override protected void onResume() {
        super.onResume();
        getListView().postDelayed(this::inspect, 380); // One sample per navigation, never an idle loop.
    }

    private void inspect() {
        if (isFinishing() || isDestroyed()) return;
        PreferenceScreen s = getPreferenceScreen();
        Set<String> seen = new HashSet<>();
        int q = 0;
        StringBuilder rows = new StringBuilder();
        for (int i=0; i<s.getPreferenceCount(); i++) {
            Preference p = s.getPreference(i);
            String key = p.getKey();
            require(!p.isPersistent() && seen.add(key), "persistence or duplicates");
            require(!getPreferenceManager().getSharedPreferences().contains(key), "host storage write");
            if (p != reserved) {
                if (key.startsWith(QuickWire.ROOT)) q++;
                else throw new AssertionError("unknown row");
            }
            rows.append(" ").append(key).append("=").append(p instanceof SwitchPreference
                    ? ((SwitchPreference)p).isChecked() ? "on" : "off" : "entry");
        }
        require(reserved == null || s.findPreference(reserved.getKey()) == reserved, "overwritten foreign row");
        require(q==0 || q==1 || q==4, "partial rows");
        Log.i(TAG,"SCREEN " + mode + " Q=" + q + rows);
    }
}
