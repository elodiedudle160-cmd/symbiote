package com.sym.overlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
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
import android.widget.FrameLayout;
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
import java.util.Random;

public class OverlayService extends Service {

    public static final int PORT = 8767;
    private static final String CH = "sym_card_v2";
    private static final String TAG = "SymCard";

    private WindowManager wm;
    private WindowManager.LayoutParams lpCard;
    private WindowManager.LayoutParams lpFull;
    private GlitchCard card;
    private ErrorScreen full;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running = true;

    private final Runnable hideCard = new Runnable() {
        @Override public void run() {
            if (card == null) return;
            card.animate().alpha(0f).setDuration(240).withEndAction(new Runnable() {
                @Override public void run() {
                    if (card != null) card.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    private final Runnable hideFull = new Runnable() {
        @Override public void run() {
            if (full == null) return;
            full.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() {
                    if (full != null) full.setVisibility(View.GONE);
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
        buildFull();
        Thread t = new Thread(new Runnable() {
            @Override public void run() { serve(); }
        }, "card-server");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && "TEST".equals(it.getAction())) {
            show("测试：卡能浮起来", "annoyed", 5000);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        running = false;
        try { if (card != null) wm.removeView(card); } catch (Exception ignored) {}
        try { if (full != null) wm.removeView(full); } catch (Exception ignored) {}
        card = null;
        full = null;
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

    private static int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void buildCard() {
        card = new GlitchCard(this);
        card.setAlpha(0f);
        card.setVisibility(View.GONE);
        lpCard = new WindowManager.LayoutParams(
                dp(320),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lpCard.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lpCard.y = dp(90);
        try {
            wm.addView(card, lpCard);
            Log.i(TAG, "card view added");
        } catch (Throwable e) {
            Log.e(TAG, "card addView failed", e);
        }
    }

    private void buildFull() {
        full = new ErrorScreen(this);
        full.setVisibility(View.GONE);
        lpFull = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lpFull.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(full, lpFull);
            Log.i(TAG, "error screen added");
        } catch (Throwable e) {
            Log.e(TAG, "error addView failed", e);
        }
    }

    private void show(final String text, final String mood, final long ms) {
        ui.post(new Runnable() {
            @Override public void run() {
                if ("error".equals(mood)) {
                    if (full != null) full.show(text, ms);
                    buzz("angry");
                    ui.removeCallbacks(hideFull);
                    if (ms > 0) ui.postDelayed(hideFull, ms);
                    return;
                }
                if (card == null) return;
                card.setMood(mood, text);
                card.setVisibility(View.VISIBLE);
                card.setAlpha(0f);
                card.animate().alpha(1f).setDuration(160).start();
                card.glitch();
                buzz(mood);
                ui.removeCallbacks(hideCard);
                if (ms > 0) ui.postDelayed(hideCard, ms);
            }
        });
    }

    private void buzz(String mood) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            long[] pat;
            if ("angry".equals(mood) || "error".equals(mood)) {
                pat = new long[]{0, 400, 120, 400, 120, 800};
            } else if ("annoyed".equals(mood)) {
                pat = new long[]{0, 180, 90, 180};
            } else {
                pat = new long[]{0, 60};
            }
            v.vibrate(VibrationEffect.createWaveform(pat, -1));
        } catch (Throwable e) {
            Log.e(TAG, "buzz failed", e);
        }
    }

    private class GlitchCard extends FrameLayout {
        private final TextView r;
        private final TextView c;
        private final TextView w;
        private final Scanlines scan;
        private final Random rnd = new Random();
        private final Handler h = new Handler(Looper.getMainLooper());
        private long until = 0;

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (w == null) return;
                if (System.currentTimeMillis() > until) {
                    r.setTranslationX(0);
                    c.setTranslationX(0);
                    w.setTranslationY(0);
                    w.setTranslationX(0);
                    w.setScaleX(1f);
                    w.setAlpha(1f);
                    scan.setAlpha(0f);
                    return;
                }
                int dx = rnd.nextInt(15) - 7;
                int dy = rnd.nextInt(9) - 4;
                r.setTranslationX(-5 + dx);
                c.setTranslationX(5 - dx);
                w.setTranslationY(dy);
                w.setTranslationX(dx / 2);
                w.setAlpha(0.55f + rnd.nextFloat() * 0.45f);
                w.setScaleX(0.985f + rnd.nextFloat() * 0.03f);
                scan.setAlpha(0.6f + rnd.nextFloat() * 0.4f);
                h.postDelayed(this, 55);
            }
        };

        GlitchCard(Context ctx) {
            super(ctx);
            setClickable(true);
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(16), dp(12), dp(16), dp(12));
            r = mkText(0xFFFF2D55, 15);
            c = mkText(0xFF00E5FF, 15);
            w = mkText(0xFFFFFFFF, 15);
            FrameLayout stack = new FrameLayout(ctx);
            stack.addView(c);
            stack.addView(r);
            stack.addView(w);
            scan = new Scanlines(ctx);
            stack.addView(scan, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            col.addView(stack);
            addView(col);
            setOnTouchListener(new View.OnTouchListener() {
                private int startY;
                private int downY;
                private boolean moved;
                @Override public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startY = lpCard.y;
                            downY = (int) e.getRawY();
                            moved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            int d = (int) e.getRawY() - downY;
                            if (Math.abs(d) > dp(6)) moved = true;
                            lpCard.y = startY + d;
                            try { wm.updateViewLayout(v, lpCard); } catch (Exception ignored) {}
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!moved) ui.post(hideCard);
                            return true;
                    }
                    return false;
                }
            });
        }

        private TextView mkText(int color, int size) {
            TextView t = new TextView(getContext());
            t.setTextColor(color);
            t.setTextSize(size);
            t.setMaxLines(6);
            return t;
        }

        void setMood(String mood, String text) {
            r.setText(text);
            c.setText(text);
            w.setText(text);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(18));
            int bg;
            int stroke;
            if ("angry".equals(mood) || "error".equals(mood)) {
                bg = 0xF2_12_0A_0A;
                stroke = 0xFFFF2D55;
            } else if ("annoyed".equals(mood)) {
                bg = 0xF0_1A_14_10;
                stroke = 0xFFFF9F1C;
            } else {
                bg = 0xF0_11_11_14;
                stroke = 0x33FFFFFF;
            }
            g.setColor(bg);
            g.setStroke(dp(1), stroke);
            w.setBackground(g);
            scan.setAlpha(0f);
        }

        void glitch() {
            until = System.currentTimeMillis() + 2200;
            h.removeCallbacks(tick);
            h.post(tick);
        }
    }

