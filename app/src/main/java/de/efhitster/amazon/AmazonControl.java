package de.efhitster.amazon;

import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

/** Steuert Amazon Music über dessen MediaSession, ohne die App in den Vordergrund zu holen. */
final class AmazonControl {
    static final String PKG = "com.amazon.mp3";

    private final Context ctx;
    private final ComponentName listener;

    AmazonControl(Context c) {
        ctx = c.getApplicationContext();
        listener = new ComponentName(ctx, MediaAccessService.class);
    }

    boolean hasAccess() {
        String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        if (s == null) return false;
        for (String part : s.split(":")) {
            if (listener.equals(ComponentName.unflattenFromString(part))) return true;
        }
        return false;
    }

    String version() {
        try {
            PackageInfo p = ctx.getPackageManager().getPackageInfo(PKG, 0);
            return p.versionName == null ? "?" : p.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private MediaController controller() {
        if (!hasAccess()) return null;
        try {
            MediaSessionManager m = ctx.getSystemService(MediaSessionManager.class);
            for (MediaController c : m.getActiveSessions(listener)) {
                if (PKG.equals(c.getPackageName())) return c;
            }
        } catch (SecurityException e) {
            return null;
        }
        return null;
    }

    boolean playSearch(String title, String artist) {
        MediaController c = controller();
        if (c == null) return false;
        String q = (title + " " + artist).trim();
        Bundle x = new Bundle();
        x.putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio");
        x.putString(MediaStore.EXTRA_MEDIA_TITLE, title);
        x.putString(MediaStore.EXTRA_MEDIA_ARTIST, artist);
        x.putString(SearchManager.QUERY, q);
        c.getTransportControls().playFromSearch(q, x);
        return true;
    }

    boolean seek(long ms) {
        MediaController c = controller();
        if (c == null) return false;
        c.getTransportControls().seekTo(Math.max(0, ms));
        return true;
    }

    boolean pause() {
        MediaController c = controller();
        if (c == null) return false;
        c.getTransportControls().pause();
        return true;
    }

    boolean resume() {
        MediaController c = controller();
        if (c == null) return false;
        c.getTransportControls().play();
        return true;
    }

    /** installed, access, session, playing, state, pos, dur, title, artist, actions */
    JSONObject state() {
        JSONObject o = new JSONObject();
        try {
            String v = version();
            o.put("installed", !v.isEmpty());
            o.put("version", v);
            o.put("access", hasAccess());
            MediaController c = controller();
            o.put("session", c != null);
            if (c == null) return o;
            PlaybackState s = c.getPlaybackState();
            if (s != null) {
                boolean playing = s.getState() == PlaybackState.STATE_PLAYING;
                long pos = s.getPosition();
                if (playing && s.getLastPositionUpdateTime() > 0) {
                    pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
                }
                o.put("state", s.getState());
                o.put("playing", playing);
                o.put("pos", pos);
                o.put("actions", s.getActions());
                if (s.getErrorMessage() != null) o.put("error", s.getErrorMessage().toString());
            }
            MediaMetadata m = c.getMetadata();
            if (m != null) {
                o.put("title", text(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
                o.put("artist", text(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
                o.put("dur", Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION)));
            }
        } catch (JSONException e) {
            // Unvollständiger Status ist unkritisch, die Oberfläche fragt gleich erneut.
        }
        return o;
    }

    private static String text(MediaMetadata m, String a, String b) {
        CharSequence s = m.getText(a);
        if (s == null || s.length() == 0) s = m.getText(b);
        return s == null ? "" : s.toString();
    }
}
