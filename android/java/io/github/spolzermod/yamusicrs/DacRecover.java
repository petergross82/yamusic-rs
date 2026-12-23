package io.github.spolzermod.yamusicrs;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** После убитого процесса возвращает ЦАП системе. Переподключить просит, только если это не вышло. */
public final class DacRecover {
    private static final String PREFS = "dac";
    private static final String KEY_HELD = "held";
    private static final String CHANNEL = "dac_recover";
    private static final int NOTIFY_ID = 2;
    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static final CountDownLatch idle = new CountDownLatch(1);
    private static volatile boolean needsUserReconnect;
    private static volatile boolean dialogShown;

    private DacRecover() {}

    public static void markHeld(Context context) {
        prefs(context).edit().putBoolean(KEY_HELD, true).commit();
    }

    public static void markReleased(Context context) {
        prefs(context).edit().putBoolean(KEY_HELD, false).commit();
    }

    public static boolean held(Context context) {
        return prefs(context).getBoolean(KEY_HELD, false);
    }

    public static boolean needsUserReconnect() {
        return needsUserReconnect;
    }

    public static void schedule(Context context) {
        Context app = context.getApplicationContext();
        if (!started.compareAndSet(false, true)) {
            return;
        }
        watchAttach(app);
        new Thread(() -> {
            try {
                recover(app);
            } catch (Throwable ignored) {
                if (held(app)) {
                    needsUserReconnect = true;
                    notifyUser(app);
                }
            } finally {
                idle.countDown();
            }
        }, "dac-recover").start();
    }

    public static boolean awaitReady() {
        if (!started.get()) {
            return true;
        }
        try {
            return idle.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return idle.getCount() == 0;
        }
    }

    public static void showIfNeeded(Activity activity) {
        if (!needsUserReconnect || dialogShown || activity.isFinishing()) {
            return;
        }
        dialogShown = true;
        new AlertDialog.Builder(activity)
                .setTitle("Переподключите USB-ЦАП")
                .setMessage("Плеер остановился, пока держал ЦАП, и система его не получила обратно. Отключите ЦАП и подключите снова.")
                .setPositiveButton("Понятно", null)
                .show();
    }

    private static void recover(Context context) {
        if (UsbBridge.holding()) {
            return;
        }
        if (!held(context)) {
            return;
        }
        UsbManager usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usb == null) {
            return;
        }
        UsbDevice device = UsbBridge.findDevice(usb);
        if (device == null) {
            needsUserReconnect = true;
            notifyUser(context);
            return;
        }
        if (systemSeesUsbAudio(context) && UsbBridge.hasStreaming(device)) {
            finishOk(context);
            return;
        }
        if (!usb.hasPermission(device)) {
            needsUserReconnect = true;
            notifyUser(context);
            return;
        }
        if (playerTookDac()) {
            return;
        }
        if (handBack(usb, device) && waitForSystemAudio(context, 2000)) {
            finishOk(context);
            return;
        }
        if (playerTookDac()) {
            return;
        }
        UsbDevice current = UsbBridge.findDevice(usb);
        if (current == null) {
            current = device;
        }
        if (usb.hasPermission(current) && resetDevice(usb, current) && waitForSystemAudio(context, 3000)) {
            finishOk(context);
            return;
        }
        if (playerTookDac()) {
            return;
        }
        if (isTelevision(context)) {
            try {
                new ProcessBuilder("setprop", "ctl.restart", "audioserver").start();
            } catch (Throwable ignored) {
            }
            if (waitForSystemAudio(context, 2000)) {
                finishOk(context);
                return;
            }
        }
        if (playerTookDac()) {
            return;
        }
        needsUserReconnect = true;
        notifyUser(context);
    }

    private static boolean playerTookDac() {
        return UsbBridge.holding();
    }

    private static void finishOk(Context context) {
        markReleased(context);
        needsUserReconnect = false;
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(NOTIFY_ID);
        }
    }

    private static boolean handBack(UsbManager usb, UsbDevice device) {
        UsbDeviceConnection connection = usb.openDevice(device);
        if (connection == null) {
            return false;
        }
        int released = 0;
        try {
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                if (iface.getInterfaceClass() != UsbConstants.USB_CLASS_AUDIO) {
                    continue;
                }
                if (!connection.claimInterface(iface, true)) {
                    continue;
                }
                if (connection.releaseInterface(iface)) {
                    released++;
                }
            }
        } finally {
            connection.close();
        }
        return released > 0;
    }

    private static boolean resetDevice(UsbManager usb, UsbDevice device) {
        UsbDeviceConnection connection = usb.openDevice(device);
        if (connection == null) {
            return false;
        }
        try {
            return UsbBridge.resetFd(connection.getFileDescriptor()) == 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            try {
                connection.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean waitForSystemAudio(Context context, long timeoutMs) {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        while (System.nanoTime() < deadline) {
            if (systemSeesUsbAudio(context)) {
                return true;
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return systemSeesUsbAudio(context);
            }
        }
        return systemSeesUsbAudio(context);
    }

    static boolean systemSeesUsbAudio(Context context) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null) {
            return false;
        }
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = device.getType();
            if (type == AudioDeviceInfo.TYPE_USB_DEVICE
                    || type == AudioDeviceInfo.TYPE_USB_HEADSET
                    || type == AudioDeviceInfo.TYPE_USB_ACCESSORY) {
                return true;
            }
        }
        return false;
    }

    private static void notifyUser(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "USB ЦАП", NotificationManager.IMPORTANCE_HIGH));
        }
        Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(context, 0, open, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL)
                : new Notification.Builder(context);
        nm.notify(NOTIFY_ID, builder
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("Переподключите USB-ЦАП")
                .setContentText("Отключите ЦАП и подключите снова.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Плеер остановился, пока держал ЦАП, и система его не получила обратно. Отключите ЦАП и подключите снова."))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build());
        Activity activity = MainActivity.live();
        if (activity != null) {
            new Handler(Looper.getMainLooper()).post(() -> showIfNeeded(activity));
        }
    }

    private static void watchAttach(Context context) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (!UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())) {
                    return;
                }
                new Thread(() -> {
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    if (held(ctx) && !UsbBridge.holding() && systemSeesUsbAudio(ctx)) {
                        finishOk(ctx);
                    }
                }, "dac-reattach").start();
            }
        };
        IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }

    private static boolean isTelevision(Context ctx) {
        int mode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK;
        if (mode == Configuration.UI_MODE_TYPE_TELEVISION
                || mode == Configuration.UI_MODE_TYPE_APPLIANCE) {
            return true;
        }
        return ctx.getPackageManager().hasSystemFeature("android.software.leanback")
                || ctx.getPackageManager().hasSystemFeature("android.hardware.type.television");
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
