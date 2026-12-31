package com.fish.shot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import rikka.shizuku.Shizuku;

public class ShotService extends Service {
    public static final String ACTION_TOGGLE_RECORD = "com.fish.shot.TOGGLE_RECORD";
    private static volatile boolean recordingState = false;

    public static boolean isRecording() { return recordingState; }
    private WindowManager wm;
    private LinearLayout panel;
    private IconView shotBtn;
    private IconView recBtn;
    private boolean busy = false;
    private boolean recording = false;
    private String recordName;
    private String recordTmp;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationChannel ch = new NotificationChannel("shot", "截屏", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, "shot")
                .setContentTitle("FishBox")
                .setContentText("悬浮窗运行中，点相机截图，点圆点录屏")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .build();
        startForeground(1, n);
        if (panel == null) showPanel();
        if (intent != null && ACTION_TOGGLE_RECORD.equals(intent.getAction())) {
            toggleRecord();
        } else if (panel != null && !recording) {
            // Started from the app: bring the panel back.
            panel.setVisibility(View.VISIBLE);
        }
        return START_STICKY;
    }

    /** Icon drawn with code: 0 = camera, 1 = record dot, 2 = stop square. */
    private class IconView extends View {
        int kind;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(int kind) {
            super(ShotService.this);
            this.kind = kind;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f;
            // glassy dark circle background
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xB31C1C1E);
            c.drawCircle(cx, cy, r - 2, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            paint.setColor(0x33FFFFFF);
            c.drawCircle(cx, cy, r - 2, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            float u = r / 28f; // design unit, icon designed on 56dp circle
            if (kind == 0) {
                // camera body
                RectF body = new RectF(cx - 15 * u, cy - 9 * u, cx + 15 * u, cy + 11 * u);
                c.drawRoundRect(body, 4 * u, 4 * u, paint);
                // top bump
                RectF bump = new RectF(cx - 6 * u, cy - 13 * u, cx + 6 * u, cy - 8 * u);
                c.drawRoundRect(bump, 2 * u, 2 * u, paint);
                // lens cutout
                paint.setColor(0xFF1C1C1E);
                c.drawCircle(cx, cy + 1 * u, 6.5f * u, paint);
                paint.setColor(Color.WHITE);
                c.drawCircle(cx, cy + 1 * u, 3.5f * u, paint);
                // flash dot
                c.drawCircle(cx + 10.5f * u, cy - 4.5f * u, 1.8f * u, paint);
            } else if (kind == 1) {
                // record: white ring + red dot
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3f * u);
                c.drawCircle(cx, cy, 12 * u, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFF3B30);
                c.drawCircle(cx, cy, 7 * u, paint);
            } else {
                // stop: white ring + red square
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3f * u);
                c.drawCircle(cx, cy, 12 * u, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFF3B30);
                RectF sq = new RectF(cx - 6 * u, cy - 6 * u, cx + 6 * u, cy + 6 * u);
                c.drawRoundRect(sq, 2 * u, 2 * u, paint);
            }
        }
    }

    private void showPanel() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        float d = getResources().getDisplayMetrics().density;
        int btn = (int) (52 * d);
        int gap = (int) (8 * d);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        shotBtn = new IconView(0);
        recBtn = new IconView(1);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(btn, btn);
        bp.bottomMargin = gap;
        panel.addView(shotBtn, bp);
        panel.addView(recBtn, new LinearLayout.LayoutParams(btn, btn));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = (int) (12 * d);
        lp.y = (int) (300 * d);

        View.OnTouchListener dragOrTap = new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean moved;
            long downTime;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = lp.x; startY = lp.y;
                        moved = false;
                        downTime = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - downX);
                        int dy = (int) (e.getRawY() - downY);
                        if (Math.abs(dx) > 14 || Math.abs(dy) > 14) moved = true;
                        if (moved) {
                            lp.x = startX + dx;
                            lp.y = startY + dy;
                            wm.updateViewLayout(panel, lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && System.currentTimeMillis() - downTime < 600) {
                            if (v == shotBtn) capture();
                            else {
                                // Flip the icon right away so the tap is visible,
                                // even while the recorder is still starting/stopping.
                                recBtn.kind = recording ? 1 : 2;
                                recBtn.invalidate();
                                toggleRecord();
                            }
                        }
                        return true;
                }
                return false;
            }
        };
        shotBtn.setOnTouchListener(dragOrTap);
        recBtn.setOnTouchListener(dragOrTap);
        wm.addView(panel, lp);
    }

    private ICapture helper;
    private final Object helperLock = new Object();

    private ICapture connectHelper() throws Exception {
        synchronized (helperLock) {
            if (helper != null) return helper;
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final ICapture[] box = new ICapture[1];
            ServiceConnection conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder service) {
                    box[0] = ICapture.Stub.asInterface(service);
                    latch.countDown();
                }
                @Override public void onServiceDisconnected(ComponentName name) {
                    synchronized (helperLock) { helper = null; }
                }
            };
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(getPackageName(), CaptureHelper.class.getName()))
                    .daemon(false).processNameSuffix("capture").version(3);
            Shizuku.bindUserService(args, conn);
            if (!latch.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("连不上 Shizuku 服务，确认 Shizuku 在运行");
            }
            helper = box[0];
            return helper;
        }
    }

    private void capture() {
        if (busy) return;
        busy = true;
        panel.setVisibility(View.INVISIBLE);
        new Thread(() -> {
            String msg;
            try {
                Thread.sleep(250);
                String name = "shot_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";
                ParcelFileDescriptor pfd = connectHelper().capture();
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                    saveStreamToGallery(in, name, true);
                }
                msg = "截好了，存在相册 Pictures/FishBox";
            } catch (Exception ex) {
                String m = ex.getMessage();
                msg = "截图失败：" + (m != null ? m : ex.toString());
            }
            final String m = msg;
            panel.post(() -> {
                panel.setVisibility(View.VISIBLE);
                busy = false;
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private IRecord recorder;
    private final Object recorderLock = new Object();

    private IRecord connectRecorder() throws Exception {
        synchronized (recorderLock) {
            if (recorder != null) return recorder;
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final IRecord[] box = new IRecord[1];
            ServiceConnection conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder service) {
                    box[0] = IRecord.Stub.asInterface(service);
                    latch.countDown();
                }
                @Override public void onServiceDisconnected(ComponentName name) {
                    synchronized (recorderLock) { recorder = null; }
                }
            };
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(getPackageName(), RecordHelper.class.getName()))
                    .daemon(false).processNameSuffix("record").version(1);
            Shizuku.bindUserService(args, conn);
            if (!latch.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("连不上 Shizuku 录屏服务，确认 Shizuku 在运行");
            }
            recorder = box[0];
            return recorder;
        }
    }

    private void toggleRecord() {
        if (busy) return;
        busy = true;
        new Thread(() -> {
            String msg;
            try {
                if (!recording) {
                    recordName = "rec_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
                    recordTmp = "/data/local/tmp/" + recordName;
                    int fps = getSharedPreferences("fishbox", MODE_PRIVATE).getInt("record_fps", 15);
                    String r = connectRecorder().startRecord(recordTmp, fps);
                    if ("ok".equals(r) || "already".equals(r)) {
                        recording = true;
                        recordingState = true;
                        msg = "开始录屏，下拉快捷栏点录屏停止";
                    } else {
                        msg = "录屏启动失败：" + r;
                    }
                } else {
                    String r = connectRecorder().stopRecord();
                    recording = false;
                    recordingState = false;
                    if (r != null && r.startsWith("done")) {
                        Thread.sleep(600);
                        File f = new File(recordTmp);
                        if (f.exists() && f.length() > 0) {
                            try (InputStream in = new FileInputStream(f)) {
                                saveStreamToGallery(in, recordName, false);
                            }
                            f.delete();
                            msg = "录好了，存在相册 Movies/FishBox";
                        } else {
                            msg = "录屏文件是空的，这台可能不让录受保护页面";
                        }
                    } else {
                        msg = "录屏没存上：" + r;
                    }
                }
            } catch (Exception ex) {
                String m = ex.getMessage();
                msg = "录屏失败：" + (m != null ? m : ex.toString());
                recording = false;
                recordingState = false;
            }
            final String m = msg;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                recBtn.kind = recording ? 2 : 1;
                recBtn.invalidate();
                // Hide the whole panel while recording so it never shows
                // in the video, and keep it hidden after stopping.
                // Bring it back from the app's start button.
                if (recording) panel.setVisibility(View.GONE);
                RecordTileService.refresh(this);
                busy = false;
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void saveStreamToGallery(InputStream in, String name, boolean image) throws Exception {
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, image ? "image/png" : "video/mp4");
        if (Build.VERSION.SDK_INT >= 29) {
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (image ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_MOVIES) + "/FishBox");
        }
        Uri collection = image
                ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Uri uri = getContentResolver().insert(collection, cv);
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
        }
    }

    @Override
    public void onDestroy() {
        if (panel != null && wm != null) {
            wm.removeView(panel);
            panel = null;
        }
        super.onDestroy();
    }
}
