package com.freefire.aidetector;

import android.app.*;
import android.content.*;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_CAPTURE = 41;
    private static final int REQ_NOTIFICATIONS = 42;
    private EditText apiKey;
    private TextView status;
    private Button start;
    private boolean running = false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF101820);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 36, 28, 24);
        root.setBackgroundColor(0xFF101820);
        setContentView(root);

        TextView title = new TextView(this);
        title.setText("FREE FIRE AI DETECTOR");
        title.setTextColor(0xFFFFFFFF); title.setTextSize(23); title.setTypeface(null, 1);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Roboflow Enemy Detection • 640×360 • 2 FPS");
        sub.setTextColor(0xFFB0BEC5); sub.setPadding(0, 8, 0, 24); root.addView(sub);

        apiKey = new EditText(this);
        apiKey.setSingleLine(true); apiKey.setHint("ใส่ Roboflow API Key");
        apiKey.setTextColor(0xFFFFFFFF); apiKey.setHintTextColor(0xFF90A4AE);
        apiKey.setInputType( android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        apiKey.setText(getPreferences(0).getString("api_key", ""));
        root.addView(apiKey, new LinearLayout.LayoutParams(-1, -2));

        Button save = new Button(this); save.setText("บันทึก API Key");
        root.addView(save);
        save.setOnClickListener(v -> {
            String key = apiKey.getText().toString().trim();
            if (key.isEmpty()) { status.setText("กรุณาใส่ API Key ก่อน"); return; }
            getPreferences(0).edit().putString("api_key", key).apply();
            status.setText("บันทึก API Key ในเครื่องแล้ว");
        });

        start = new Button(this); start.setText("เริ่มตรวจจับ");
        root.addView(start);
        start.setOnClickListener(v -> {
            if (running) { stopService(new Intent(this, CaptureService.class)); running = false; start.setText("เริ่มตรวจจับ"); status.setText("หยุดตรวจจับแล้ว"); return; }
            String key = apiKey.getText().toString().trim();
            if (key.isEmpty()) { status.setText("ใส่ API Key ก่อนเริ่ม"); return; }
            getPreferences(0).edit().putString("api_key", key).apply();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
                return;
            }
            requestCapturePermission();
        });

        status = new TextView(this);
        status.setText("สถานะ: พร้อมใช้งาน");
        status.setTextColor(0xFF80CBC4); status.setTextSize(16); status.setPadding(0, 24, 0, 0);
        root.addView(status);
        TextView note = new TextView(this);
        note.setText("\nแอปจะไม่แสดงกรอบทับเกม และไม่บันทึกภาพลงเครื่อง\nรุ่นโมเดล: freefire-enemy-detection/1");
        note.setTextColor(0xFF90A4AE); root.addView(note);
    }

    private void requestCapturePermission() {
        MediaProjectionManager manager = (MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            requestCapturePermission();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            Intent service = new Intent(this, CaptureService.class);
            service.putExtra("resultCode", resultCode);
            service.putExtra("data", data);
            service.putExtra("apiKey", apiKey.getText().toString().trim());
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
            running = true; start.setText("หยุดตรวจจับ"); status.setText("กำลังจับภาพหน้าจอและตรวจจับ Enemy");
            launchFreeFire();
        } else if (requestCode == REQ_CAPTURE) status.setText("ยกเลิกการอนุญาตจับภาพหน้าจอ");
    }

    private void launchFreeFire() {
        String[] packages = {"com.dts.freefireth", "com.dts.freefiremax"};
        for (String pkg : packages) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) { startActivity(launch); return; }
        }
        status.setText("เริ่มตรวจจับแล้ว แต่ไม่พบ Free Fire ที่ติดตั้งไว้ เปิดเกมเองได้เลย");
    }
}
