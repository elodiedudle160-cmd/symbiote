package com.sym.overlay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#0B0B0F"));
        int p = dp(24);
        root.setPadding(p, p, p, p);

        TextView t = new TextView(this);
        t.setText("Symbiote\n浮层卡片服务 · 端口 " + OverlayService.PORT);
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, dp(28));
        root.addView(t);

        Button perm = new Button(this);
        perm.setText("1 · 给悬浮窗权限");
        perm.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });
        root.addView(perm);

        Button start = new Button(this);
        start.setText("2 · 启动服务");
        start.setOnClickListener(v -> {
            startForegroundService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "已启动，等 8767 的消息", Toast.LENGTH_SHORT).show();
        });
        root.addView(start);

        Button test = new Button(this);
        test.setText("3 · 试一张卡");
        test.setOnClickListener(v -> {
            Intent i = new Intent(this, OverlayService.class);
            i.setAction("TEST");
            startForegroundService(i);
        });
        root.addView(test);

        if (getIntent() != null && getIntent().getBooleanExtra("autostart", false)) {
            startForegroundService(new Intent(this, OverlayService.class));
            finish();
            return;
        }

        Button batt = new Button(this);
        batt.setText("4 · 允许后台常驻");
        batt.setOnClickListener(v -> {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        root.addView(batt);

        setContentView(root);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
