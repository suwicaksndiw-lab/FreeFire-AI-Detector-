package com.freefire.aidetector;

import android.app.*;
import android.content.pm.ServiceInfo;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class CaptureService extends Service {
    private static final String CHANNEL = "ff_detector";
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler handler;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private long lastFrame = 0;
    private String apiKey = "";

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Enemy detection", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        apiKey = intent.getStringExtra("apiKey");
        Notification n = new Notification.Builder(this, CHANNEL).setContentTitle("FreeFire AI Detector").setContentText("กำลังตรวจจับ Enemy").setSmallIcon(android.R.drawable.ic_menu_view).build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(7, n);
        }
        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data = intent.getParcelableExtra("data");
        MediaProjectionManager m = (MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = m.getMediaProjection(resultCode, data);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, new Handler(Looper.getMainLooper()));
        thread = new HandlerThread("screen-capture"); thread.start(); handler = new Handler(thread.getLooper());
        reader = ImageReader.newInstance(640, 360, android.graphics.PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            Image image = r.acquireLatestImage();
            if (image == null) return;
            long now = System.currentTimeMillis();
            if (now - lastFrame < 500 || !busy.compareAndSet(false, true)) { image.close(); return; }
            lastFrame = now;
            try {
                Image.Plane plane = image.getPlanes()[0];
                ByteBuffer buffer = plane.getBuffer();
                int pixelStride = plane.getPixelStride(), rowStride = plane.getRowStride();
                int rowPadding = rowStride - pixelStride * 640;
                Bitmap padded = Bitmap.createBitmap(640 + rowPadding / pixelStride, 360, Bitmap.Config.ARGB_8888);
                padded.copyPixelsFromBuffer(buffer);
                Bitmap frame = Bitmap.createBitmap(padded, 0, 0, 640, 360);
                padded.recycle(); image.close();
                network.execute(() -> { try { sendFrame(frame); } finally { frame.recycle(); busy.set(false); } });
            } catch (Exception e) { image.close(); busy.set(false); }
        }, handler);
        display = projection.createVirtualDisplay("FFDetector", 640, 360, getResources().getDisplayMetrics().densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);
        return START_NOT_STICKY;
    }

    private void sendFrame(Bitmap bitmap) {
        HttpURLConnection conn = null;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 75, out);
            String encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            URL url = new URL("https://serverless.roboflow.com/freefire-enemy-detection/1?api_key=" + URLEncoder.encode(apiKey, "UTF-8") + "&confidence=40&overlap=30");
            conn = (HttpURLConnection)url.openConnection();
            conn.setRequestMethod("POST"); conn.setConnectTimeout(10000); conn.setReadTimeout(15000);
            conn.setDoOutput(true); conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            // Roboflow Hosted API รับภาพแบบ Base64 เป็น raw request body ไม่ใช่ JSON object
            try (OutputStream os = conn.getOutputStream()) { os.write(encoded.getBytes("UTF-8")); }
            int code = conn.getResponseCode();
            InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) throw new IOException("HTTP " + code + " (empty response)");
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            try (InputStream input = is) {
                byte[] b = new byte[4096]; int n;
                while ((n = input.read(b)) > 0) response.write(b, 0, n);
            }
            String responseText = response.toString("UTF-8");
            if (code < 200 || code >= 300) {
                String detail = responseText.length() > 140 ? responseText.substring(0, 140) : responseText;
                throw new IOException("HTTP " + code + ": " + detail);
            }
            JSONObject json = new JSONObject(responseText);
            JSONArray predictions = json.optJSONArray("predictions");
            int count = predictions == null ? 0 : predictions.length();
            String targetText = "ยังไม่พบศัตรู";
            String confidenceText = "";
            if (predictions != null && count > 0) {
                // เลือกกรอบศัตรูที่มี confidence สูงสุด แล้วประมาณจุดหัวจากขอบบนของกรอบ
                JSONObject best = null;
                double bestConfidence = -1;
                for (int i = 0; i < count; i++) {
                    JSONObject candidate = predictions.optJSONObject(i);
                    if (candidate == null) continue;
                    double confidence = candidate.optDouble("confidence", 0);
                    if (confidence > bestConfidence) {
                        bestConfidence = confidence;
                        best = candidate;
                    }
                }
                if (best != null) {
                    double centerX = best.optDouble("x", 0);
                    double centerY = best.optDouble("y", 0);
                    double boxHeight = best.optDouble("height", 0);
                    // Roboflow ส่งพิกัดเป็นจุดกึ่งกลางกรอบ; จุดนี้เป็นเพียงค่าประมาณ ไม่ใช่การตรวจจับศีรษะจริง
                    int headX = (int)Math.round(centerX);
                    int headY = (int)Math.max(0, Math.round(centerY - boxHeight * 0.38));
                    targetText = "จุดเล็งโดยประมาณ: " + headX + ", " + headY;
                    confidenceText = " • มั่นใจ " + Math.round(bestConfidence * 100) + "%";
                }
            }
            NotificationManager nm = getSystemService(NotificationManager.class);
            Notification notification = new Notification.Builder(this, CHANNEL).setContentTitle("FreeFire AI Detector").setContentText("พบ Enemy: " + count + " • " + targetText + confidenceText).setSmallIcon(android.R.drawable.ic_menu_view).build();
            nm.notify(7, notification);
        } catch (Exception error) {
            String detail = error.getMessage();
            if (detail == null || detail.trim().isEmpty()) detail = error.getClass().getSimpleName();
            if (detail.length() > 110) detail = detail.substring(0, 110);
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(7, new Notification.Builder(this, CHANNEL).setContentTitle("FreeFire AI Detector • API error").setContentText(detail).setSmallIcon(android.R.drawable.ic_menu_view).build());
        } finally { if (conn != null) conn.disconnect(); }
    }

    @Override public void onDestroy() {
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) projection.stop();
        if (thread != null) thread.quitSafely();
        network.shutdownNow();
        stopForeground(true);
        super.onDestroy();
    }
    @Override public android.os.IBinder onBind(Intent intent) { return null; }
}
