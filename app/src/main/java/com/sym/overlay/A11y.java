package com.sym.overlay;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

public class A11y extends AccessibilityService {
    public static A11y I;
    public static volatile String LAST = "{\"ok\":true,\"nodes\":[]}";
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private long lastBuild = 0;

    private void refresh() {
        try { LAST = "{\"ok\":true,\"nodes\":" + dump().toString() + "}"; } catch (Throwable ignored) {}
    }


    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        I = this;
        h.postDelayed(new Runnable() {
            @Override public void run() { refresh(); h.postDelayed(this, 2000); }
        }, 600);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        long now = System.currentTimeMillis();
        if (now - lastBuild < 400) return;
        lastBuild = now;
        h.post(new Runnable() { @Override public void run() { refresh(); } });
    }
    @Override public void onInterrupt() {}
    @Override public void onDestroy() { I = null; super.onDestroy(); }

    public JSONArray dump() {
        JSONArray arr = new JSONArray();
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) walk(root, arr, 0);
        } catch (Throwable ignored) {}
        return arr;
    }

    private void walk(AccessibilityNodeInfo n, JSONArray arr, int d) {
        if (n == null || d > 16) return;
        try {
            CharSequence t = n.getText();
            CharSequence dc = n.getContentDescription();
            String label = (t != null && t.length() > 0) ? t.toString() : (dc != null ? dc.toString() : "");
            if (label.length() > 0) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                JSONObject o = new JSONObject();
                o.put("t", label);
                o.put("x", r.centerX());
                o.put("y", r.centerY());
                arr.put(o);
            }
            int c = n.getChildCount();
            for (int i = 0; i < c; i++) walk(n.getChild(i), arr, d + 1);
        } catch (Throwable ignored) {}
    }

    public boolean drag(int x1, int y1, int x2, int y2, int ms) {
        try {
            Path p = new Path();
            p.moveTo(x1, y1);
            p.lineTo(x2, y2);
            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, Math.max(150, ms));
            return dispatchGesture(new GestureDescription.Builder().addStroke(s).build(), null, null);
        } catch (Throwable e) { return false; }
    }

    public boolean tap(int x, int y) {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, 50);
            return dispatchGesture(new GestureDescription.Builder().addStroke(s).build(), null, null);
        } catch (Throwable e) { return false; }
    }
}
