package com.ghzzz.bmw.ql.nativeprefs;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;

/** Fixed, versioned vocabulary. Never carry a component, target, URI or arbitrary preference. */
public final class QuickWire {
    private QuickWire() {}
    public static final String APP = "com.ghzzz.bmw.ql";
    public static final String REVIEW = APP + ".QuickReviewActivity";
    public static final String ACTION = APP + ".REVIEW_SWITCHES_V1";
    public static final String ROOT = APP + ".entry.v1";
    public static final String SHOW = "show";
    public static final String OP = "op", EXPECTED = "expected", REV = "revision", REPLY = "reply";

    public enum Toggle {
        ENABLED("enabled", "启用快启", "关闭后进设置"),
        REVERSED("reversed", "反向表冠", "仅影响快启"),
        HAPTICS("haptics", "刻度振动", "跟随系统");

        public final String id, title, description;
        Toggle(String key, String label, String note) { id = key; title = label; description = note; }
        public String key() { return ROOT + "." + id; }
    }

    /** The only state sent back after consent, in addition to a compare-and-set revision. */
    public static final class State {
        public final long revision;
        public final boolean enabled, reversed, haptics;
        public State(long revision, boolean enabled, boolean reversed, boolean haptics) {
            if (revision < 0) throw new IllegalArgumentException();
            this.revision = revision; this.enabled = enabled; this.reversed = reversed; this.haptics = haptics;
        }
        public boolean value(Toggle id) {
            switch (id) {
                case ENABLED: return enabled;
                case REVERSED: return reversed;
                case HAPTICS: return haptics;
                default: throw new AssertionError();
            }
        }
        public Bundle encode() {
            Bundle b = new Bundle();
            b.putLong(REV, revision);
            for (Toggle t : Toggle.values()) b.putBoolean(t.id, value(t));
            return b;
        }
        @SuppressWarnings("deprecation") // Validate actual boxed types, never a default on type mismatch.
        public static State decode(Bundle b) {
            if (b == null || b.size() != 4 || !(b.get(REV) instanceof Long)) return null;
            for (Toggle t : Toggle.values()) if (!(b.get(t.id) instanceof Boolean)) return null;
            long revision = b.getLong(REV);
            return revision < 0 ? null : new State(revision, b.getBoolean(Toggle.ENABLED.id),
                    b.getBoolean(Toggle.REVERSED.id), b.getBoolean(Toggle.HAPTICS.id));
        }
    }

    public static Intent request(String app, ResultReceiver receiver, Toggle toggle, State displayed) {
        Intent request = new Intent(ACTION).setClassName(app, REVIEW)
                .putExtra(OP, toggle == null ? SHOW : toggle.id).putExtra(REPLY, receiver);
        if (toggle != null) {
            request.putExtra(EXPECTED, displayed.value(toggle)).putExtra(REV, displayed.revision);
        }
        return request;
    }

    public static final class Request {
        public final Toggle toggle; // null is read consent, never a write.
        public final long revision;
        public final boolean expected;
        public final ResultReceiver reply;
        private Request(Toggle toggle, long revision, boolean expected, ResultReceiver reply) {
            this.toggle = toggle; this.revision = revision; this.expected = expected; this.reply = reply;
        }
    }

    @SuppressWarnings("deprecation")
    public static Request parse(Intent intent, String app) {
        try {
            if (intent == null || !ACTION.equals(intent.getAction())
                    || !new ComponentName(app, REVIEW).equals(intent.getComponent())
                    || intent.getData() != null || intent.getType() != null || intent.getIdentifier() != null
                    || intent.getSelector() != null || intent.getClipData() != null || intent.getCategories() != null
                    || intent.getPackage() != null || intent.getSourceBounds() != null
                    || (intent.getFlags() & ~Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS) != 0) return null;
            Bundle b = intent.getExtras();
            if (b == null || b.hasFileDescriptors() || !(b.get(OP) instanceof String)) return null;
            Object sink = b.get(REPLY);
            if (sink == null || sink.getClass() != ResultReceiver.class) return null;
            ResultReceiver receiver = (ResultReceiver) sink;
            String op = b.getString(OP);
            if (SHOW.equals(op)) return b.size() == 2 ? new Request(null, -1L, false, receiver) : null;
            if (b.size() != 4 || !(b.get(EXPECTED) instanceof Boolean)
                    || !(b.get(REV) instanceof Long) || b.getLong(REV) < 0) return null;
            for (Toggle t : Toggle.values())
                if (t.id.equals(op)) return new Request(t, b.getLong(REV), b.getBoolean(EXPECTED), receiver);
        } catch (RuntimeException invalid) { /* Unparcelable or malformed field. */ }
        return null;
    }
}
