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
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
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
    private MediaPlayer mp;
    private ErrorDialog dlg;
    private StormScreen storm;
    private WindowManager.LayoutParams lpStorm;
    private WindowManager.LayoutParams lpDlg;

    private final Runnable realHide = new Runnable() {
        @Override public void run() {
            if (card == null) return;
            card.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() {
                    if (card != null) card.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    private final Runnable hideCard = new Runnable() {
        @Override public void run() {
            if (card == null) return;
            if (card.lt != null && card.lt.getVisibility() == View.VISIBLE) {
                card.lt.beginSink();
                ui.postDelayed(realHide, 820);
            } else {
                realHide.run();
            }
        }
    };

    private final Runnable hideStorm = new Runnable() {
        @Override public void run() {
            if (storm == null) return;
            storm.animate().alpha(0f).setDuration(150).withEndAction(new Runnable() {
                @Override public void run() {
                    if (storm != null) {
                        storm.clearAll();
                        storm.setVisibility(View.GONE);
                    }
                }
            }).start();
        }
    };

    private final Runnable hideDialog = new Runnable() {
        @Override public void run() {
            if (dlg == null) return;
            dlg.animate().alpha(0f).setDuration(120).withEndAction(new Runnable() {
                @Override public void run() {
                    if (dlg != null) dlg.setVisibility(View.GONE);
                }
            }).start();
        }
    };

    private final Runnable hideFull = new Runnable() {
        @Override public void run() {
            if (full == null) return;
            full.cancel();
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
        buildDialog();
        buildStorm();
        try {
            android.content.SharedPreferences sp = getSharedPreferences("pos", 0);
            dragX = sp.getInt("cx", -99999);
            dragY = sp.getInt("cy", -99999);
            savedSize = sp.getInt("fsize", 0);
        } catch (Throwable ignored) {}
        try { buildInput(); } catch (Throwable ignored) {}
        try {
            Thread q = new Thread(new Runnable() {
                @Override public void run() { pollQueue(); }
            }, "queue-poll");
            q.setDaemon(true);
            q.start();
        } catch (Throwable ignored) {}
        Thread t = new Thread(new Runnable() {
            @Override public void run() { serve(); }
        }, "card-server");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && "TEST".equals(it.getAction())) {
            show("测试：卡能浮起来", "annoyed", 5000, false);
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

    private LinearLayout inBox;
    private android.widget.EditText inEdit;
    private boolean inputOpen = false;
    private int imeH = 0;
    private int dragX = -99999, dragY = -99999;
    private int lastImeH = 0;
    private WindowManager.LayoutParams lpInput;
    private boolean voiceOn = true;

    private void post(final String path, final String json) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:8768" + path).openConnection();
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    byte[] bb = json.getBytes("UTF-8");
                    c.setFixedLengthStreamingMode(bb.length);
                    c.getOutputStream().write(bb);
                    c.getOutputStream().flush();
                    c.getInputStream().close();
                } catch (Throwable ignored) {}
            }
        }).start();
    }

    private String esc(String v) {
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == 0x22) o.append((char) 0x22);
            else if (ch == 0x5c) o.append((char) 0x5c);
            else if (ch < 0x20) o.append(' ');
            else o.append(ch);
        }
        return o.toString();
    }

    private void ackSeen() { post("/ack", "{}"); }

    private void toggleVoice() {
        voiceOn = !voiceOn;
        post("/voice", "{\"on\":" + voiceOn + "}");
    }

    private void hideInput() {
        inputOpen = false;
        ui.removeCallbacks(imeProbe);
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && inEdit != null) imm.hideSoftInputFromWindow(inEdit.getWindowToken(), 0);
        } catch (Throwable ignored) {}
        if (inBox == null) return;
        try { if (inBox.getParent() != null) wm.removeView(inBox); } catch (Throwable ignored) {}
        if (card != null) card.fxTouch();
    }

    private void buildInput() {
        if (inBox != null) return;
        inBox = new LinearLayout(this);
        inBox.setOrientation(LinearLayout.HORIZONTAL);
        inBox.setGravity(Gravity.CENTER_VERTICAL);
        inBox.setPadding(dp(14), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(0xF7080E1A);
        bg.setStroke(dp(1), 0x663F7BFF);
        inBox.setBackground(bg);

        inEdit = new android.widget.EditText(this);
        inEdit.setHint("\u56de\u4ed6\u4e00\u53e5");
        inEdit.setHintTextColor(0x889BE7FF);
        inEdit.setTextColor(0xFFEAF9FF);
        inEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17);
        inEdit.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        inEdit.setSingleLine(true);
        inEdit.setBackground(null);
        inEdit.setPadding(dp(4), dp(10), dp(4), dp(10));
        inEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        inEdit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        inEdit.setShowSoftInputOnFocus(true);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        inBox.addView(inEdit, ep);

        TextView snd = new TextView(this);
        snd.setText("\u53d1\u9001");
        snd.setTextColor(0xFF6FD0FF);
        snd.setTextSize(16);
        snd.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        snd.setPadding(dp(10), dp(8), dp(10), dp(8));
        snd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendReply(); }
        });
        inBox.addView(snd);

        TextView spk = new TextView(this);
        spk.setText("\uD83D\uDD0A");
        spk.setTextSize(17);
        spk.setPadding(dp(6), dp(4), dp(10), dp(4));
        spk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleVoice();
                ((TextView) v).setText(voiceOn ? "\uD83D\uDD0A" : "\uD83D\uDD07");
            }
        });
        inBox.addView(spk);

        TextView cls = new TextView(this);
        cls.setText("\u00d7");
        cls.setTextColor(0x99CFEFFF);
        cls.setTextSize(18);
        cls.setPadding(dp(8), dp(2), dp(12), dp(2));
        cls.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideInput(); }
        });
        inBox.addView(cls);

        lpInput = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lpInput.gravity = Gravity.TOP;
        lpInput.y = dp(300);
        lpInput.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                lpInput.setFitInsetsTypes(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.ime());
            } catch (Throwable ignored) {}
            inBox.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                    int b = ins.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                    if (b > 0) { imeH = b; liftBy(); }
                    return ins;
                }
            });
        }

        inBox.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE) { hideInput(); return true; }
                return false;
            }
        });
        inEdit.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK && ev.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    hideInput();
                    return true;
                }
                return false;
            }
        });
        inEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent ev) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { sendReply(); return true; }
                return false;
            }
        });
    }

    private void focusIme(final int attempt) {
        if (!inputOpen || inEdit == null) return;
        try {
            inEdit.requestFocus();
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(inEdit, 0);
        } catch (Throwable ignored) {}
        if (attempt < 3) {
            ui.postDelayed(new Runnable() {
                @Override public void run() { focusIme(attempt + 1); }
            }, 120);
        }
    }

    private final Runnable imeProbe = new Runnable() {
        @Override public void run() {
            if (!inputOpen || inBox == null) return;
            try {
                android.graphics.Rect r = new android.graphics.Rect();
                inBox.getWindowVisibleDisplayFrame(r);
                int sh = getResources().getDisplayMetrics().heightPixels;
                int gap = sh - r.bottom;
                if (gap > dp(90) && Math.abs(gap - imeH) > dp(8)) { imeH = gap; liftBy(); }
            } catch (Throwable ignored) {}
            ui.postDelayed(this, 300);
        }
    };

    private final Runnable reLift = new Runnable() {
        @Override public void run() { liftBy(); }
    };

    private void liftBy() {
        if (lpInput == null || inBox == null || !inputOpen) return;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int bh = inBox.getHeight() > 0 ? inBox.getHeight() : dp(56);
        int ime = imeH > 0 ? imeH : lastImeH;
        if (ime <= 0) ime = (int) (sh * 0.42f);
        int top = sh - ime - bh - dp(12);
        if (top < dp(60)) top = dp(60);
        if (imeH > 0) lastImeH = imeH;
        if (lpInput.y != top) {
            lpInput.y = top;
            try { if (inBox.getParent() != null) wm.updateViewLayout(inBox, lpInput); } catch (Throwable ignored) {}
        }
    }

    private void showInput() {
        try {
            if (inBox == null) buildInput();
            inputOpen = true;
            imeH = 0;
            int sh = getResources().getDisplayMetrics().heightPixels;
            lpInput.y = Math.max(dp(8), (int) (sh * 0.45f));
            if (inBox.getParent() == null) wm.addView(inBox, lpInput);
            ui.post(reLift);
            ui.postDelayed(reLift, 80);
            ui.postDelayed(imeProbe, 200);
            inEdit.post(new Runnable() {
                @Override public void run() { focusIme(0); }
            });
        } catch (Throwable ignored) {}
    }

    private void sendReply() {
        if (inEdit == null) return;
        String t = inEdit.getText().toString().trim();
        inEdit.setText("");
        hideInput();
        if (t.isEmpty()) return;
        post("/say", "{\"text\":\"" + esc(t) + "\"}");
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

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
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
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

    private void buildStorm() {
        storm = new StormScreen(this);
        storm.setVisibility(View.GONE);
        lpStorm = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lpStorm.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(storm, lpStorm);
            Log.i(TAG, "storm added");
        } catch (Throwable e) {
            Log.e(TAG, "storm add failed", e);
        }
    }

    private void buildDialog() {
        dlg = new ErrorDialog(this);
        dlg.setVisibility(View.GONE);
        lpDlg = new WindowManager.LayoutParams(
                dp(300),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lpDlg.gravity = Gravity.TOP | Gravity.START;
        lpDlg.x = dp(40);
        lpDlg.y = dp(300);
        try {
            wm.addView(dlg, lpDlg);
            Log.i(TAG, "dialog added");
        } catch (Throwable e) {
            Log.e(TAG, "dialog add failed", e);
        }
    }

    private int reqX = -999, reqY = -999, reqSize = 0, reqSpeed = 0;
    private int savedSize = 0;
    private java.util.ArrayList<String> reqScript = null;
    private boolean reqHold = false;
    private int refuseN = 0;
    private org.json.JSONObject reqStyle = null;

    private void show(final String text, final String mood, final long ms, final boolean lock) {
        ui.post(new Runnable() {
            @Override public void run() {
                hideInput();
                if ("storm".equals(mood)) {
                    if (storm != null) storm.begin(text, ms);
                    ui.removeCallbacks(hideStorm);
                    if (ms > 0) ui.postDelayed(hideStorm, ms);
                    return;
                }
                if ("dialog".equals(mood)) {
                    if (dlg != null) dlg.showMsg(text, ms);
                    ui.removeCallbacks(hideDialog);
                    if (ms > 0) ui.postDelayed(hideDialog, ms);
                    return;
                }
                if ("error".equals(mood)) {
                    if (full != null) full.show(text, ms, lock);
                    buzz("angry");
                    beep();
                    ui.removeCallbacks(hideFull);
                    if (ms > 0) ui.postDelayed(hideFull, ms);
                    return;
                }
                if (card == null) return;
                int sx = reqStyle == null ? -1 : reqStyle.optInt("x", -1);
                int sy = reqStyle == null ? -1 : reqStyle.optInt("y", -1);
                int mw = reqStyle == null ? 0 : reqStyle.optInt("maxW", 0);
                int scrW = getResources().getDisplayMetrics().widthPixels;
                if (sx < 0) sx = reqX != -999 ? reqX : 10;
                if (sy < 0) sy = reqY != -999 ? reqY : 360;
                lpCard.gravity = Gravity.TOP | Gravity.LEFT;
                boolean fixed = (reqStyle != null && (reqStyle.optInt("x", -1) >= 0 || reqStyle.optInt("y", -1) >= 0)) || reqX != -999 || reqY != -999;
                if (!fixed && dragX != -99999) {
                    lpCard.x = dragX;
                    lpCard.y = dragY;
                } else {
                    lpCard.x = dp(sx);
                    lpCard.y = dp(sy);
                }
                int _sw = getResources().getDisplayMetrics().widthPixels;
                int _sh = getResources().getDisplayMetrics().heightPixels;
                if (lpCard.x < 0) lpCard.x = 0;
                if (lpCard.y < dp(70)) lpCard.y = dp(70);
                if (lpCard.x > _sw - dp(140)) lpCard.x = _sw - dp(140);
                if (lpCard.y > _sh - dp(220)) lpCard.y = _sh - dp(220);
                lpCard.width = mw > 0 ? dp(mw) : Math.max(dp(120), scrW - dp(sx) - dp(4));
                try { wm.updateViewLayout(card, lpCard); } catch (Throwable ignored) {}
                card.setMood(mood, text);
                card.setVisibility(View.VISIBLE);
                card.setAlpha(0f);
                card.animate().alpha(1f).setDuration(160).start();
                buzz(mood);
                if ("angry".equals(mood)) beep();
                ui.removeCallbacks(hideCard);
                if (ms > 0) ui.postDelayed(hideCard, ms);
            }
        });
    }

    private void beep() {
        try {
            final android.media.ToneGenerator tg = new android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_NOTIFICATION, 95);
            tg.startTone(android.media.ToneGenerator.TONE_CDMA_ABBR_ALERT, 220);
            ui.postDelayed(new Runnable() {
                @Override public void run() { tg.release(); }
            }, 900);
        } catch (Throwable e) {
            Log.e(TAG, "beep failed", e);
        }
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

    private static final String NOISE = "█▓▒░#%&@/\\|_-=+*<>?$!";

    private class LiveText extends View {
        private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final java.util.ArrayList<String> ops = new java.util.ArrayList<String>();
        private final StringBuilder sb = new StringBuilder();
        private final java.util.ArrayList<Long> born = new java.util.ArrayList<Long>();
        private final java.util.ArrayList<float[]> pos = new java.util.ArrayList<float[]>();
        private final java.util.ArrayList<float[]> scv = new java.util.ArrayList<float[]>();
        private int bIdx, curOp, bodyOp = -1;
        private String body;
        private boolean playing, hold, live;
        private long t0 = 0, exitT = -1, scT = -1, rfT = -1;
        private float size = 15, track = 0, lineGap = 0.42f, baseAlpha = 1f;
        private int c1 = 0xFF1240A8, c2 = 0xFF9BE7FF, c3 = -1;
        private int glowColor = 0, glowR = 0, weight = 400;
        private String from = "up", exitMode = "fade", fontName = "sans";
        private int enterMs = 220, exitMs = 420, stagger = 16, speedMs = 65;
        private float jAmp = 0, jFreq = 0, brAmp = 0, brPeriod = 6000, tiltDeg = 0;
        private boolean italic = false;
        Runnable onLayout;

        int needW() {
            int mx = 0;
            for (int i = 0; i < pos.size(); i++) {
                float[] q = pos.get(i);
                int r = (int) (q[0] + q[2]);
                if (r > mx) mx = r;
            }
            return mx;
        }

        LiveText(Context c) { super(c); pt.setSubpixelText(true); }

        void start(java.util.ArrayList<String> script, org.json.JSONObject st, String text, boolean holdFlag) {
            ops.clear();
            if (script != null && !script.isEmpty()) ops.addAll(script);
            else ops.add("T:" + (text == null ? "" : text));
            sb.setLength(0); born.clear(); pos.clear(); scv.clear();
            scT = -1; rfT = -1; exitT = -1; hold = holdFlag;
            size = f(st, "size", 15f);
            weight = st == null ? 400 : st.optInt("weight", 400);
            italic = st != null && st.optBoolean("italic", false);
            fontName = st == null ? "sans" : st.optString("font", "sans");
            track = f(st, "track", 0f);
            lineGap = f(st, "lineGap", 0.42f);
            baseAlpha = f(st, "alpha", 1f);
            c1 = st == null ? 0xFF1240A8 : (int) Long.parseLong(st.optString("c1", "FF1240A8"), 16) | 0xFF000000;
            c2 = st == null ? 0xFF9BE7FF : (int) Long.parseLong(st.optString("c2", "FF9BE7FF"), 16) | 0xFF000000;
            c3 = st == null || !st.has("c3") ? -1 : (int) Long.parseLong(st.optString("c3", "FF000000"), 16) | 0xFF000000;
            glowR = st == null ? 0 : st.optInt("glow", 0);
            glowColor = st == null ? 0xCC00122B : (int) Long.parseLong(st.optString("glowColor", "CC00122B"), 16);
            from = st == null ? "up" : st.optString("from", "up");
            enterMs = st == null ? 220 : st.optInt("enter", 220);
            exitMode = st == null ? "fade" : st.optString("exit", "fade");
            exitMs = st == null ? 420 : st.optInt("exitMs", 420);
            stagger = st == null ? 16 : st.optInt("stagger", 16);
            speedMs = st == null ? 65 : st.optInt("speed", 65);
            jAmp = f(st, "jitter", 0f);
            jFreq = f(st, "jitterFreq", 2.2f);
            brAmp = f(st, "breathe", 0f);
            brPeriod = f(st, "breatheMs", 6000f);
            tiltDeg = f(st, "tilt", 0f);
            pt.setTextSize(dp(size));
            pt.setLetterSpacing(0f);
            pt.setTypeface(font());
            pt.setFakeBoldText(weight >= 600);
            pt.setTextSkewX(italic ? -0.18f : 0f);
            pt.setShadowLayer(dp(glowR), 0, dp(1), glowColor);
            curOp = 0; body = null; bodyOp = -1; bIdx = 0;
            t0 = System.currentTimeMillis(); live = true; playing = true;
            layoutChars();
            ui.post(player);
        }

        private float f(org.json.JSONObject st, String k, float d) {
            if (st == null) return d;
            try { return (float) st.optDouble(k, d); } catch (Throwable e) { return d; }
        }

        private android.graphics.Typeface font() {
            if ("serif".equals(fontName)) return android.graphics.Typeface.create("serif", italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
            if ("mono".equals(fontName)) return android.graphics.Typeface.create("monospace", italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
            if ("light".equals(fontName)) return android.graphics.Typeface.create("sans-serif-light", italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
            if ("condensed".equals(fontName)) return android.graphics.Typeface.create("sans-serif-condensed", italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
            return android.graphics.Typeface.create("sans-serif", italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
        }

        private final Runnable player = new Runnable() {
            @Override public void run() {
                if (!playing) return;
                if (curOp >= ops.size()) { playing = false; return; }
                String op = ops.get(curOp);
                if (op.startsWith("P:")) {
                    long w = 16;
                    try { w = Long.parseLong(op.substring(2)); } catch (Throwable ignored) {}
                    curOp++; ui.postDelayed(player, Math.max(16, w)); return;
                }
                if (op.startsWith("B:")) {
                    int n = 1;
                    try { n = Integer.parseInt(op.substring(2)); } catch (Throwable ignored) {}
                    for (int i = 0; i < n && sb.length() > 0; i++) { sb.deleteCharAt(sb.length() - 1); if (!born.isEmpty()) born.remove(born.size() - 1); }
                    curOp++; layoutChars(); ui.postDelayed(player, speedMs); return;
                }
                if (bodyOp != curOp) { bodyOp = curOp; body = op.startsWith("T:") ? op.substring(2) : op; bIdx = 0; }
                if (bIdx < body.length()) {
                    sb.append(body.charAt(bIdx)); born.add(System.currentTimeMillis()); bIdx++;
                    layoutChars(); ui.postDelayed(player, speedMs); return;
                }
                curOp++; body = null; bodyOp = -1; bIdx = 0; ui.post(player);
            }
        };

        void scatter() {
            scT = System.currentTimeMillis(); scv.clear();
            java.util.Random r = new java.util.Random();
            for (int i = 0; i < sb.length(); i++) scv.add(new float[]{(r.nextFloat() - 0.5f) * 70f, (r.nextFloat() - 0.5f) * 52f});
            invalidate(); postInvalidateOnAnimation();
        }

        void refuse() { rfT = System.currentTimeMillis(); invalidate(); postInvalidateOnAnimation(); }

        void beginSink() { if (exitT < 0) exitT = System.currentTimeMillis(); invalidate(); postInvalidateOnAnimation(); }

        void setSize(int sp) {
            pt.setTextSize(dp(sp));
            layoutChars();
            invalidate();
            postInvalidateOnAnimation();
        }

        private void layoutChars() {
            int vw = getWidth();
            if (vw <= 0) vw = getResources().getDisplayMetrics().widthPixels;
            float lh = pt.getTextSize() * (1f + lineGap);
            float x = 0, y = pt.getTextSize();
            pos.clear();
            for (int i = 0; i < sb.length(); i++) {
                String ch = sb.substring(i, i + 1);
                float cw = pt.measureText(ch) + dp(track);
                if (x + cw > vw) { x = 0; y += lh; }
                pos.add(new float[]{x, y, cw});
                x += cw;
            }
            requestLayout(); invalidate();
            if (onLayout != null) onLayout.run();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int wd = MeasureSpec.getSize(wSpec);
            float hh = pt.getTextSize() * 1.7f;
            if (!pos.isEmpty()) hh = pos.get(pos.size() - 1)[1] + pt.getTextSize() * 0.4f;
            setMeasuredDimension(wd, (int) (hh + dp(6)));
        }

        private int colAt(int i, int n) {
            if (c3 < 0) return lerp(c1, c2, n > 1 ? (float) i / (n - 1) : 0f);
            float t = n > 1 ? (float) i / (n - 1) : 0f;
            return t < 0.5f ? lerp(c1, c3, t * 2f) : lerp(c3, c2, (t - 0.5f) * 2f);
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            if (!live) return;
            long now = System.currentTimeMillis();
            float scE = 0f;
            if (scT > 0) { float k = (now - scT) / 280f; if (k >= 1f) scT = -1; else scE = (float) Math.sin(Math.PI * k); }
            float br = brAmp > 0 ? (float) Math.sin((now - t0) / brPeriod * 2 * Math.PI) * dp(brAmp) : 0f;
            int n = pos.size();
            for (int i = 0; i < n && i < born.size(); i++) {
                float[] p = pos.get(i);
                long age = now - born.get(i);
                float eK = Math.min(1f, age / (float) Math.max(1, enterMs));
                float e = (float) (1 - Math.pow(1 - eK, 3));
                float dx = 0, dy = 0, alpha = 1f;
                if ("down".equals(from)) dy = (1 - e) * dp(-26);
                else if ("left".equals(from)) dx = (1 - e) * dp(28);
                else if ("right".equals(from)) dx = (1 - e) * dp(-28);
                else if ("fade".equals(from)) { }
                else dy = (1 - e) * dp(14);
                float tt = age / 1000f;
                if (jAmp > 0) {
                    dx += (float) Math.sin(tt * jFreq * 6.28f + i * 0.9f) * dp(jAmp);
                    dy += (float) Math.cos(tt * jFreq * 5.1f + i * 1.3f) * dp(jAmp) * 0.7f;
                }
                dy += br;
                if (!"fade".equals(from)) alpha = eK;
                if (scT > 0 && i < scv.size()) { dx += scv.get(i)[0] * scE; dy += scv.get(i)[1] * scE; }
                if (rfT > 0) {
                    float rk = (now - rfT) / 620f;
                    if (rk >= 1f) rfT = -1;
                    else {
                        float dcy = 1f - rk;
                        dx += (float) Math.sin((now - rfT) / 26f + i * 0.5f) * dp(5) * dcy;
                        dy += (float) Math.sin((now - rfT) / 17f + i) * dp(2) * dcy;
                    }
                }
                if (exitT > 0) {
                    float d = (now - exitT - (n - 1 - i) * (float) stagger) / (float) Math.max(80, exitMs);
                    if (d > 0) {
                        float dd = Math.min(1f, d);
                        if ("sink".equals(exitMode)) dy += dd * dp(30);
                        else if ("scatter".equals(exitMode)) { dx += dd * dp(18) * (i % 2 == 0 ? 1 : -1); dy += dd * dp(26); }
                        alpha *= (1f - dd);
                    }
                }
                if (alpha <= 0.02f) continue;
                pt.setColor(colAt(i, n));
                pt.setAlpha((int) (255 * alpha * baseAlpha));
                cv.save();
                cv.translate(p[0] + dx, p[1] + dy);
                if (tiltDeg != 0) cv.rotate(tiltDeg * (float) Math.sin(i * 0.6f) * e);
                cv.drawText(sb.substring(i, i + 1), 0, 0, pt);
                cv.restore();
            }
            boolean more = playing || scT > 0 || rfT > 0 || exitT > 0 || jAmp > 0 || brAmp > 0;
            if (!more) { for (int k = Math.max(0, born.size() - 10); k < born.size(); k++) { if (now - born.get(k) < Math.max(1, enterMs)) { more = true; break; } } }
            if (more && getVisibility() == VISIBLE) postInvalidateOnAnimation();
        }

        private int lerp(int a, int b, float f) {
            int rr = (int) (((a >> 16) & 0xFF) + ((((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * f));
            int gg = (int) (((a >> 8) & 0xFF) + ((((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * f));
            int bb = (int) ((a & 0xFF) + (((b & 0xFF) - (a & 0xFF)) * f));
            return 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }
    }

    private class GlitchCard extends FrameLayout {
        private final TextView r;
        private final TextView c;
        private final TextView w;
        private final TextView g1;
        private final TextView g2;
        private final Scanlines scan;
        private final Random rnd = new Random();
        private final Handler h = new Handler(Looper.getMainLooper());
        private long until = 0;
        private String base = "";
        private String mood = "calm";
        private LiveText lt;
        private int tickN = 0;

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (w == null) return;
                if (inputOpen) { h.postDelayed(this, 160); return; }
                if (System.currentTimeMillis() > until) {
                    r.setTranslationX(0);
                    c.setTranslationX(0);
                    g1.setTranslationX(0);
                    g2.setTranslationX(0);
                    w.setTranslationY(0);
                    w.setAlpha(1f);
                    setScaleX(1f);
                    setScaleY(1f);
                    w.setText(base);
                    r.setText(base);
                    c.setText(base);
                    g1.setText(base);
                    g2.setText(base);
                    scan.setAlpha(0f);
                    return;
                }
                tickN++;
                int dx = rnd.nextInt(15) - 7;
                int dy = rnd.nextInt(11) - 5;
                r.setTranslationX(-2 + dx);
                c.setTranslationX(2 - dx);
                g1.setTranslationX(-8 - rnd.nextInt(10));
                g2.setTranslationX(8 + rnd.nextInt(10));
                w.setTranslationY(dy);
                w.setAlpha(0.68f + rnd.nextFloat() * 0.32f);
                float sc = rnd.nextInt(4) == 0 ? 1.07f : 1f;
                setScaleX(sc);
                setScaleY(sc);
                scan.setAlpha(0.35f + rnd.nextFloat() * 0.65f);
                if (tickN % 2 == 0) {
                    String bad = rnd.nextBoolean() ? corruptLine(base) : corrupt(base, 1 + rnd.nextInt(4));
                    w.setText(bad);
                    r.setText(bad);
                    c.setText(bad);
                    g1.setText(corruptLine(base));
                    g2.setText(corrupt(base, 2));
                } else {
                    w.setText(base);
                    r.setText(base);
                    c.setText(base);
                }
                if (tickN % 4 == 0) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(dp(18));
                    bg.setColor(tickN % 8 == 0 ? 0xF2_28_02_06 : 0xF2_10_04_06);
                    bg.setStroke(dp(1), stroke());
                    w.setBackground(bg);
                }
                h.postDelayed(this, 40);
            }
        };

        private float scBase = 0f, scAcc = 1f;
        private int scShown = 0;
        private final ScaleGestureDetector sgd = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                scBase = savedSize > 0 ? savedSize : 26;
                scAcc = 1f;
                scShown = Math.round(scBase);
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                scAcc *= d.getScaleFactor();
                if (scAcc < 0.4f) scAcc = 0.4f;
                if (scAcc > 2.6f) scAcc = 2.6f;
                int nsz = Math.round(scBase * scAcc);
                if (nsz < 12) nsz = 12;
                if (nsz > 72) nsz = 72;
                if (nsz != scShown) {
                    scShown = nsz;
                    savedSize = nsz;
                    reqSize = nsz;
                    applySize(nsz);
                }
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) {
                try { OverlayService.this.getSharedPreferences("pos", 0).edit().putInt("fsize", savedSize).apply(); } catch (Throwable ignored) {}
            }
        });

        void applySize(int sp) {
            r.setTextSize(sp); c.setTextSize(sp); w.setTextSize(sp); g1.setTextSize(sp); g2.setTextSize(sp);
            if (lt != null) lt.setSize(sp);
        }

        GlitchCard(Context ctx) {
            super(ctx);
            setClickable(true);
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(18), dp(14), dp(18), dp(14));
            g1 = mkText(0x88FFFFFF, 15);
            g2 = mkText(0x88FFFFFF, 15);
            r = mkText(0xFFFFFFFF, 15);
            c = mkText(0xFFFFFFFF, 15);
            w = mkText(0xFFFFFFFF, 15);
            FrameLayout stack = new FrameLayout(ctx);
            stack.addView(g1);
            stack.addView(g2);
            stack.addView(c);
            stack.addView(r);
            stack.addView(w);
            lt = new LiveText(ctx);
            stack.addView(lt);
            lt.setVisibility(View.GONE);
            scan = new Scanlines(ctx);
            stack.addView(scan, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            col.addView(stack);
            addView(col);
            setOnTouchListener(new View.OnTouchListener() {
                private int startY, startX, downY, downX2;
                private boolean moved, longFired;
                private long lastTap;
                private final Runnable press = new Runnable() {
                    @Override public void run() { longFired = true; showInput(); }
                };
                @Override public boolean onTouch(View v, MotionEvent e) {
                    sgd.onTouchEvent(e);
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startY = lpCard.y;
                            startX = lpCard.x;
                            downY = (int) e.getRawY();
                            downX2 = (int) e.getRawX();
                            moved = false;
                            longFired = false;
                            ui.removeCallbacks(press);
                            ui.postDelayed(press, 640);
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            if (sgd.isInProgress()) { moved = true; ui.removeCallbacks(press); return true; }
                            int d = (int) e.getRawY() - downY;
                            int ddx = (int) e.getRawX() - downX2;
                            if (Math.abs(d) > dp(6) || Math.abs(ddx) > dp(6)) { moved = true; ui.removeCallbacks(press); }
                            lpCard.y = startY + d;
                            lpCard.x = startX + ddx;
                            try { wm.updateViewLayout(v, lpCard); } catch (Exception ignored) {}
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            ui.removeCallbacks(press);
                            if (moved) {
                                dragX = lpCard.x;
                                dragY = lpCard.y;
                                try { getSharedPreferences("pos", 0).edit().putInt("cx", dragX).putInt("cy", dragY).apply(); } catch (Throwable ignored) {}
                                return true;
                            }
                            if (longFired) return true;
                            long now = System.currentTimeMillis();
                            if (now - lastTap < 320) {
                                lastTap = 0;
                                ui.post(hideCard);
                            } else {
                                lastTap = now;
                            }
                            return true;
                    }
                    return true;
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

        private int stroke() {
            if ("angry".equals(mood) || "error".equals(mood)) return 0xFFFF1744;
            if ("annoyed".equals(mood)) return 0xFFFFB020;
            return 0x33FFFFFF;
        }

        private String corrupt(String s, int n) {
            if (s == null || s.isEmpty()) return "";
            StringBuilder b = new StringBuilder(s);
            for (int i = 0; i < n; i++) {
                b.setCharAt(rnd.nextInt(b.length()), NOISE.charAt(rnd.nextInt(NOISE.length())));
            }
            return b.toString();
        }

        private String corruptLine(String s) {
            if (s == null || s.isEmpty()) return "";
            StringBuilder b = new StringBuilder(s);
            int from = rnd.nextInt(b.length());
            int to = Math.min(b.length(), from + 2 + rnd.nextInt(6));
            for (int i = from; i < to; i++) {
                b.setCharAt(i, NOISE.charAt(rnd.nextInt(NOISE.length())));
            }
            return b.toString();
        }

        void setMood(String m, String text) {
            mood = m == null ? "calm" : m;
            base = text == null ? "" : text;
            tickN = 0;
            if (reqSize > 0) { r.setTextSize(reqSize); c.setTextSize(reqSize); w.setTextSize(reqSize); g1.setTextSize(reqSize); g2.setTextSize(reqSize); }
            r.setText(base);
            c.setText(base);
            w.setText(base);
            g1.setText(base);
            g2.setText(base);
            if ("angry".equals(mood) || "error".equals(mood)) {
                r.setTextColor(0xFFFF1744);
                c.setTextColor(0xFF00E5FF);
                g1.setTextColor(0x66FF1744);
                g2.setTextColor(0x6600E5FF);
                w.setTextColor(0xFFFFFFFF);
            } else if ("annoyed".equals(mood)) {
                r.setTextColor(0xFFFFB020);
                c.setTextColor(0xFF40E0FF);
                g1.setTextColor(0x55FFB020);
                g2.setTextColor(0x5540E0FF);
                w.setTextColor(0xFFFFF3E0);
            } else {
                r.setTextColor(0x55FFFFFF);
                c.setTextColor(0x5580D8FF);
                g1.setTextColor(0x33FFFFFF);
                g2.setTextColor(0x3380D8FF);
                w.setTextColor(0xFFFFFFFF);
            }
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(18));
            int bg;
            if ("angry".equals(mood) || "error".equals(mood)) bg = 0xF2_12_0A_0A;
            else if ("annoyed".equals(mood)) bg = 0xF0_1A_14_10;
            else bg = 0xF0_0E_11_16;
            g.setColor(bg);
            g.setStroke(dp(1), stroke());
            w.setBackground(null);
            scan.setAlpha(0f);
            ghosts(false);
            w.setVisibility(View.GONE);
            if (lt != null) {
                lt.setVisibility(View.VISIBLE);
                int dsz = reqSize > 0 ? reqSize : (savedSize > 0 ? savedSize : (("angry".equals(mood) || "error".equals(mood)) ? 19 : 26));
                lt.onLayout = null;
                refuseN = 0;
                org.json.JSONObject st2;
                try { st2 = reqStyle == null ? new org.json.JSONObject() : new org.json.JSONObject(reqStyle.toString()); }
                catch (Throwable ignored) { st2 = new org.json.JSONObject(); }
                try { st2.put("size", dsz); } catch (Throwable ignored) {}
                lt.start(reqScript, st2, base, reqHold);
            }
        }

        private Runnable tw;
        private int colA = 0xFF1E3A8A, colB = 0xFF9BE7FF, spd = 60;

        private void ghosts(boolean on) {
            float a = on ? 1f : 0f;
            g1.setAlpha(a); g2.setAlpha(a); r.setAlpha(a); c.setAlpha(a);
        }

        void fxTouch() { if (lt != null) lt.invalidate(); }

        private void typewrite(final String src) {
            h.removeCallbacks(tw);
            final String s2 = src == null ? "" : src;
            final int[] i = {0};
            tw = new Runnable() {
                @Override public void run() {
                    int n = Math.min(i[0], s2.length());
                    String vis = s2.substring(0, n);
                    SpannableString sp = new SpannableString(vis);
                    for (int k = 0; k < n; k++) {
                        float f = n <= 1 ? 0f : (float) k / (n - 1);
                        sp.setSpan(new ForegroundColorSpan(lerp(colA, colB, f)), k, k + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    w.setText(sp);
                    if (i[0] < s2.length()) { i[0]++; h.postDelayed(tw, reqSpeed > 0 ? reqSpeed : spd); }
                }
            };
            h.post(tw);
        }

        private int lerp(int a, int b, float f) {
            int rr = (int) (((a >> 16) & 0xFF) + ((((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * f));
            int gg = (int) (((a >> 8) & 0xFF) + ((((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * f));
            int bb = (int) ((a & 0xFF) + (((b & 0xFF) - (a & 0xFF)) * f));
            return 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }

        void glitch() {
            if (!("angry".equals(mood) || "error".equals(mood))) return;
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

    private class Fx extends View {
        private final Paint p = new Paint();
        private final Random rnd = new Random();
        private int bandY = 0;
        private float flash = 0f;

        Fx(Context c) {
            super(c);
            p.setAntiAlias(true);
        }

        void kick() {
            bandY = -120;
            flash = 0.18f;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int H = getHeight();
            int W = getWidth();
            p.setColor(0x18FFFFFF);
            for (int y = 0; y < H; y += 3) {
                canvas.drawLine(0, y, W, y, p);
            }
            bandY += 34;
            if (bandY > H + 160) bandY = -160;
            p.setColor(0x22_FF_20_40);
            canvas.drawRect(0, bandY, W, bandY + 70, p);
            p.setColor(0x28FFFFFF);
            for (int i = 0; i < 9; i++) {
                int x = rnd.nextInt(Math.max(1, W - 60));
                int y = rnd.nextInt(Math.max(1, H - 12));
                canvas.drawRect(x, y, x + 12 + rnd.nextInt(80), y + 2 + rnd.nextInt(7), p);
            }
            if (flash > 0.006f) {
                int a = (int) (flash * 255);
                p.setColor((a << 24) | 0xFFFFFF);
                canvas.drawRect(0, 0, W, H, p);
                flash *= 0.66f;
            }
            postInvalidateDelayed(45);
        }
    }

    private class ErrorScreen extends FrameLayout {
        private final TextView head;
        private final TextView body;
        private final TextView shadow;
        private final TextView foot;
        private final TextView count;
        private final Fx fx;
        private final Handler h = new Handler(Looper.getMainLooper());
        private int shown = 0;
        private int cd = 3;
        private long lastTap = 0;
        private boolean lockPending = false;
        private String src = "";
        private final Random rnd = new Random();

        private final Runnable typer = new Runnable() {
            @Override public void run() {
                if (shown >= src.length()) {
                    h.removeCallbacks(typer);
                    h.postDelayed(corrupter, 800);
                    return;
                }
                shown = Math.min(src.length(), shown + 3);
                String s = src.substring(0, shown);
                body.setText(s);
                shadow.setText(s);
                h.postDelayed(this, 10);
            }
        };

        private final Runnable corrupter = new Runnable() {
            @Override public void run() {
                if (getVisibility() != VISIBLE) return;
                String s = rnd.nextBoolean() ? corruptLines(src) : corruptChars(src, 2 + rnd.nextInt(8));
                body.setText(s);
                shadow.setText(s);
                if (rnd.nextInt(6) == 0) fx.kick();
                h.postDelayed(this, 100);
            }
        };

        private final Runnable countdown = new Runnable() {
            @Override public void run() {
                if (getVisibility() != VISIBLE) return;
                if (cd > 0) {
                    count.setVisibility(View.VISIBLE);
                    count.setText(String.valueOf(cd));
                    count.setScaleX(1.8f);
                    count.setScaleY(1.8f);
                    count.setAlpha(1f);
                    count.animate().scaleX(1f).scaleY(1f).setDuration(520).start();
                    beep();
                    fx.kick();
                    cd--;
                    h.postDelayed(this, 880);
                } else {
                    lockPending = false;
                    count.setText("LOCK");
                    count.setTextSize(30);
                    beep();
                    lockNow();
                }
            }
        };

        private final Runnable shake = new Runnable() {
            @Override public void run() {
                if (getVisibility() != VISIBLE) return;
                head.setTranslationX(rnd.nextInt(19) - 9);
                head.setTranslationY(rnd.nextInt(7) - 3);
                head.setTextColor(rnd.nextInt(4) == 0 ? 0xFFFFFFFF : 0xFFFF1744);
                body.setTranslationX(rnd.nextInt(7) - 3);
                shadow.setTranslationX(body.getTranslationX() - 2);
                shadow.setTranslationY(body.getTranslationY() + 1);
                foot.setAlpha(rnd.nextBoolean() ? 1f : 0.1f);
                setTranslationX(rnd.nextInt(13) - 6);
                setTranslationY(rnd.nextInt(9) - 4);
                h.postDelayed(this, 60);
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
            head.setTextColor(0xFFFF1744);
            head.setTextSize(23);
            head.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            head.setShadowLayer(dp(10), 0, 0, 0xCCFF1744);
            FrameLayout bodyBox = new FrameLayout(ctx);
            shadow = new TextView(ctx);
            shadow.setTextColor(0x8800E5FF);
            shadow.setTextSize(12);
            shadow.setTypeface(Typeface.MONOSPACE);
            shadow.setLineSpacing(dp(3), 1f);
            body = new TextView(ctx);
            body.setTextColor(0xFF7CFFB2);
            body.setTextSize(12);
            body.setTypeface(Typeface.MONOSPACE);
            body.setLineSpacing(dp(3), 1f);
            bodyBox.addView(shadow);
            bodyBox.addView(body);
            foot = new TextView(ctx);
            foot.setText("轻触任意位置关闭");
            foot.setTextColor(0x66FFFFFF);
            foot.setTextSize(11);
            count = new TextView(ctx);
            count.setTextSize(88);
            count.setTextColor(0xFFFF1744);
            count.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            count.setShadowLayer(dp(16), 0, 0, 0xFFFF1744);
            count.setGravity(Gravity.CENTER);
            count.setVisibility(View.GONE);
            col.addView(head);
            col.addView(bodyBox);
            col.addView(foot);
            addView(col, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            addView(count, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            fx = new Fx(ctx);
            addView(fx, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lockPending) {
                        long now = System.currentTimeMillis();
                        if (now - lastTap > 450) {
                            lastTap = now;
                            beep();
                            foot.setText("再点一次取消");
                            return;
                        }
                    }
                    ui.post(hideFull);
                }
            });
        }

        private String corruptChars(String s, int n) {
            StringBuilder b = new StringBuilder(s);
            for (int i = 0; i < n; i++) {
                b.setCharAt(rnd.nextInt(b.length()), NOISE.charAt(rnd.nextInt(NOISE.length())));
            }
            return b.toString();
        }

        private String corruptLines(String s) {
            String[] ls = s.split("\n");
            int idx = rnd.nextInt(ls.length);
            StringBuilder b = new StringBuilder(ls[idx]);
            for (int i = 0; i < b.length(); i++) {
                if (rnd.nextInt(3) == 0) b.setCharAt(i, NOISE.charAt(rnd.nextInt(NOISE.length())));
            }
            ls[idx] = b.toString();
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < ls.length; i++) {
                out.append(ls[i]);
                if (i < ls.length - 1) out.append("\n");
            }
            return out.toString();
        }

        private void lockNow() {
            try {
                android.app.admin.DevicePolicyManager dpm =
                        (android.app.admin.DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
                android.content.ComponentName cn =
                        new android.content.ComponentName(OverlayService.this, Admin.class);
                if (dpm != null && dpm.isAdminActive(cn)) {
                    dpm.lockNow();
                    Log.i(TAG, "locked");
                } else {
                    Log.w(TAG, "admin not active");
                }
            } catch (Throwable e) {
                Log.e(TAG, "lock failed", e);
            }
        }

        void cancel() {
            lockPending = false;
        }

        void show(String text, long ms, boolean lock) {
            src = text == null || text.isEmpty() ? defaultTrace() : text;
            shown = 0;
            cd = 3;
            lockPending = lock;
            count.setTextSize(88);
            count.setVisibility(View.GONE);
            body.setText("");
            shadow.setText("");
            h.removeCallbacks(typer);
            h.removeCallbacks(corrupter);
            h.removeCallbacks(shake);
            h.removeCallbacks(countdown);
            h.post(typer);
            h.post(shake);
            fx.kick();
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().alpha(1f).setDuration(140).start();
            if (lock) h.postDelayed(countdown, 1500);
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

    private void playBytes(final byte[] audio) {
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    File f = new File(getCacheDir(), "speak.wav");
                    FileOutputStream fo = new FileOutputStream(f);
                    fo.write(audio);
                    fo.close();
                    if (mp != null) {
                        try { mp.stop(); } catch (Throwable ignored) {}
                        mp.release();
                        mp = null;
                    }
                    mp = new MediaPlayer();
                    mp.setDataSource(f.getPath());
                    mp.prepare();
                    mp.start();
                    Log.i(TAG, "speaking " + audio.length + " bytes");
                } catch (Throwable e) {
                    Log.e(TAG, "play failed", e);
                }
            }
        });
    }

    private class ErrorDialog extends FrameLayout {
        private final TextView title;
        private final TextView msg;
        private final Random rnd = new Random();

        ErrorDialog(Context c) {
            super(c);
            setClickable(true);
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFC8C8C8);
            bg.setCornerRadius(dp(3));
            bg.setStroke(dp(2), 0xFF404040);
            col.setBackground(bg);
            col.setPadding(dp(2), dp(2), dp(2), dp(8));

            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(0xFF000080);
            bar.setBackground(tb);
            bar.setPadding(dp(6), dp(4), dp(3), dp(4));
            title = new TextView(c);
            title.setText("SYSTEM ERROR 0x0000F0F");
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(11);
            title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            TextView x = new TextView(c);
            x.setText("\u00d7");
            x.setTextColor(0xFFFFFFFF);
            x.setTextSize(16);
            x.setPadding(dp(10), 0, dp(4), 0);
            x.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ui.post(hideDialog); }
            });
            bar.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            bar.addView(x);

            msg = new TextView(c);
            msg.setTextColor(0xFF101010);
            msg.setTextSize(13);
            msg.setLineSpacing(dp(2), 1f);
            msg.setPadding(dp(14), dp(14), dp(14), dp(12));
            msg.setMaxLines(6);

            LinearLayout btns = new LinearLayout(c);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setGravity(Gravity.END);
            btns.setPadding(dp(8), 0, dp(8), 0);
            TextView ok = mkBtn(c, "\u786e\u5b9a");
            TextView cancel = mkBtn(c, "\u53d6\u6d88");
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ui.post(hideDialog); }
            });
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ui.post(hideDialog); }
            });
            btns.addView(cancel);
            btns.addView(ok);

            col.addView(bar);
            col.addView(msg);
            col.addView(btns);
            addView(col);

            setOnTouchListener(new View.OnTouchListener() {
                private int startY, downY;
                private int startX, downX;
                private boolean moved;
                @Override public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startY = lpDlg.y; startX = lpDlg.x;
                            downY = (int) e.getRawY(); downX = (int) e.getRawX();
                            moved = false; return true;
                        case MotionEvent.ACTION_MOVE: {
                            int dy = (int) e.getRawY() - downY;
                            int dx = (int) e.getRawX() - downX;
                            if (Math.abs(dy) + Math.abs(dx) > dp(8)) moved = true;
                            lpDlg.y = startY + dy; lpDlg.x = startX + dx;
                            try { wm.updateViewLayout(v, lpDlg); } catch (Exception ignored) {}
                            return true;
                        }
                    }
                    return false;
                }
            });
        }

        private TextView mkBtn(Context c, String s) {
            TextView t = new TextView(c);
            t.setText(s);
            t.setTextColor(0xFF101010);
            t.setTextSize(12);
            t.setPadding(dp(14), dp(8), dp(14), dp(8));
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFFE0E0E0);
            g.setCornerRadius(dp(2));
            g.setStroke(dp(1), 0xFF505050);
            t.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), 0, 0, 0);
            t.setLayoutParams(lp);
            return t;
        }

        void showMsg(String text, long ms) {
            msg.setText(text == null ? "" : text);
            title.setText("SYSTEM ERROR 0x" + String.format("%06X", rnd.nextInt(0xFFFFFF)));
            int maxX = Math.max(dp(20), getResources().getDisplayMetrics().widthPixels - dp(300));
            int maxY = Math.max(dp(120), getResources().getDisplayMetrics().heightPixels - dp(400));
            lpDlg.x = dp(12) + rnd.nextInt(Math.max(1, maxX - dp(12)));
            lpDlg.y = dp(120) + rnd.nextInt(Math.max(1, maxY));
            try { wm.updateViewLayout(this, lpDlg); } catch (Exception ignored) {}
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().alpha(1f).setDuration(120).start();
            buzz("annoyed");
        }
    }

    private class StormScreen extends FrameLayout {
        private final Random rnd = new Random();
        private final java.util.ArrayList<View> items = new java.util.ArrayList<>();
        private int spawned = 0;
        private String msgText = "";

        private final Runnable drop = new Runnable() {
            @Override public void run() {
                if (getVisibility() != VISIBLE) return;
                spawnOne();
                if (spawned < 16) postDelayed(this, 105);
            }
        };

        StormScreen(Context c) {
            super(c);
            setClickable(true);
            setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ui.post(hideStorm); }
            });
        }

        void begin(String text, long ms) {
            msgText = text == null ? "" : text;
            clearAll();
            spawned = 0;
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().alpha(1f).setDuration(100).start();
            removeCallbacks(drop);
            postDelayed(drop, 50);
        }

        void clearAll() {
            removeCallbacks(drop);
            for (View v : items) removeView(v);
            items.clear();
        }

        private TextView label(Context c, String s, int color, int size, boolean bold) {
            TextView t = new TextView(c);
            t.setText(s);
            t.setTextColor(color);
            t.setTextSize(size);
            if (bold) t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            return t;
        }

        private void spawnOne() {
            spawned++;
            int W = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
            int H = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
            int w = dp(250);
            int hh = dp(148);

            FrameLayout d = new FrameLayout(getContext());
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFC8C8C8);
            bg.setCornerRadius(dp(3));
            bg.setStroke(dp(2), 0xFF303030);
            col.setBackground(bg);
            col.setPadding(dp(2), dp(2), dp(2), dp(6));

            LinearLayout bar = new LinearLayout(getContext());
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(0xFF000080);
            bar.setBackground(tb);
            bar.setPadding(dp(6), dp(4), dp(3), dp(4));
            TextView t = label(getContext(), "ERROR 0x" + String.format("%06X", rnd.nextInt(0xFFFFFF)),
                    0xFFFFFFFF, 10, true);
            t.setMaxLines(1);
            TextView x = label(getContext(), "\u00d7", 0xFFFFFFFF, 15, false);
            x.setPadding(dp(8), 0, dp(4), 0);
            bar.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            bar.addView(x);

            TextView m = label(getContext(), msgText, 0xFF101010, 12, false);
            m.setPadding(dp(10), dp(10), dp(10), dp(8));
            m.setMaxLines(4);

            TextView ok = label(getContext(), "\u786e\u5b9a", 0xFF101010, 11, false);
            ok.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable gb = new GradientDrawable();
            gb.setColor(0xFFE0E0E0);
            gb.setCornerRadius(dp(2));
            gb.setStroke(dp(1), 0xFF505050);
            ok.setBackground(gb);
            LinearLayout btnRow = new LinearLayout(getContext());
            btnRow.setGravity(Gravity.END);
            btnRow.setPadding(0, 0, dp(6), 0);
            btnRow.addView(ok);

            col.addView(bar);
            col.addView(m);
            col.addView(btnRow);
            d.addView(col);
            d.setAlpha(0f);
            d.setScaleX(0.92f);
            d.setScaleY(0.92f);

            int x0 = rnd.nextInt(Math.max(1, W - w));
            int y0 = rnd.nextInt(Math.max(1, H - hh));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, hh);
            lp.leftMargin = x0;
            lp.topMargin = y0;
            addView(d, lp);
            items.add(d);
            d.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120).start();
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

    private void pollQueue() {
        while (true) {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:8795/next").openConnection();
                c.setConnectTimeout(1500);
                c.setReadTimeout(1500);
                java.io.InputStream is = c.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int r;
                while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
                is.close();
                String js = new String(bo.toByteArray(), "UTF-8").trim();
                if (js.length() > 2 && js.charAt(0) == '{') {
                    JSONObject o = new JSONObject(js);
                    final String tx = o.optString("text", "");
                    if (tx.length() > 0) {
                        final String md = o.optString("mood", "calm");
                        final long ms = o.optLong("ms", 8000);
                        JSONObject st = o.optJSONObject("style");
                        if (st == null) { st = new JSONObject(); st.put("size", 26); st.put("weight", 700); }
                        reqStyle = st;
                        show(tx, md, ms, false);
                    }
                }
            } catch (Throwable ignored) {}
            try { Thread.sleep(1200); } catch (Throwable ignored) {}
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
            byte[] bb = new byte[Math.max(0, Math.min(len, 4 * 1024 * 1024))];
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
                boolean lock = false;
                try {
                    JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                    text = o.optString("text", "");
                    mood = o.optString("mood", "calm");
                    ms = o.optLong("ms", 4000);
                    lock = o.optBoolean("lock", false);
                    reqX = o.optInt("x", -999);
                    reqY = o.optInt("y", -999);
                    reqSize = o.optInt("size", 0);
                    reqSpeed = o.optInt("speed", 0);
                    reqHold = o.optBoolean("hold", false);
                    reqStyle = o.optJSONObject("style");
                    reqScript = null;
                    try { org.json.JSONArray sa = o.optJSONArray("script"); if (sa != null) { reqScript = new java.util.ArrayList<String>(); for (int si = 0; si < sa.length(); si++) reqScript.add(sa.optString(si, "")); } } catch (Throwable ignored) {}
                } catch (Throwable e) {
                    Log.e(TAG, "bad json", e);
                }
                if (!text.isEmpty()) show(text, mood, ms, lock);
                out = "{\"ok\":true}";
            } else if (path.startsWith("/dump")) {
                out = (A11y.I == null) ? "{\"ok\":false,\"nodes\":[]}" : A11y.LAST;
            } else if (path.startsWith("/drag")) {
                int x1 = 0, y1 = 0, x2 = 0, y2 = 0, ms = 900, holdMs = 620;
                try {
                    JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                    x1 = o.optInt("x1"); y1 = o.optInt("y1");
                    x2 = o.optInt("x2"); y2 = o.optInt("y2");
                    ms = o.optInt("ms", 900);
                    holdMs = o.optInt("hold", 620);
                } catch (Throwable ignored) {}
                boolean ok = A11y.I != null && A11y.I.drag(x1, y1, x2, y2, ms, holdMs);
                out = "{\"ok\":" + ok + "}";
            } else if (path.startsWith("/tap")) {
                int tx = 0, ty = 0;
                try {
                    JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                    tx = o.optInt("x"); ty = o.optInt("y");
                } catch (Throwable ignored) {}
                boolean ok = A11y.I != null && A11y.I.tap(tx, ty);
                out = "{\"ok\":" + ok + "}";
            } else if (path.startsWith("/error")) {
                show("", "error", 12000, true);
                out = "{\"ok\":true}";
            } else if (path.startsWith("/speak")) {
                byte[] audio = new byte[off];
                System.arraycopy(bb, 0, audio, 0, off);
                if (off > 44) playBytes(audio);
                out = "{\"ok\":true}";
            } else if (path.startsWith("/notifs")) {
                out = NotifSvc.dumpJson();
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