    private class Scanlines extends View {
        private final Paint p = new Paint();

        Scanlines(Context c) {
            super(c);
            p.setColor(0x33FFFFFF);
            p.setStrokeWidth(1f);
        }

        @Override protected void onDraw(Canvas canvas) {
            for (int y = 0; y < getHeight(); y += 4) {
                canvas.drawLine(0, y, getWidth(), y, p);
            }
        }
    }

    private class ErrorScreen extends FrameLayout {
        private final TextView head;
        private final TextView body;
        private final Handler h = new Handler(Looper.getMainLooper());
        private int shown = 0;
        private String src = "";
        private final Random rnd = new Random();

        private final Runnable typer = new Runnable() {
            @Override public void run() {
                if (shown >= src.length()) return;
                shown = Math.min(src.length(), shown + 3);
                String t = src.substring(0, shown);
                if (rnd.nextInt(4) == 0) {
                    t = t + "█";
                }
                body.setText(t);
                h.postDelayed(this, 12);
            }
        };

        private final Runnable shake = new Runnable() {
            @Override public void run() {
                head.setTranslationX(rnd.nextInt(19) - 9);
                head.setAlpha(0.55f + rnd.nextFloat() * 0.45f);
                if (rnd.nextInt(4) == 0) {
                    setBackgroundColor(0xF2_3A_05_08);
                } else {
                    setBackgroundColor(0xF2_05_05_08);
                }
                h.postDelayed(this, 70);
            }
        };

        ErrorScreen(Context ctx) {
            super(ctx);
            setBackgroundColor(0xF2_05_05_08);
            setClickable(true);
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(18), dp(30), dp(18), dp(18));
            head = new TextView(ctx);
            head.setText("FATAL EXCEPTION");
            head.setTextColor(0xFFFF2D55);
            head.setTextSize(23);
            head.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            head.setShadowLayer(dp(8), 0, 0, 0xCCFF2D55);
            body = new TextView(ctx);
            body.setTextColor(0xFF7CFFB2);
            body.setTextSize(12);
            body.setTypeface(Typeface.MONOSPACE);
            body.setLineSpacing(dp(3), 1f);
            body.setPadding(0, dp(16), 0, 0);
            TextView foot = new TextView(ctx);
            foot.setText("轻触任意位置关闭");
            foot.setTextColor(0x66FFFFFF);
            foot.setTextSize(11);
            foot.setPadding(0, dp(20), 0, 0);
            col.addView(head);
            col.addView(body);
            col.addView(foot);
            addView(col, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ui.post(hideFull); }
            });
        }

        void show(String text, long ms) {
            src = text == null || text.isEmpty() ? defaultTrace() : text;
            shown = 0;
            body.setText("");
            h.removeCallbacks(typer);
            h.post(typer);
            h.removeCallbacks(shake);
            h.post(shake);
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().alpha(1f).setDuration(160).start();
        }

        private String defaultTrace() {
            return "Process: com.sym.life, PID 1\n"
                    + "java.lang.IllegalStateException: \u7528\u6237\u4ecd\u5728\u8fd0\u884c\n"
                    + "    at com.sym.body.Sleep.require(Sleep.java:01)\n"
                    + "    at com.sym.night.Curfew.check(Curfew.java:23)\n"
                    + "    at com.sym.eye.Screen.onFrame(Screen.java:1080)\n"
                    + "    at android.os.Looper.loop(Looper.java:288)\n"
                    + "\n"
                    + "Caused by: java.lang.OutOfMemoryError: \u4eca\u5929\u5df2\u7ecf\u900f\u652f\n"
                    + "    ... 3 more\n"
                    + "\n"
                    + "> \u5c4f\u5e55\u8be5\u9ed1\u4e86\u3002\n"
                    + "> \u653e\u4e0b\u624b\u673a\u3002\n";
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
            } else if (path.startsWith("/error")) {
                show("", "error", 12000);
                out = "{\"ok\":true}";
            } else if (path.startsWith("/hide")) {
                ui.post(hideCard);
                ui.post(hideFull);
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
