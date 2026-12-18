package com.linepaste.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared queue storage for the main activity, the keyboard service, the floating window
 * and the auto-send engine. Only local device storage is used.
 */
final class QueueStore {
    private static final String PREFS = "linepaste_queue";
    private static final String KEY_SOURCE = "source";
    private static final String KEY_INDEX = "index";

    private QueueStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Splits text into lines like the desktop tool: CRLF / LF / CR, blank lines skipped, spaces kept. */
    static String[] split(String text) {
        if (text == null) return new String[0];
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        List<String> result = new ArrayList<>();
        for (String line : normalized.split("\n", -1)) {
            if (line.trim().length() > 0) result.add(line);
        }
        return result.toArray(new String[0]);
    }

    static String getSource(Context c) {
        return prefs(c).getString(KEY_SOURCE, "");
    }

    static String[] lines(Context c) {
        return split(getSource(c));
    }

    static int count(Context c) {
        return lines(c).length;
    }

    static int index(Context c) {
        int n = count(c);
        int i = prefs(c).getInt(KEY_INDEX, 0);
        if (i < 0) i = 0;
        if (i > n) i = n;
        return i;
    }

    /** Saves new source text and resets progress to the first line. */
    static void saveSource(Context c, String text) {
        prefs(c).edit()
                .putString(KEY_SOURCE, text == null ? "" : text)
                .putInt(KEY_INDEX, 0)
                .apply();
    }

    static void setIndex(Context c, int i) {
        int n = count(c);
        if (i < 0) i = 0;
        if (i > n) i = n;
        prefs(c).edit().putInt(KEY_INDEX, i).apply();
    }

    static void advance(Context c) {
        setIndex(c, index(c) + 1);
    }

    static void reset(Context c) {
        setIndex(c, 0);
    }

    static String current(Context c) {
        String[] l = lines(c);
        int i = index(c);
        return i >= 0 && i < l.length ? l[i] : null;
    }

    static boolean finished(Context c) {
        int n = count(c);
        return n > 0 && index(c) >= n;
    }

    // ---- auto-send settings (same local prefs file) ----
    static int getInt(Context c, String key, int def) {
        return prefs(c).getInt(key, def);
    }

    static void setInt(Context c, String key, int value) {
        prefs(c).edit().putInt(key, value).apply();
    }
}