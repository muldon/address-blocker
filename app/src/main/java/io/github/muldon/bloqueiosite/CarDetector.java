package io.github.muldon.bloqueiosite;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.HashSet;
import java.util.Set;

/**
 * Detecta quando o celular está conectado ao carro por Bluetooth. O Android Auto se recusa a
 * abrir com qualquer VPN ativa (erro de comunicação 21), então o bloqueio pausa nesse período.
 *
 * Conta como carro: o aparelho escolhido no app ou qualquer aparelho Bluetooth que se
 * identifique como som automotivo.
 */
final class CarDetector {
    interface Listener { void onCarChanged(boolean connected); }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> cars = new HashSet<>();
    private boolean registered;
    private boolean lastState;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            BluetoothDevice d = device(i);
            if (d == null) return;
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction())) {
                if (isCar(ctx, d)) cars.add(d.getAddress());
            } else {
                cars.remove(d.getAddress());
            }
            publish();
        }
    };

    CarDetector(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    boolean isConnected() {
        return !cars.isEmpty();
    }

    void start() {
        if (registered) return;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(receiver, f);
        }
        registered = true;
        checkAlreadyConnected();
    }

    void stop() {
        if (!registered) return;
        try { ctx.unregisterReceiver(receiver); } catch (RuntimeException ignored) { }
        registered = false;
        cars.clear();
    }

    private void publish() {
        boolean now = !cars.isEmpty();
        if (now != lastState) {
            lastState = now;
            listener.onCarChanged(now);
        }
    }

    /** Ao iniciar, confere se o carro já está conectado (perfis de chamada e áudio). */
    private void checkAlreadyConnected() {
        BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null) return;
        for (int profile : new int[]{BluetoothProfile.HEADSET, BluetoothProfile.A2DP}) {
            try {
                a.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
                    @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                        try {
                            for (BluetoothDevice d : proxy.getConnectedDevices()) {
                                if (isCar(ctx, d)) cars.add(d.getAddress());
                            }
                        } catch (SecurityException ignored) {
                        } finally {
                            a.closeProfileProxy(p, proxy);
                        }
                        main.post(CarDetector.this::publish);
                    }
                    @Override public void onServiceDisconnected(int p) { }
                }, profile);
            } catch (SecurityException ignored) {
                // sem permissão de Bluetooth
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static BluetoothDevice device(Intent i) {
        if (Build.VERSION.SDK_INT >= 33) {
            return i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
        }
        return i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    }

    static boolean isCar(Context c, BluetoothDevice d) {
        if (d == null) return false;
        String chosen = CarPrefs.address(c);
        if (chosen != null && chosen.equalsIgnoreCase(d.getAddress())) return true;
        try {
            BluetoothClass bc = d.getBluetoothClass();
            return bc != null && bc.getDeviceClass() == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO;
        } catch (SecurityException e) {
            return false;
        }
    }
}
