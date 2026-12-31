package com.fish.shot;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Screen recorder running in the Shizuku user-service process (shell user).
 * Adapted from Secure Snap's RecorderService (sazenlabs/secure-snap, GPL-3.0):
 * grab frames through system_server including secure layers, encode H.264 MP4.
 */
public class RecordHelper extends IRecord.Stub {
    private volatile boolean stopAsked = false;
    private volatile String phase = "idle";
    private volatile String detail = "";
    private volatile int frames = 0;
    private Thread worker;

    @Override
    public void destroy() {
        stopAsked = true;
        System.exit(0);
    }

    @Override
    public synchronized String startRecord(String path, int fps) {
        if ("recording".equals(phase)) return "already";
        stopAsked = false;
        frames = 0;
        detail = "";
        phase = "recording";
        worker = new Thread(() -> run(path, Math.max(10, Math.min(30, fps))), "recorder");
        worker.start();
        return "ok";
    }

    @Override
    public String stopRecord() {
        stopAsked = true;
        Thread w = worker;
        if (w != null) {
            try { w.join(8000); } catch (InterruptedException ignored) {}
        }
        return phase + "|" + frames + "|" + detail;
    }

    private void run(String path, int fps) {
        Encoder encoder = null;
        boolean saved = false;
        WindowReports reports = new WindowReports();
        try {
            exemptHiddenApis();
            Screen screen = new Screen();
            long nextDue = System.nanoTime();
            int failures = 0;
            while (!stopAsked) {
                long wait = nextDue - System.nanoTime();
                if (wait > 0) {
                    Thread.sleep(Math.max(1, Math.min(100, wait / 1_000_000)));
                    continue;
                }
                nextDue = Math.max(nextDue + 1_000_000_000L / fps, System.nanoTime());
                HardwareBuffer buffer;
                try {
                    buffer = screen.grab(() -> stopAsked);
                    if (buffer == null) break;
                } catch (Exception e) {
                    detail = String.valueOf(e.getMessage());
                    if (++failures > 3) break;
                    continue;
                }
                failures = 0;
                try {
                    if ((buffer.getUsage() & HardwareBuffer.USAGE_PROTECTED_CONTENT) != 0) {
                        detail = "protected";
                        break;
                    }
                    if (encoder == null) encoder = new Encoder(path, buffer.getWidth(), buffer.getHeight(), fps);
                    encoder.draw(buffer);
                    frames++;
                } finally {
                    buffer.close();
                }
            }
        } catch (Throwable e) {
            detail = String.valueOf(e.getMessage());
        } finally {
            try {
                if (encoder != null) saved = encoder.finish();
            } catch (Throwable e) {
                detail = String.valueOf(e.getMessage());
            }
            phase = saved ? "done" : "failed";
            reports.stopAfter(5000);
        }
    }

