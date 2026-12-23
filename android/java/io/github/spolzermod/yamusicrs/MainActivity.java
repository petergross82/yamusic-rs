package io.github.spolzermod.yamusicrs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Одно окно на всё приложение. Повторный запуск с иконки возвращает его, а не поднимает второе. */
public class MainActivity extends android.app.NativeActivity {
    private static MainActivity live;

    public static MainActivity live() {
        return live;
    }
    /** Slint в этом процессе уже запускался. Статика умирает вместе с процессом. */
    private static boolean uiReady;

    public static void markReady() {
        uiReady = true;
    }

    @Override
    protected void onCreate(Bundle saved) {
        MainActivity existing = live;
        if (existing != null && existing != this) {
            super.onCreate(saved);
            finish();
            return;
        }
        // Окно уже закрыли, а процесс ещё жив. Нативный поток здесь снова не поднять:
        // его старт держит onDestroy и съедает это нажатие. Открываем из другого процесса.
        if (uiReady) {
            relaunch(this);
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(0);
            return;
        }
        live = this;
        super.onCreate(saved);
        DacRecover.schedule(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        DacRecover.showIfNeeded(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    /** Соседний процесс переживёт kill и откроет окно уже в новом основном процессе. */
    public static void relaunch(Activity activity) {
        try {
            android.content.Context ctx = activity.getApplicationContext();
            Intent open = new Intent(ctx, RestartActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(open);
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (live == this) {
            live = null;
        }
        super.onDestroy();
    }
}
