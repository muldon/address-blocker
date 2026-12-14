package io.github.muldon.bloqueiosite;

import android.content.Context;
import android.content.SharedPreferences;

/** O carro (Bluetooth) escolhido pelo usuário. */
final class CarPrefs {
    private CarPrefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    static String address(Context c) {
        return sp(c).getString("car_address", null);
    }

    static String name(Context c) {
        return sp(c).getString("car_name", null);
    }

    static void set(Context c, String address, String name) {
        sp(c).edit().putString("car_address", address).putString("car_name", name).apply();
    }
}
