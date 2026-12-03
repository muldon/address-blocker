package io.github.muldon.bloqueiosite;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/** Alarme a cada ~15 min que confere se o bloqueio continua rodando. */
final class Watchdog {
    private Watchdog() {}

    static final String ACTION = "io.github.muldon.bloqueiosite.WATCHDOG";
    private static final long INTERVAL = AlarmManager.INTERVAL_FIFTEEN_MINUTES;

    private static PendingIntent pi(Context c) {
        Intent i = new Intent(c, BootReceiver.class).setAction(ACTION);
        return PendingIntent.getBroadcast(c, 1, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void schedule(Context c) {
        c.getSystemService(AlarmManager.class).setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL, INTERVAL, pi(c));
    }

    static void cancel(Context c) {
        c.getSystemService(AlarmManager.class).cancel(pi(c));
    }
}
