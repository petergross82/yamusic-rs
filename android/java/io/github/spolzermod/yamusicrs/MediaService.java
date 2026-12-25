package io.github.spolzermod.yamusicrs;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaMetadata;
import android.media.RingtoneManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;

/** Плеер в шторке и на экране блокировки. Пока играет музыка, держит процесс на переднем плане. */
public class MediaService extends Service {
    static final int PLAY = 0, PAUSE = 1, NEXT = 2, PREV = 3, LIKE = 4, DISLIKE = 5;

    static native void action(int code);

    static native void seek(long ms);

    static native void releaseDac();

    /** Звонок: true — пауза и отпуск ЦАП, false — звонок закончился. Ждёт, пока USB закроется. */
    static native void phoneCall(boolean active);

    static native void volume(int level, int max);

    private static int lastLevel = -1, lastMax;

    public static int streamLevel(Context ctx) {
        if (ctx == null) return -1;
        AudioManager am = ctx.getApplicationContext().getSystemService(AudioManager.class);
        if (am == null) return -1;
        return am.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    public static int streamMax(Context ctx) {
        if (ctx == null) return -1;
        AudioManager am = ctx.getApplicationContext().getSystemService(AudioManager.class);
        if (am == null) return -1;
        return am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }

    public static void setStreamLevel(Context ctx, int level) {
        if (ctx == null) return;
        AudioManager am = ctx.getApplicationContext().getSystemService(AudioManager.class);
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (level < 0) level = 0;
        if (level > max) level = max;
        am.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI);
        lastLevel = -1;
    }

    // Кнопки меняют громкость STREAM_MUSIC и при погашенном экране.
    public static void readVolume(Context ctx) {
        AudioManager am = ctx.getApplicationContext().getSystemService(AudioManager.class);
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int level = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (max > 0 && (level != lastLevel || max != lastMax)) {
            lastLevel = level;
            lastMax = max;
            volume(level, max);
        }
    }

    private static final Runnable watchVolume = new Runnable() {
        public void run() {
            readVolume(app);
            main.postDelayed(this, playing ? 400 : 1500);
        }
    };

    private static final String CHANNEL = "playback";
    private static final int ID = 1;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static Context app;
    private static MediaSession session;
    private static Notification notification;
    private static MediaService running;
    private static boolean playing;
    private static AudioFocusRequest focus;
    private static boolean resumeOnGain;
    private static BroadcastReceiver noisy;
    private static boolean watchingCalls;
    private static boolean pollCalls;
    private static boolean inCall;
    private static boolean resumeAfterCall;
    private static int audioMode = AudioManager.MODE_NORMAL;
    private static MediaPlayer speakerRing;
    private static MediaPlayer dacRing;

    /** Вызывается из Rust с любого потока. */
    public static void update(final Context ctx, final String title, final String artist, final byte[] cover,
            final long duration, final long position, final boolean isPlaying, final boolean liked) {
        main.post(new Runnable() {
            public void run() {
                show(ctx.getApplicationContext(), title, artist, cover, duration, position, isPlaying, liked);
            }
        });
    }

    public static void hide() {
        main.post(new Runnable() {
            public void run() {
                main.removeCallbacks(watchVolume);
                if (running != null) {
                    running.stopForeground(STOP_FOREGROUND_REMOVE);
                    running.stopSelf();
                }
                if (app != null) {
                    app.getSystemService(NotificationManager.class).cancel(ID);
                }
                if (session != null) {
                    session.release();
                    session = null;
                }
                notification = null;
                setPlaying(false);
            }
        });
    }

    private static void show(Context ctx, String title, String artist, byte[] cover, long duration, long position,
            boolean isPlaying, boolean liked) {
        app = ctx;
        if (session == null) {
            session = new MediaSession(ctx, "yamusic-rs");
            main.post(watchVolume);
            session.setCallback(new MediaSession.Callback() {
                public void onPlay() { action(PLAY); }
                public void onPause() { action(PAUSE); }
                public void onStop() { action(PAUSE); }
                public void onSkipToNext() { action(NEXT); }
                public void onSkipToPrevious() { action(PREV); }
                public void onSeekTo(long pos) { seek(pos); }
                public void onCustomAction(String a, Bundle extras) { action("like".equals(a) ? LIKE : DISLIKE); }
            });
            session.setSessionActivity(openApp(ctx));
            session.setActive(true);
        }
        Bitmap art = cover == null ? null : BitmapFactory.decodeByteArray(cover, 0, cover.length);
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration);
        if (art != null) {
            meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(meta.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(isPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position,
                        isPlaying ? 1f : 0f, SystemClock.elapsedRealtime())
                .addCustomAction(new PlaybackState.CustomAction.Builder("dislike", "Не нравится",
                        R.drawable.ic_dislike).build())
                .addCustomAction(new PlaybackState.CustomAction.Builder("like", liked ? "Убрать из «Мне нравится»" : "Нравится",
                        liked ? R.drawable.ic_liked : R.drawable.ic_like).build())
                .build());

        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Плеер", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        // До Android 13 кнопки берутся из уведомления, а не из сессии.
        Notification.Builder b = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_star)
                .setContentTitle(title)
                .setContentText(artist)
                .setLargeIcon(art)
                .setContentIntent(session.getController().getSessionActivity())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOngoing(isPlaying)
                .addAction(button(ctx, R.drawable.ic_prev, "Предыдущий", PREV))
                .addAction(isPlaying ? button(ctx, R.drawable.ic_pause, "Пауза", PAUSE)
                        : button(ctx, R.drawable.ic_play, "Слушать", PLAY))
                .addAction(button(ctx, R.drawable.ic_next, "Следующий", NEXT))
                .addAction(button(ctx, liked ? R.drawable.ic_liked : R.drawable.ic_like, "Нравится", LIKE))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        notification = b.build();

