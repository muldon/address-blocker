package io.github.muldon.bloqueiosite;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;

/** Religa o bloqueio após reiniciar o celular, atualizar o app ou no alarme de verificação. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        BlockState st = BlockState.tickNow(c);
        if (!st.active) {
            Watchdog.cancel(c);
            return;
        }
        Watchdog.schedule(c);
        if (BlockVpnService.running) return;
        if (VpnService.prepare(c) == null) {
            try {
                c.startForegroundService(new Intent(c, BlockVpnService.class)
                        .setAction(BlockVpnService.ACTION_START));
                return;
            } catch (RuntimeException ignored) {
                // Android pode recusar iniciar em segundo plano (ex.: pelo alarme); avisa o usuário.
            }
        }
        Notifs.needsReactivation(c, st);
    }
}
