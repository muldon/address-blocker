package io.github.muldon.bloqueiosite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class Notifs {
    private Notifs() {}

    static final int ID_ONGOING = 1;
    static final int ID_ALERT = 2;
    private static final String CH_ONGOING = "bloqueio_ativo";
    private static final String CH_ALERT = "alertas";

    static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel a = new NotificationChannel(CH_ONGOING, "Bloqueio ativo",
                NotificationManager.IMPORTANCE_LOW);
        a.setShowBadge(false);
        nm.createNotificationChannel(a);
        nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Avisos do bloqueio",
                NotificationManager.IMPORTANCE_HIGH));
    }

    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static String duration(long ms, boolean seconds) {
        long s = Math.max(0, ms) / 1000;
        if (!seconds) s = ((s + 59) / 60) * 60; // arredonda para cima em minutos
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (d > 0) return String.format(Locale.ROOT, "%d d %d h %02d min", d, h, m);
        if (h > 0) return String.format(Locale.ROOT, "%d h %02d min", h, m);
        if (seconds) return String.format(Locale.ROOT, "%d min %02d s", m, sec);
        return m + " min";
    }

    static String endTime(long remainingMs) {
        return new SimpleDateFormat("dd/MM 'às' HH:mm", new Locale("pt", "BR"))
                .format(new Date(System.currentTimeMillis() + remainingMs));
    }

    static Notification ongoing(Context c, BlockState st) {
        ensureChannels(c);
        String sites = String.join(", ", st.domains);
        String title = BlockVpnService.paused
                ? "Bloqueio pausado (carro conectado) • restam " + duration(st.remainingMs, false)
                : "Bloqueio ativo • restam " + duration(st.remainingMs, false);
        Notification.Builder b = new Notification.Builder(c, CH_ONGOING)
                .setSmallIcon(R.drawable.ic_stat_block)
                .setContentTitle(title)
                .setContentText(sites)
                .setStyle(new Notification.BigTextStyle().bigText(
                        sites + "\nTermina por volta de " + endTime(st.remainingMs)))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(openApp(c));
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    static void alert(Context c, String title, String text) {
        ensureChannels(c);
        Notification n = new Notification.Builder(c, CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_block)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(c))
                .build();
        try {
            c.getSystemService(NotificationManager.class).notify(ID_ALERT, n);
        } catch (SecurityException ignored) {
            // permissão de notificação negada
        }
    }

    static void needsReactivation(Context c, BlockState st) {
        alert(c, "Bloqueio interrompido",
                "Ainda restam " + duration(st.remainingMs, false)
                        + ". Toque aqui para reativar o bloqueio.");
    }
}
