package com.fish.shot;

import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs in the Shizuku user-service process as the shell user. Capture logic adapted
 * from Secure Snap (sazenlabs/secure-snap, GPL-3.0): on Android 14+ ask system_server
 * to capture including secure layers, so FLAG_SECURE windows are not blacked out.
 */
public class CaptureHelper extends ICapture.Stub {

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public ParcelFileDescriptor capture() {
        Bitmap bitmap;
        try {
            bitmap = Build.VERSION.SDK_INT >= 34 ? captureWithScreenCapture() : captureWithSurfaceControl();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("截图失败：" + e.getTargetException());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("这个安卓版本找不到截图接口：" + e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("截图失败：" + e.getMessage());
        }
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
            final Bitmap bmp = bitmap;
            new Thread(() -> {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw new IllegalStateException("图片编码失败");
                    }
                } catch (Exception e) {
                    try { pipe[1].closeWithError(String.valueOf(e.getMessage())); } catch (Exception ignored) {}
                } finally {
                    bmp.recycle();
                }
            }, "shot-writer").start();
            return pipe[0];
        } catch (Exception e) {
            bitmap.recycle();
            throw new IllegalStateException("截图失败：" + e.getMessage());
        }
    }


    private Process recordProc;

    @Override
    public synchronized String startRecord(String path) {
        if (recordProc != null && recordProc.isAlive()) return "already";
        try {
            recordProc = new ProcessBuilder("screenrecord", "--bit-rate", "8000000", path)
                    .redirectErrorStream(true).start();
            Thread.sleep(400);
            if (!recordProc.isAlive()) {
                String out = new String(recordProc.getInputStream().readAllBytes());
                recordProc = null;
                return "fail:" + out.trim();
            }
            return "ok";
        } catch (Exception e) {
            recordProc = null;
            return "fail:" + e.getMessage();
        }
    }

    @Override
    public synchronized String stopRecord() {
        if (recordProc == null) return "none";
        try {
            // screenrecord finalizes the mp4 on SIGINT; destroy() sends SIGTERM which also works on most builds.
            int pid = (int) recordProc.getClass().getMethod("pid").invoke(recordProc);
            android.os.Process.sendSignal(pid, 2);
            boolean done = recordProc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            if (!done) {
                recordProc.destroy();
                recordProc.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
            }
            recordProc = null;
            return "ok";
        } catch (Exception e) {
            recordProc = null;
            return "fail:" + e.getMessage();
        }
    }

    private static class CaptureRefused extends IllegalStateException {
        CaptureRefused() { super(REFUSED_MESSAGE); }
    }

    private static final String REFUSED_MESSAGE =
            "手机系统拒绝截这个受保护页面。小米 HyperOS 会拦这一层，换截法也绕不过。";
    private static final String INTERNAL_CLASS = "android.window.ScreenCaptureInternal";
    private static final String PARAMS_CLASS = "android.window.ScreenCapture$ScreenCaptureParams";
    private static final long QUICK_WAIT_MS = 3000L;

    private Bitmap captureWithScreenCapture() throws Exception {
        exemptHiddenApis();
        Class<?> screenCapture = Class.forName("android.window.ScreenCapture");

        Object params = null;
        try { params = buildParams(); } catch (Exception ignored) {}
        if (params != null && hasScreenCaptureBinder()) {
            return captureWithCallback(params);
        }
        boolean hasInternal = false;
        try { Class.forName(INTERNAL_CLASS); hasInternal = true; } catch (Exception ignored) {}
        if (hasInternal) {
            return captureWithInternalApi();
        }
        if (params != null) {
            return captureWithParamsApi(screenCapture, params);
        }
        Object listener = createCaptureListener(screenCapture);
        Object args = buildCaptureArgs();
        Object buffer;
        try {
            buffer = captureThroughWindowManager(args, listener);
        } catch (CaptureRefused e) {
            throw e;
        } catch (Exception e) {
            buffer = null;
        }
        if (buffer == null) {
            try {
                buffer = captureDirect(screenCapture, args, listener);
            } catch (CaptureRefused e) {
                throw e;
            } catch (Exception ignored) {}
        }
        if (buffer == null) {
            throw new IllegalStateException("系统没返回截图（屏幕可能锁了或熄了）");
        }
        return toSoftwareBitmap(buffer);
    }

    private Object buildParams() throws ReflectiveOperationException {
        Class<?> paramsClass = Class.forName(PARAMS_CLASS);
        java.lang.reflect.Constructor<?> ctor = paramsClass.getDeclaredConstructor(
                int.class, int.class, int.class, int.class, int.class,
                boolean.class, boolean.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(
                0, 1, PixelFormat.RGBA_8888, 0, 1, false, true, true);
    }

    private boolean hasScreenCaptureBinder() {
        try {
            for (Method m : windowManager().getClass().getMethods()) {
                if (m.getName().equals("screenCapture") && m.getParameterCount() == 2) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private Bitmap captureWithCallback(Object params) throws ReflectiveOperationException {
        Object service = windowManager();
        Method method = null;
        for (Method m : service.getClass().getMethods()) {
            if (m.getName().equals("screenCapture") && m.getParameterCount() == 2) { method = m; break; }
        }
        if (method == null) throw new IllegalStateException("找不到 screenCapture 接口");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean delivered = new AtomicBoolean(false);
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicReference<Integer> failure = new AtomicReference<>(0);
        CaptureCallback binder = new CaptureCallback(
                r -> {
                    if (delivered.compareAndSet(false, true)) { result.set(r); latch.countDown(); }
                    else closeBufferQuietly(r);
                },
                f -> {
                    if (delivered.compareAndSet(false, true)) { failure.set(f); latch.countDown(); }
                });
        Class<?> callbackInterface = Class.forName("android.window.IScreenCaptureCallback");
        Object callback = Proxy.newProxyInstance(
                callbackInterface.getClassLoader(),
                new Class<?>[]{callbackInterface},
                (proxy, m, a) -> m.getName().equals("asBinder") ? binder : null);
        method.invoke(service, params, callback);
        boolean answered;
        try {
            answered = latch.await(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException("截图被打断");
        }
        if (!answered) {
            throw new IllegalStateException("系统 12 秒没回应截图请求（屏幕可能锁了或熄了）");
        }
        Object outcome = result.get();
        if (outcome == null) {
            throw new IllegalStateException("截图失败（错误码 " + failure.get() + "）");
        }
        Object buffer = outcome.getClass().getMethod("getHardwareBuffer").invoke(outcome);
        if (buffer == null) throw new IllegalStateException("系统没返回截图（屏幕可能锁了或熄了）");
        return hardwareBufferToBitmap(buffer);
    }

    private void closeBufferQuietly(Object result) {
        if (result == null) return;
        try {
            Object buffer = result.getClass().getMethod("getHardwareBuffer").invoke(result);
            if (buffer instanceof HardwareBuffer) ((HardwareBuffer) buffer).close();
        } catch (Exception ignored) {}
    }

    private interface ResultCallback { void onResult(Object r); }
    private interface FailureCallback { void onFailure(int f); }

    private static class CaptureCallback extends Binder {
        private static final String DESCRIPTOR = "android.window.IScreenCaptureCallback";
        private final ResultCallback onResult;
        private final FailureCallback onFailure;

        CaptureCallback(ResultCallback onResult, FailureCallback onFailure) {
            this.onResult = onResult;
            this.onFailure = onFailure;
            attachInterface(null, DESCRIPTOR);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == 1 || code == 2) {
                int start = data.dataPosition();
                boolean enforced = true;
                try { data.enforceInterface(DESCRIPTOR); } catch (Exception e) { enforced = false; }
                if (!enforced) data.setDataPosition(start);
                try {
                    if (code == 1) readResult(data); else onFailure.onFailure(data.readInt());
                } catch (Exception e) {
                    onFailure.onFailure(-1);
                }
                return true;
            }
            try {
                return super.onTransact(code, data, reply, flags);
            } catch (Exception e) {
                return false;
            }
        }

        private void readResult(Parcel data) throws Exception {
            Class<?> cls = Class.forName("android.window.ScreenCapture$ScreenCaptureResult");
            int start = data.dataPosition();
            Object creator = null;
            try { creator = cls.getField("CREATOR").get(null); } catch (Exception ignored) {}
            Object typed = null;
            try {
                typed = Parcel.class
                        .getMethod("readTypedObject", Parcelable.Creator.class)
                        .invoke(data, creator);
            } catch (Exception ignored) {}
            if (typed != null) {
                onResult.onResult(typed);
                return;
            }
            data.setDataPosition(start);
            onResult.onResult(data.readParcelable(cls.getClassLoader()));
        }
    }

    private Bitmap captureWithInternalApi() throws Exception {
        Class<?> internalClass = Class.forName(INTERNAL_CLASS);
        Class<?> builderClass = Class.forName("android.window.ScreenCaptureInternal$DisplayCaptureArgs$Builder");
        Object token = Class.forName("android.view.SurfaceControl").getMethod("getInternalDisplayToken").invoke(null);
        if (token == null) throw new IllegalStateException("拿不到内屏令牌");
        java.lang.reflect.Constructor<?> ctor = builderClass.getDeclaredConstructor(IBinder.class);
        ctor.setAccessible(true);
        Object builder = ctor.newInstance(token);
        setBoolean(builder, "setCaptureSecureLayers", true);
        setBoolean(builder, "setAllowProtected", true);
        Object args = null;
        for (Method m : builderClass.getMethods()) {
            if (m.getName().equals("build") && m.getParameterCount() == 0) { args = m.invoke(builder); break; }
        }
        Object listener = internalClass.getMethod("createSyncCaptureListener").invoke(null);
        if (listener == null) throw new IllegalStateException("拿不到截图监听器");
        Object service = windowManager();
        Method captureDisplay = null;
        for (Method m : service.getClass().getMethods()) {
            if (m.getName().equals("captureDisplay") && m.getParameterCount() == 3) { captureDisplay = m; break; }
        }
        if (captureDisplay == null) throw new IllegalStateException("找不到 captureDisplay 接口");
        captureDisplay.invoke(service, 0, args, listener);
        return toSoftwareBitmap(readBuffer(listener));
    }

    private Object windowManager() throws ReflectiveOperationException {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "window");
        if (binder == null) throw new IllegalStateException("window 服务不可用");
        Object wm = Class.forName("android.view.IWindowManager$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
        if (wm == null) throw new IllegalStateException("IWindowManager 不可用");
        return wm;
    }

    private Bitmap captureWithParamsApi(Class<?> screenCapture, Object params) throws ReflectiveOperationException {
        Method capture = null;
        for (Method m : screenCapture.getMethods()) {
            if (m.getName().equals("capture") && m.getParameterCount() == 3) { capture = m; break; }
        }
        if (capture == null) throw new IllegalStateException("找不到 capture 接口");
        Class<?> receiverInterface = Class.forName("android.os.OutcomeReceiver");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicReference<Object> error = new AtomicReference<>();
        Object receiver = Proxy.newProxyInstance(
                receiverInterface.getClassLoader(),
                new Class<?>[]{receiverInterface},
                (proxy, m, a) -> {
                    if (m.getName().equals("onResult")) result.set(a != null && a.length > 0 ? a[0] : null);
                    if (m.getName().equals("onError")) error.set(a != null && a.length > 0 ? a[0] : null);
                    latch.countDown();
                    return null;
                });
        Executor executor = Runnable::run;
        capture.invoke(null, params, executor, receiver);
        try { latch.await(15, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        Object outcome = result.get();
        if (outcome == null) {
            throw new IllegalStateException("截图没返回结果" + (error.get() != null ? "（错误码 " + error.get() + "）" : ""));
        }
        Object buffer = outcome.getClass().getMethod("getHardwareBuffer").invoke(outcome);
        if (buffer == null) throw new IllegalStateException("系统没返回截图（屏幕可能锁了或熄了）");
        return hardwareBufferToBitmap(buffer);
    }

    private Bitmap hardwareBufferToBitmap(Object buffer) {
        HardwareBuffer hardware = (HardwareBuffer) buffer;
        try {
            Bitmap wrapped = Bitmap.wrapHardwareBuffer(hardware, null);
            if (wrapped == null) throw new IllegalStateException("截图缓冲包装失败");
            try {
                Bitmap copy = wrapped.copy(Bitmap.Config.ARGB_8888, false);
                if (copy == null) throw new IllegalStateException("截图拷贝失败");
                return copy;
            } finally {
                wrapped.recycle();
            }
        } finally {
            hardware.close();
        }
    }

    private Object buildCaptureArgs() throws ReflectiveOperationException {
        String[] known = {
                "android.window.ScreenCapture$CaptureArgs$Builder",
                "android.window.ScreenCapture$DisplayCaptureArgs$Builder",
                "android.window.ScreenCapture$ScreenshotArgs$Builder",
                "android.window.ScreenCapture$Builder",
        };
        for (String name : known) {
            Class<?> builderClass;
            try { builderClass = Class.forName(name); } catch (Exception e) { continue; }
            Object built = buildWith(builderClass);
            if (built != null) return built;
        }
        throw new IllegalStateException("这个安卓版本找不到截图参数构造器");
    }

    private Object buildWith(Class<?> builderClass) {
        Object builder = newBuilder(builderClass);
        if (builder == null) return null;
        setBoolean(builder, "setCaptureSecureLayers", true);
        setBoolean(builder, "setAllowProtected", true);
        try {
            for (Method m : builderClass.getMethods()) {
                if (m.getName().equals("build") && m.getParameterCount() == 0) return m.invoke(builder);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Object newBuilder(Class<?> builderClass) {
        try {
            java.lang.reflect.Constructor<?> ctor = builderClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Exception ignored) {}
        try {
            Object token = Class.forName("android.view.SurfaceControl")
                    .getMethod("getInternalDisplayToken").invoke(null);
            java.lang.reflect.Constructor<?> ctor = builderClass.getDeclaredConstructor(IBinder.class);
            ctor.setAccessible(true);
            return ctor.newInstance(token);
        } catch (Exception ignored) {}
        return null;
    }

    private void setBoolean(Object target, String name, boolean value) {
        try {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 1) {
                    m.invoke(target, value);
                    return;
                }
            }
        } catch (Exception ignored) {}
    }

    private Object createCaptureListener(Class<?> screenCapture) throws ReflectiveOperationException {
        try {
            Method m = screenCapture.getDeclaredMethod("createSyncCaptureListener");
            m.setAccessible(true);
            Object listener = m.invoke(null);
            if (listener != null) return listener;
        } catch (Exception ignored) {}
        try {
            Class<?> cls = Class.forName("android.window.ScreenCapture$SynchronousScreenCaptureListener");
            java.lang.reflect.Constructor<?> ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Exception ignored) {}
        throw new IllegalStateException("这个安卓版本找不到截图监听器");
    }

    private Object captureThroughWindowManager(Object args, Object listener) throws Exception {
        Object service = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null);
        Method method = null;
        for (Method m : service.getClass().getMethods()) {
            if (m.getName().equals("captureDisplay") && m.getParameterCount() == 3) { method = m; break; }
        }
        if (method == null) return null;
        method.invoke(service, 0, args, listener);
        return readBufferQuickly(listener);
    }

    private Object captureDirect(Class<?> screenCapture, Object args, Object listener) throws Exception {
        Method method = null;
        for (Method m : screenCapture.getMethods()) {
            if (m.getName().equals("captureDisplay") && m.getParameterCount() == 2) { method = m; break; }
        }
        if (method == null) return null;
        Class<?> wanted = method.getParameterTypes()[0];
        Object directArgs = args;
        if (!wanted.isInstance(args)) {
            Class<?> builder = Class.forName(wanted.getName() + "$Builder");
            directArgs = buildWith(builder);
            if (directArgs == null) throw new IllegalStateException("构造截图参数失败");
        }
        method.invoke(null, directArgs, listener);
        return readBufferQuickly(listener);
    }

    private Object readBufferQuickly(Object listener) {
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicBoolean abandoned = new AtomicBoolean(false);
        CountDownLatch done = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            Object buffer = null;
            try { buffer = readBuffer(listener); } catch (Exception ignored) {}
            if (abandoned.get()) {
                try { if (buffer != null) buffer.getClass().getMethod("close").invoke(buffer); } catch (Exception ignored) {}
            } else {
                result.set(buffer);
            }
            done.countDown();
        }, "shot-wait");
        t.setDaemon(true);
        t.start();
        boolean answered;
        try {
            answered = done.await(QUICK_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException("截图被打断");
        }
        if (!answered) {
            abandoned.set(true);
            throw new CaptureRefused();
        }
        Object buffer = result.get();
        if (buffer == null) throw new IllegalStateException("系统没返回截图（屏幕可能锁了或熄了）");
        return buffer;
    }

    private Object readBuffer(Object listener) throws Exception {
        try {
            Object nested = Class.forName("android.window.ScreenCapture$SynchronousScreenCaptureListener")
                    .getMethod("getBuffer").invoke(listener);
            if (nested != null) return nested;
        } catch (Exception ignored) {}
        Object buffer = listener.getClass().getMethod("getBuffer").invoke(listener);
        if (buffer == null) throw new IllegalStateException("系统没返回截图（屏幕可能锁了或熄了）");
        return buffer;
    }

    private void exemptHiddenApis() {
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Object runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null);
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", String[].class)
                    .invoke(runtime, (Object) new String[]{"Landroid/window/", "Landroid/view/"});
        } catch (Exception ignored) {}
    }

    private Bitmap captureWithSurfaceControl() throws ReflectiveOperationException {
        exemptHiddenApis();
        Class<?> surfaceControl = Class.forName("android.view.SurfaceControl");
        Object token = surfaceControl.getMethod("getInternalDisplayToken").invoke(null);
        if (token == null) throw new IllegalStateException("拿不到内屏令牌");
        Class<?> builderClass = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs$Builder");
        java.lang.reflect.Constructor<?> ctor = builderClass.getDeclaredConstructor(IBinder.class);
        ctor.setAccessible(true);
        Object builder = ctor.newInstance(token);
        builderClass.getMethod("setCaptureSecureLayers", boolean.class).invoke(builder, true);
        setBoolean(builder, "setAllowProtected", true);
        Object args = builderClass.getMethod("build").invoke(builder);
        Class<?> argsClass = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs");
        Object buffer = surfaceControl.getMethod("captureDisplay", argsClass).invoke(null, args);
        if (buffer == null) throw new IllegalStateException(REFUSED_MESSAGE);
        return toSoftwareBitmap(buffer);
    }

    private Bitmap toSoftwareBitmap(Object screenshotHardwareBuffer) throws ReflectiveOperationException {
        Bitmap hardware = (Bitmap) screenshotHardwareBuffer.getClass().getMethod("asBitmap")
                .invoke(screenshotHardwareBuffer);
        try {
            Bitmap copy = hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) throw new IllegalStateException("截图拷贝失败");
            return copy;
        } finally {
            hardware.recycle();
        }
    }
}
