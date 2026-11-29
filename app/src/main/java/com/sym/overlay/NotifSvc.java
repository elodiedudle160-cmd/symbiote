package com.sym.overlay;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;
import java.util.ArrayDeque;

public class NotifSvc extends NotificationListenerService {
    private static final int MAX = 80;
    private static final ArrayDeque<JSONObject> Q = new ArrayDeque<JSONObject>();

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        push(sbn);
    }

    private static synchronized void push(StatusBarNotification sbn) {
        try {
            Notification n = sbn.getNotification();
            Bundle e = n == null ? null : n.extras;
            JSONObject o = new JSONObject();
            o.put("pkg", sbn.getPackageName());
            o.put("t", sbn.getPostTime());
            o.put("title", cs(e, Notification.EXTRA_TITLE));
            o.put("text", cs(e, Notification.EXTRA_TEXT));
            o.put("big", cs(e, Notification.EXTRA_BIG_TEXT));
            o.put("sub", cs(e, Notification.EXTRA_SUB_TEXT));
            o.put("cat", n == null || n.category == null ? "" : n.category);
            Q.addFirst(o);
            while (Q.size() > MAX) Q.removeLast();
        } catch (Throwable ignored) {}
    }

    private static String cs(Bundle e, String k) {
        if (e == null) return "";
        CharSequence c = e.getCharSequence(k);
        return c == null ? "" : c.toString();
    }

    public static synchronized String dumpJson() {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (JSONObject o : Q) {
            if (!first) sb.append(',');
            sb.append(o.toString());
            first = false;
        }
        return sb.append(']').toString();
    }
}