    private void exemptHiddenApis() {
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Object runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null);
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", String[].class)
                    .invoke(runtime, (Object) new String[]{"Landroid/window/", "Landroid/view/", "Landroid/os/"});
        } catch (Exception ignored) {}
    }

    /** Keeps system_server collecting captured pictures so memory does not pile up. */
    private static class WindowReports {
        private volatile long deadline = Long.MAX_VALUE;
        private volatile Process process;

        WindowReports() {
            Thread t = new Thread(() -> {
                File nowhere = new File("/dev/null");
                while (System.currentTimeMillis() < deadline) {
                    long began = System.currentTimeMillis();
                    try {
                        Process running = new ProcessBuilder("dumpsys", "window", "windows")
                                .redirectOutput(nowhere).redirectError(nowhere).start();
                        process = running;
                        if (!running.waitFor(5, TimeUnit.SECONDS)) running.destroyForcibly();
                    } catch (Exception ignored) {}
                    if (System.currentTimeMillis() - began < 20) {
                        try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                    }
                }
            }, "recorder-reports");
            t.setDaemon(true);
            t.start();
        }

        void stopAfter(long millis) {
            deadline = Math.min(deadline, System.currentTimeMillis() + millis);
        }
    }

    private interface StopCheck { boolean stop(); }

    private static class Mailbox {
        private final CountDownLatch done = new CountDownLatch(1);
        private HardwareBuffer buffer;
        private Throwable error;
        private boolean closed = false;

        synchronized void deliver(HardwareBuffer b, Throwable e) {
            if (closed || done.getCount() == 0) {
                if (b != null) b.close();
                return;
            }
            buffer = b;
            error = e;
            done.countDown();
        }

        boolean await(long millis, StopCheck stop) throws InterruptedException {
            long end = System.currentTimeMillis() + millis;
            while (!done.await(20, TimeUnit.MILLISECONDS)) {
                if (stop.stop() || System.currentTimeMillis() >= end) break;
            }
            synchronized (this) {
                boolean answered = done.getCount() == 0;
                if (!answered) closed = true;
                return answered;
            }
        }

        synchronized HardwareBuffer take() throws Exception {
            if (buffer != null) return buffer;
            if (error instanceof Exception) throw (Exception) error;
            throw new IllegalStateException("系统没返回画面");
        }
    }

    private static class Screen {
        private final Object windowManager;
        private final Method method;
        private final Object params;
        private final Class<?> callbackClass;
        private final Parcelable.Creator<?> creator;
        private final Method getBuffer;

        Screen() throws Exception {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "window");
            windowManager = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            Method modern = null;
            for (Method m : windowManager.getClass().getMethods()) {
                if (m.getName().equals("screenCapture") && m.getParameterCount() == 2) { modern = m; break; }
            }
            if (modern == null) throw new IllegalStateException("这个安卓版本不支持录屏截法");
            method = modern;
            java.lang.reflect.Constructor<?> ctor = Class.forName("android.window.ScreenCapture$ScreenCaptureParams")
                    .getDeclaredConstructor(int.class, int.class, int.class, int.class, int.class,
                            boolean.class, boolean.class, boolean.class);
            ctor.setAccessible(true);
            params = ctor.newInstance(0, 1, PixelFormat.RGBA_8888, 0, 1, false, true, false);
            callbackClass = Class.forName("android.window.IScreenCaptureCallback");
            Class<?> resultClass = Class.forName("android.window.ScreenCapture$ScreenCaptureResult");
            creator = (Parcelable.Creator<?>) resultClass.getField("CREATOR").get(null);
            getBuffer = resultClass.getMethod("getHardwareBuffer");
        }

        HardwareBuffer grab(StopCheck stop) throws Exception {
            Mailbox box = new Mailbox();
            Callback binder = new Callback(box, creator, getBuffer);
            Object callback = Proxy.newProxyInstance(
                    callbackClass.getClassLoader(),
                    new Class<?>[]{callbackClass},
                    (proxy, m, a) -> m.getName().equals("asBinder") ? binder : null);
            method.invoke(windowManager, params, callback);
            if (box.await(5000, stop)) return box.take();
            if (stop.stop()) return null;
            throw new IllegalStateException("系统没回应录屏截取");
        }

        private static class Callback extends Binder {
            private static final String DESCRIPTOR = "android.window.IScreenCaptureCallback";
            private final Mailbox box;
            private final Parcelable.Creator<?> creator;
            private final Method getBuffer;

            Callback(Mailbox box, Parcelable.Creator<?> creator, Method getBuffer) {
                this.box = box;
                this.creator = creator;
                this.getBuffer = getBuffer;
                attachInterface(null, DESCRIPTOR);
            }

            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != 1 && code != 2) {
                    try { return super.onTransact(code, data, reply, flags); }
                    catch (Exception e) { return false; }
                }
                try {
                    data.enforceInterface(DESCRIPTOR);
                    if (code == 1) {
                        Object result = data.readTypedObject(creator);
                        HardwareBuffer buffer = (HardwareBuffer) getBuffer.invoke(result);
                        box.deliver(buffer, null);
                    } else {
                        box.deliver(null, new IllegalStateException("截取失败，错误码 " + data.readInt()));
                    }
                } catch (Exception e) {
                    box.deliver(null, e);
                }
                return true;
            }
        }
    }

    private static class Encoder {
        private final MediaCodec codec;
        private final android.view.Surface surface;
        private final MediaMuxer muxer;
        private final int width;
        private final int height;
        private final Rect target = new Rect();
        private final Thread drain;
        private volatile boolean abandoned = false;
        private volatile boolean muxing = false;
        private volatile int written = 0;
        private volatile Throwable error;

        Encoder(String path, int screenWidth, int screenHeight, int rate) throws Exception {
            int widest = Math.min(1080, screenWidth);
            MediaCodec chosen = null;
            int w = 0, h = 0;
            Exception failure = null;
            int[] candidates = {widest, 720, 540, 480};
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            for (int wanted : candidates) {
                if (wanted > widest || !seen.add(wanted)) continue;
                int cw = wanted / 16 * 16;
                int ch = (int) ((long) screenHeight * cw / screenWidth) / 16 * 16;
                MediaFormat format = MediaFormat.createVideoFormat("video/avc", cw, ch);
                format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                format.setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000);
                format.setInteger(MediaFormat.KEY_FRAME_RATE, rate);
                format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                MediaCodec candidate = MediaCodec.createEncoderByType("video/avc");
                try {
                    candidate.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    chosen = candidate;
                    w = cw; h = ch;
                    break;
                } catch (Exception e) {
                    failure = e;
                    candidate.release();
                }
            }
            if (chosen == null) throw new IllegalStateException("没有可用的视频编码器：" + failure);
            codec = chosen;
            width = w;
            height = h;
            surface = codec.createInputSurface();
            codec.start();
            muxer = new MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            drain = new Thread(this::drainLoop, "recorder-drain");
            drain.setDaemon(true);
            drain.start();
        }

        void draw(HardwareBuffer buffer) {
            if (error != null) throw new IllegalStateException("视频编码失败：" + error.getMessage());
            Bitmap bitmap = Bitmap.wrapHardwareBuffer(buffer, null);
            if (bitmap == null) throw new IllegalStateException("画面包装失败");
            try {
                float scale = Math.min((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight());
                int w = (int) (bitmap.getWidth() * scale);
                int h = (int) (bitmap.getHeight() * scale);
                if (width - w < 16) w = width;
                if (height - h < 16) h = height;
                target.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2);
                Canvas canvas = surface.lockHardwareCanvas();
                try {
                    canvas.drawColor(Color.BLACK);
                    canvas.drawBitmap(bitmap, null, target, null);
                } finally {
                    surface.unlockCanvasAndPost(canvas);
                }
            } finally {
                bitmap.recycle();
            }
        }

        private void drainLoop() {
            try {
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                int track = -1;
                while (!abandoned) {
                    int index = codec.dequeueOutputBuffer(info, 100_000);
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        muxing = true;
                    } else if (index >= 0) {
                        java.nio.ByteBuffer data = codec.getOutputBuffer(index);
                        if (info.size > 0 && muxing
                                && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            muxer.writeSampleData(track, data, info);
                            written++;
                        }
                        codec.releaseOutputBuffer(index, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                    }
                }
            } catch (Exception e) {
                error = e;
            }
        }

        boolean finish() throws Exception {
            try { codec.signalEndOfInputStream(); } catch (Exception ignored) {}
            drain.join(5000);
            if (drain.isAlive()) {
                abandoned = true;
                drain.join(1000);
            }
            boolean complete = false;
            if (muxing && written > 0) {
                try { muxer.stop(); complete = true; } catch (Exception e) { error = e; }
            }
            try { muxer.release(); } catch (Exception ignored) {}
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            surface.release();
            return complete;
        }
    }
}
