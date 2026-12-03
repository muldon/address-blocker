package io.github.muldon.bloqueiosite;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;

/** Estado persistido do bloqueio. Todas as operações passam pelo mesmo lock. */
public final class BlockState {
    public static final long MAX_MS = 30L * 24 * 60 * 60 * 1000; // 30 dias

    private static final String PREFS = "estado_bloqueio";
    private static final Object LOCK = new Object();

    public final boolean active;
    public final long remainingMs;
    public final LinkedHashSet<String> domains;

    private BlockState(boolean active, long remainingMs, LinkedHashSet<String> domains) {
        this.active = active;
        this.remainingMs = remainingMs;
        this.domains = domains;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int bootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT);
        } catch (Settings.SettingNotFoundException e) {
            return -1;
        }
    }

    private static LinkedHashSet<String> readDomains(SharedPreferences s) {
        LinkedHashSet<String> d = new LinkedHashSet<>();
        String raw = s.getString("domains", "");
        if (!raw.isEmpty()) Collections.addAll(d, raw.split("\n"));
        return d;
    }

    /** Desconta o tempo passado, salva e devolve o estado atual. */
    public static BlockState tickNow(Context c) {
        synchronized (LOCK) {
            SharedPreferences s = sp(c);
            boolean active = s.getBoolean("active", false);
            if (!active) return new BlockState(false, 0, new LinkedHashSet<>());
            long now = SystemClock.elapsedRealtime();
            int boot = bootCount(c);
            long rem = s.getLong("remaining", 0) - TimeKeeper.elapsedSince(
                    s.getLong("lastTick", now), s.getInt("lastBoot", boot), now, boot);
            LinkedHashSet<String> doms = readDomains(s);
            if (rem <= 0) {
                s.edit().clear().commit();
                return new BlockState(false, 0, new LinkedHashSet<>());
            }
            s.edit().putLong("remaining", rem).putLong("lastTick", now).putInt("lastBoot", boot).commit();
            return new BlockState(true, rem, doms);
        }
    }

    /** Inicia um bloqueio ou amplia o atual (só soma sites e tempo; nunca reduz). */
    public static BlockState startOrExtend(Context c, Collection<String> addDomains, long addMs) {
        synchronized (LOCK) {
            BlockState cur = tickNow(c);
            LinkedHashSet<String> doms = new LinkedHashSet<>(cur.domains);
            doms.addAll(addDomains);
            long rem = Math.min(cur.remainingMs + Math.max(0, addMs), MAX_MS);
            if (doms.isEmpty() || rem <= 0) return cur;
            sp(c).edit()
                    .putBoolean("active", true)
                    .putLong("remaining", rem)
                    .putLong("lastTick", SystemClock.elapsedRealtime())
                    .putInt("lastBoot", bootCount(c))
                    .putString("domains", String.join("\n", doms))
                    .commit();
            return new BlockState(true, rem, doms);
        }
    }
}
