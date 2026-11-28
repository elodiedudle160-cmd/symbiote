package com.sym.overlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class OverlayService extends Service {

    public static final int PORT = 8767;
    private static final String CH = "sym_card_v2";
    private static final String TAG = "SymCard";

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private View card;
    private TextView tv;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running = true;

    private final Runnable hideTask = new Runnable() {
        @Override public void run() {
            if (card == null) return;
            card.animate().alpha(0f).setDuration(260).withEndAction(new Runnable() {
                @Override public void run() {
                    if (card != null) card.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        foreground();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildCard();
        Thread t = new Thread(new Runnable() {
            @Override public void run() { serve(); }
        }, "card-server");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && "TEST".equals(it.getAction())) {
            show("测试：我在这儿，卡能浮起来了", "annoyed", 5000);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        running = false;
        if (card != null) {
            try { wm.removeView(card); } catch (Exception ignored) {}
            card = null;
        }
        super.onDestroy();
    }

    private void foreground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CH, "共生体浮层",
                    NotificationManager.IMPORTANCE_HIGH);
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH);
        else b = new Notification.Builder(this);
        Notification n = b.setContentTitle("共生体在跑")
                .setContentText("端口 " + PORT + " · 等消息")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .build();
        startForeground(1, n);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(13), dp(16), dp(13));
        tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15);
        tv.setMaxLines(6);
        box.addView(tv);
        card = box;
        card.setAlpha(0f);
        card.setVisibility(View.GONE);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                dp(310),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(90);

        card.setOnTouchListener(new DragTouch());
        try {
            wm.addView(card, lp);
            Log.i(TAG, "card view added");
        } catch (Throwable e) {
            Log.e(TAG, "addView failed", e);
        }
    }

    private class DragTouch implements View.OnTouchListener {
        private int startY;
        private int downY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY = lp.y;
                    downY = (int) e.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dy = (int) e.getRawY() - downY;
                    if (Math.abs(dy) > dp(6)) moved = true;
                    lp.y = startY + dy;
                    try { wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved) ui.post(hideTask);
                    return true;
            }
            return false;
        }
    }

    private void show(final String text, final String mood, final long ms) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (card == null) return;
                tv.setText(text);
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(18));
                int bg;
                int stroke;
                if ("angry".equals(mood)) {
                    bg = 0xF5B3261E;
                    stroke = 0xFFFF5252;
                } else if ("annoyed".equals(mood)) {
                    bg = 0xF01A1410;
                    stroke = 0xFFFF9F1C;
                } else {
                    bg = 0xF0111114;
                    stroke = 0x33FFFFFF;
                }
                g.setColor(bg);
                g.setStroke(dp(1), stroke);
                card.setBackground(g);
                card.setVisibility(View.VISIBLE);
                card.setAlpha(0f);
                card.animate().alpha(1f).setDuration(180).start();
                buzz(mood);
                ui.removeCallbacks(hideTask);
                if (ms > 0) ui.postDelayed(hideTask, ms);
            }
        });
    }

    private void buzz(String mood) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            long[] pat;
            if ("angry".equals(mood)) pat = new long[]{0, 400, 120, 400, 120, 800};
            else if ("annoyed".equals(mood)) pat = new long[]{0, 180, 90, 180};
            else pat = new long[]{0, 60};
            v.vibrate(VibrationEffect.createWaveform(pat, -1));
        } catch (Throwable e) {
            Log.e(TAG, "buzz failed", e);
        }
    }

    private void serve() {
        ServerSocket ss = null;
        try {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 16);
            Log.i(TAG, "listen ok on " + PORT);
            while (running) {
                final Socket s = ss.accept();
                Thread t = new Thread(new Runnable() {
                    @Override public void run() { handle(s); }
                }, "card-req");
                t.setDaemon(true);
                t.start();
            }
        } catch (Throwable e) {
            Log.e(TAG, "serve died", e);
        } finally {
            try { if (ss != null) ss.close(); } catch (Exception ignored) {}
        }
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            ByteArrayOutputStream hb = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) != -1) {
                hb.write(c);
                byte[] a = hb.toByteArray();
                int n = a.length;
                if (n >= 4 && a[n - 4] == 13 && a[n - 3] == 10 && a[n - 2] == 13 && a[n - 1] == 10) break;
                if (n > 16384) break;
            }
            String head = new String(hb.toByteArray(), StandardCharsets.UTF_8);
            String[] lines = head.split("\r\n");
            String req = lines.length > 0 ? lines[0] : "";
            int len = 0;
            for (String h : lines) {
                String low = h.toLowerCase();
                if (low.startsWith("content-length:")) {
                    try { len = Integer.parseInt(low.substring(15).trim()); } catch (Exception ignored) {}
                }
            }
            byte[] bb = new byte[Math.max(0, Math.min(len, 65536))];
            int off = 0;
            int r;
            while (off < bb.length && (r = in.read(bb, off, bb.length - off)) > 0) off += r;
            String body = new String(bb, 0, off, StandardCharsets.UTF_8);

            String path = "/";
            String[] parts = req.split(" ");
            if (parts.length > 1) path = parts[1];
            Log.i(TAG, "req=" + req + " len=" + off);

            String out;
            if (path.startsWith("/say")) {
                String text = "";
                String mood = "calm";
                long ms = 4000;
                try {
                    JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                    text = o.optString("text", "");
                    mood = o.optString("mood", "calm");
                    ms = o.optLong("ms", 4000);
                } catch (Throwable e) {
                    Log.e(TAG, "bad json", e);
                }
                if (!text.isEmpty()) show(text, mood, ms);
                out = "{\"ok\":true}";
            } else if (path.startsWith("/hide")) {
                ui.post(hideTask);
                out = "{\"ok\":true}";
            } else {
                out = "{\"ok\":true,\"port\":" + PORT + "}";
            }

            byte[] b = out.getBytes(StandardCharsets.UTF_8);
            OutputStream os = sock.getOutputStream();
            os.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + b.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.write(b);
            os.flush();
            Log.i(TAG, "sent " + b.length + " bytes");
        } catch (Throwable e) {
            Log.e(TAG, "handle failed", e);
        }
    }
}