        if (isPlaying && running == null) {
            ctx.startForegroundService(new Intent(ctx, MediaService.class));
        } else if (isPlaying) {
            running.foreground();
        } else {
            if (running != null) {
                running.stopForeground(STOP_FOREGROUND_DETACH);
            }
            nm.notify(ID, notification);
        }
        setPlaying(isPlaying);
    }

    /** То же окно, что у иконки. Без RESET_TASK: иначе система сносит текущее и поднимает новое. */
    private static PendingIntent openApp(Context ctx) {
        Intent open = new Intent(ctx, MainActivity.class);
        open.setAction(Intent.ACTION_MAIN);
        open.addCategory(Intent.CATEGORY_LAUNCHER);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        return PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static Notification.Action button(Context ctx, int icon, String title, int code) {
        Intent i = new Intent(ctx, MediaService.class).setAction(String.valueOf(code));
        PendingIntent pi = PendingIntent.getForegroundService(ctx, code, i, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, icon), title, pi).build();
    }

    /** Фокус звука и «шумный» выход: звонок ставит паузу, выдернутые наушники тоже. */
    private static void setPlaying(boolean now) {
        if (now == playing || app == null) {
            return;
        }
        playing = now;
        AudioManager am = app.getSystemService(AudioManager.class);
        if (now) {
            resumeOnGain = false;
            if (focus == null) {
                focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                            public void onAudioFocusChange(int change) {
                                // Сообщения и чужие звуки не ставят музыку на паузу и не приглушают её.
                                // Звонок обрабатывается отдельно, по режиму AudioManager.
                                if (change == AudioManager.AUDIOFOCUS_GAIN && resumeOnGain && !inCall) {
                                    resumeOnGain = false;
                                    action(PLAY);
                                }
                            }
                        }, main)
                        .build();
            }
            am.requestAudioFocus(focus);
            watchCalls(app);
            if (noisy == null) {
                noisy = new BroadcastReceiver() {
                    public void onReceive(Context c, Intent i) { action(PAUSE); }
                };
                app.registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            }
        } else if (!resumeOnGain) {
            if (focus != null) {
                am.abandonAudioFocusRequest(focus);
            }
            reclaimForSystem();
        }
        if (!now && noisy != null) {
            app.unregisterReceiver(noisy);
            noisy = null;
        }
    }

    /** Звонок забирает звук себе. Пока ЦАП держит USB, собеседника слышно, а микрофон телефона молчит. */
    private static void watchCalls(Context ctx) {
        if (watchingCalls) {
            ensureCallPoll();
            return;
        }
        watchingCalls = true;
        if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(AudioManager.class).addOnModeChangedListener(ctx.getMainExecutor(), new AudioManager.OnModeChangedListener() {
                public void onModeChanged(int mode) {
                    handleMode(mode);
                }
            });
        }
        ensureCallPoll();
    }

    private static void ensureCallPoll() {
        if (pollCalls || app == null) {
            return;
        }
        pollCalls = true;
        main.post(new Runnable() {
            public void run() {
                if (app == null) {
                    pollCalls = false;
                    return;
                }
                handleMode(app.getSystemService(AudioManager.class).getMode());
                if (playing || inCall) {
                    main.postDelayed(this, 400);
                } else {
                    pollCalls = false;
                }
            }
        });
    }

    private static boolean callMode(int mode) {
        return mode == AudioManager.MODE_RINGTONE
                || mode == AudioManager.MODE_IN_CALL
                || mode == AudioManager.MODE_IN_COMMUNICATION;
    }

    private static void handleMode(int mode) {
        if (mode == audioMode) {
            return;
        }
        audioMode = mode;
        if (callMode(mode)) {
            if (!inCall) {
                inCall = true;
                boolean wasPlaying = playing || resumeOnGain;
                resumeOnGain = false;
                try {
                    phoneCall(true);
                } catch (Throwable ignored) {
                }
                if (wasPlaying) {
                    resumeAfterCall = true;
                }
            }
            routeCall(mode);
            return;
        }
        if (!inCall) {
            return;
        }
        clearCallRoute();
        inCall = false;
        final boolean resume = resumeAfterCall;
        resumeAfterCall = false;
        try {
            phoneCall(false);
        } catch (Throwable ignored) {
        }
        if (resume) {
            main.postDelayed(new Runnable() {
                public void run() {
                    if (!inCall) {
                        action(PLAY);
                    }
                }
            }, 600);
        }
    }

    /** Разговор идёт в ЦАП. Пока телефон ещё звонит, его динамик тоже звонит. */
    private static void routeCall(int mode) {
        if (app == null) {
            return;
        }
        try {
            AudioManager am = app.getSystemService(AudioManager.class);
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo usb = null;
                for (AudioDeviceInfo device : am.getAvailableCommunicationDevices()) {
                    int type = device.getType();
                    if (type == AudioDeviceInfo.TYPE_USB_DEVICE
                            || type == AudioDeviceInfo.TYPE_USB_HEADSET
                            || type == AudioDeviceInfo.TYPE_USB_ACCESSORY) {
                        usb = device;
                        break;
                    }
                }
                if (usb != null) {
                    am.setCommunicationDevice(usb);
                }
            }
        } catch (Throwable ignored) {
        }
        if (mode == AudioManager.MODE_RINGTONE) {
            startRings();
        } else {
            stopRings();
        }
    }

    private static void startRings() {
        if (app == null || speakerRing != null || dacRing != null) {
            return;
        }
        android.net.Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (uri == null) {
            return;
        }
        AudioManager am = app.getSystemService(AudioManager.class);
        AudioDeviceInfo speaker = null;
        AudioDeviceInfo dac = null;
        for (AudioDeviceInfo device : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                speaker = device;
            } else if (device.getType() == AudioDeviceInfo.TYPE_USB_DEVICE
                    || device.getType() == AudioDeviceInfo.TYPE_USB_HEADSET) {
                dac = device;
            }
        }
        speakerRing = startRing(uri, speaker);
        dacRing = startRing(uri, dac);
    }

    private static MediaPlayer startRing(android.net.Uri uri, AudioDeviceInfo device) {
        if (app == null || device == null) {
            return null;
        }
        try {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(app, uri);
            if (Build.VERSION.SDK_INT >= 28) {
                player.setPreferredDevice(device);
            }
            player.setLooping(true);
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer ready) { ready.start(); }
            });
            player.prepareAsync();
            return player;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void stopRings() {
        if (speakerRing != null) {
            speakerRing.release();
            speakerRing = null;
        }
        if (dacRing != null) {
            dacRing.release();
            dacRing = null;
        }
    }

    private static void clearCallRoute() {
        stopRings();
        if (app == null || Build.VERSION.SDK_INT < 31) {
            return;
        }
        try {
            app.getSystemService(AudioManager.class).clearCommunicationDevice();
        } catch (Throwable ignored) {
        }
    }

    /** На приставке Amlogic ядро само не поднимает ЦАП после закрытия USB. */
    private static void reclaimForSystem() {
        if (app == null || !isTelevision(app)) {
            return;
        }
        try {
            new ProcessBuilder("setprop", "ctl.restart", "audioserver").start();
        } catch (Throwable ignored) {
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

    private void foreground() {
        if (notification == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(ID, notification);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        running = this;
        // Система ждёт startForeground в ответ на startForegroundService, даже если это пауза.
        foreground();
        if (!playing) {
            stopForeground(STOP_FOREGROUND_DETACH);
        }
        String a = intent == null ? null : intent.getAction();
        if (a != null) {
            action(Integer.parseInt(a));
        }
        return START_NOT_STICKY;
    }

    // Окно Slint поднимается раз на процесс, поэтому смахнутое приложение закрываем целиком.
    // Ждать отпуск ЦАП на главном потоке нельзя: пока он занят, новое нажатие на иконку теряется.
    // Сворачивание сюда не приходит.
    @Override
    public void onTaskRemoved(Intent root) {
        final int pid = android.os.Process.myPid();
        new Thread(new Runnable() {
            public void run() {
                try {
                    releaseDac();
                } catch (Throwable ignored) {
                }
                android.os.Process.killProcess(pid);
                System.exit(0);
            }
        }, "dac-release").start();
    }

    @Override
    public void onDestroy() {
        running = null;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
