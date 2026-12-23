package io.github.spolzermod.yamusicrs;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Looper;

import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Разрешение на USB-ЦАП и дескриптор, который забирает libampdac. */
public final class UsbBridge {
    private static final String ACTION = "io.github.spolzermod.yamusicrs.USB_DAC";
    private static UsbDeviceConnection connection;
    private static Context connectionContext;
    private static int fd = -1;
    private static String product = "";
    private static String error = "";

    private UsbBridge() {}

    public static synchronized String product() {
        return product == null ? "" : product;
    }

    public static synchronized String error() {
        return error == null ? "" : error;
    }

    public static synchronized void close() {
        Context app = connectionContext;
        if (connection != null) {
            connection.close();
            connection = null;
        }
        fd = -1;
        if (app != null) {
            DacRecover.markReleased(app);
        }
        connectionContext = null;
    }

    public static synchronized boolean holding() {
        return connection != null && fd >= 0;
    }

    public static UsbDevice findDevice(UsbManager manager) {
        return find(manager);
    }

    public static boolean hasStreaming(UsbDevice device) {
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            if (iface.getInterfaceClass() == 1 && iface.getInterfaceProtocol() == 0x20) {
                return true;
            }
        }
        return false;
    }

    public static native int resetFd(int fd);

    /** Системный запрос доступа. Вызывается только с Play, до открытия ЦАП. */
    public static boolean ask(Activity activity) {
        try {
            UsbManager manager = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
            if (manager == null) {
                fail("нет службы USB");
                return false;
            }
            UsbDevice device = find(manager);
            if (device == null) {
                if (error().isEmpty()) {
                    fail("USB-ЦАП не найден");
                }
                return false;
            }
            if (manager.hasPermission(device)) {
                return true;
            }
            return request(activity, manager, device);
        } catch (Throwable t) {
            String message = t.getMessage();
            fail(t.getClass().getSimpleName() + (message == null ? "" : ": " + message));
            return false;
        }
    }

    /** Дескриптор уже открытого ЦАП или -1. Без разрешения сразу возвращает -1 и диалог не показывает. */
    public static int open(Activity activity) {
        try {
            return openDevice(activity);
        } catch (Throwable t) {
            String message = t.getMessage();
            fail(t.getClass().getSimpleName() + (message == null ? "" : ": " + message));
            return -1;
        }
    }

    private static int openDevice(Activity activity) {
        if (!DacRecover.awaitReady()) {
            fail("ЦАП ещё возвращается системе");
            return -1;
        }
        UsbManager manager = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        if (manager == null) {
            fail("нет службы USB");
            return -1;
        }
        UsbDevice device = find(manager);
        if (device == null) {
            if (error().isEmpty()) {
                fail("USB-ЦАП не найден");
            }
            return -1;
        }
        if (!manager.hasPermission(device)) {
            // Открытие ЦАП само окно не показывает. Его поднимает только Play через ask().
            fail("нет разрешения на USB-ЦАП");
            return -1;
        }
        synchronized (UsbBridge.class) {
            if (connection != null && fd >= 0) {
                return fd;
            }
            connection = manager.openDevice(device);
            if (connection == null) {
                fail("не открылся USB-ЦАП");
                return -1;
            }
            fd = connection.getFileDescriptor();
            connectionContext = activity.getApplicationContext();
            DacRecover.markHeld(connectionContext);
            String name = device.getProductName();
            product = name == null || name.isEmpty() ? "USB DAC" : name;
            error = "";
            return fd;
        }
    }

    private static void fail(String message) {
        synchronized (UsbBridge.class) {
            error = message;
        }
    }

    private static UsbDevice find(UsbManager manager) {
        HashMap<String, UsbDevice> list = manager.getDeviceList();
        UsbDevice found = null;
        StringBuilder seen = new StringBuilder();
        UsbDevice hidden = null;
        for (UsbDevice device : list.values()) {
            boolean streaming = false;
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                if (iface.getInterfaceClass() == 1 && iface.getInterfaceProtocol() == 0x20) {
                    streaming = true;
                }
            }
            if (streaming) {
                found = device;
            } else if (hidden == null && device.getInterfaceCount() == 0 && hiddenAudio(device)) {
                // Android hides the interfaces until the user grants access.
                // A powered-off DAC still shows a non-audio interface and must
                // not be claimed.
                hidden = device;
            }
            if (seen.length() < 160) {
                if (seen.length() > 0) {
                    seen.append("; ");
                }
                String name = device.getProductName();
                seen.append(name == null || name.isEmpty() ? "usb" : name);
            }
        }
        if (found == null) {
            found = hidden;
        }
        if (found == null) {
            fail(list.isEmpty() ? "USB-устройств нет" : "нет UAC2: " + seen);
        }
        return found;
    }

    private static boolean hiddenAudio(UsbDevice device) {
        int deviceClass = device.getDeviceClass();
        return deviceClass == UsbConstants.USB_CLASS_AUDIO
                || deviceClass == UsbConstants.USB_CLASS_PER_INTERFACE
                || deviceClass == UsbConstants.USB_CLASS_MISC;
    }

    private static boolean request(Activity activity, UsbManager manager, UsbDevice device) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean granted = new AtomicBoolean(false);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                granted.set(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false));
                latch.countDown();
            }
        };
        Runnable ask = () -> {
            try {
                IntentFilter filter = new IntentFilter(ACTION);
                if (Build.VERSION.SDK_INT >= 33) {
                    activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    activity.registerReceiver(receiver, filter);
                }
                Intent intent = new Intent(ACTION);
                intent.setPackage(activity.getPackageName());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) {
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent pending = PendingIntent.getBroadcast(activity, 0, intent, flags);
                manager.requestPermission(device, pending);
            } catch (Throwable t) {
                String message = t.getMessage();
                fail(t.getClass().getSimpleName() + (message == null ? "" : ": " + message));
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ask.run();
        } else {
            activity.runOnUiThread(ask);
        }
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                return false;
            }
            return granted.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            activity.runOnUiThread(() -> {
                try {
                    activity.unregisterReceiver(receiver);
                } catch (IllegalArgumentException ignored) {
                }
            });
        }
    }
}
