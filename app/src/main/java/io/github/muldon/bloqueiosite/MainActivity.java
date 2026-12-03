package io.github.muldon.bloqueiosite;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_VPN = 10;
    private static final int REQ_NOTIF = 11;

    private EditText etDomains, etDays, etHours, etMinutes;
    private TextView tvStatus, tvSites, tvWarn, tvFormTitle;
    private Button btnStart, btnBattery;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private List<String> pendingDomains = Collections.emptyList();
    private long pendingMs;
    private boolean awaitingVpn;

    private final Runnable uiTick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        etDomains = findViewById(R.id.etDomains);
        etDays = findViewById(R.id.etDays);
        etHours = findViewById(R.id.etHours);
        etMinutes = findViewById(R.id.etMinutes);
        tvStatus = findViewById(R.id.tvStatus);
        tvSites = findViewById(R.id.tvSites);
        tvWarn = findViewById(R.id.tvWarn);
        tvFormTitle = findViewById(R.id.tvFormTitle);
        btnStart = findViewById(R.id.btnStart);
        btnBattery = findViewById(R.id.btnBattery);

        Notifs.ensureChannels(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        btnStart.setOnClickListener(v -> onStartClicked());
        btnBattery.setOnClickListener(v -> requestBatteryExemption());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateWarnings();
        handler.post(uiTick);
        BlockState st = BlockState.tickNow(this);
        if (st.active && !BlockVpnService.running && !awaitingVpn) {
            // Bloqueio ainda no prazo mas parado: religa.
            pendingDomains = Collections.emptyList();
            pendingMs = 0;
            requestVpnThenStart();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(uiTick);
    }

    private long readNumber(EditText e) {
        try {
            String s = e.getText().toString().trim();
            return s.isEmpty() ? 0 : Long.parseLong(s);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private void onStartClicked() {
        List<String> doms = Domains.parseList(etDomains.getText().toString());
        long d = readNumber(etDays), h = readNumber(etHours), m = readNumber(etMinutes);
        if (d < 0 || h < 0 || m < 0 || d > 30) {
            toast("Duração inválida.");
            return;
        }
        long ms = ((d * 24 + h) * 60 + m) * 60_000L;
        BlockState st = BlockState.tickNow(this);
        if (!etDomains.getText().toString().trim().isEmpty() && doms.isEmpty()) {
            toast("Nenhum site válido. Use o formato exemplo.com");
            return;
        }
        String msg;
        if (!st.active) {
            if (doms.isEmpty()) { toast("Informe ao menos um site."); return; }
            if (ms <= 0) { toast("Informe por quanto tempo bloquear."); return; }
            if (ms > BlockState.MAX_MS) { toast("O máximo é 30 dias."); return; }
            msg = "Bloquear:\n" + String.join("\n", doms)
                    + "\n\nDuração: " + Notifs.duration(ms, false)
                    + " (até " + Notifs.endTime(ms) + ")."
                    + "\n\nNão haverá como cancelar pelo app antes do fim. Confirmar?";
        } else {
            if (doms.isEmpty() && ms <= 0) { toast("Informe sites e/ou tempo a acrescentar."); return; }
            StringBuilder sb = new StringBuilder("Ampliar o bloqueio atual:");
            if (!doms.isEmpty()) sb.append("\n\nNovos sites:\n").append(String.join("\n", doms));
            if (ms > 0) sb.append("\n\nTempo a mais: ").append(Notifs.duration(ms, false));
            sb.append("\n\nIsso não poderá ser desfeito. Confirmar?");
            msg = sb.toString();
        }
        final List<String> fd = doms;
        final long fms = ms;
        new AlertDialog.Builder(this)
                .setTitle("Confirmar bloqueio")
                .setMessage(msg)
                .setPositiveButton("Bloquear", (dlg, w) -> {
                    pendingDomains = fd;
                    pendingMs = fms;
                    requestVpnThenStart();
                })
                .setNegativeButton("Voltar", null)
                .show();
    }

    private void requestVpnThenStart() {
        Intent i = VpnService.prepare(this);
        if (i == null) {
            onVpnReady();
            return;
        }
        try {
            awaitingVpn = true;
            startActivityForResult(i, REQ_VPN);
        } catch (ActivityNotFoundException e) {
            awaitingVpn = false;
            toast("Este aparelho não permite VPN para este app.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_VPN) return;
        awaitingVpn = false;
        if (resultCode == RESULT_OK) {
            onVpnReady();
        } else {
            toast("Sem a permissão de VPN o bloqueio não funciona.");
        }
    }

    private void onVpnReady() {
        if (!pendingDomains.isEmpty() || pendingMs > 0) {
            BlockState.startOrExtend(this, pendingDomains, pendingMs);
            pendingDomains = Collections.emptyList();
            pendingMs = 0;
            etDomains.setText("");
            etDays.setText("");
            etHours.setText("");
            etMinutes.setText("");
        }
        if (BlockState.tickNow(this).active) {
            startForegroundService(new Intent(this, BlockVpnService.class)
                    .setAction(BlockVpnService.ACTION_START));
        }
        refresh();
    }

    private void refresh() {
        BlockState st = BlockState.tickNow(this);
        if (st.active) {
            String s = "🔒 Bloqueio ativo\nRestam " + Notifs.duration(st.remainingMs, true)
                    + "\nTermina por volta de " + Notifs.endTime(st.remainingMs);
            if (!BlockVpnService.running) s += "\n⚠ Parado — reabra o app para reativar";
            tvStatus.setText(s);
            tvSites.setText("Sites bloqueados:\n• " + String.join("\n• ", st.domains));
            tvSites.setVisibility(View.VISIBLE);
            tvFormTitle.setText("Ampliar o bloqueio (opcional)");
            btnStart.setText("Adicionar sites / tempo");
        } else {
            tvStatus.setText("Nenhum bloqueio ativo");
            tvSites.setVisibility(View.GONE);
            tvFormTitle.setText("Novo bloqueio");
            btnStart.setText("Iniciar bloqueio");
        }
    }

    private void updateWarnings() {
        StringBuilder w = new StringBuilder();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network n = cm.getActiveNetwork();
        LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
        if (lp != null && lp.isPrivateDnsActive() && lp.getPrivateDnsServerName() != null) {
            w.append("⚠ DNS privado definido como \"").append(lp.getPrivateDnsServerName())
                    .append("\". Durante o bloqueio ele é barrado e a internet pode parar. Mude para ")
                    .append("\"Automático\" em Configurações > Conexões > Mais configurações de conexão > DNS privado.\n\n");
        }
        PowerManager pm = getSystemService(PowerManager.class);
        boolean exempt = pm.isIgnoringBatteryOptimizations(getPackageName());
        btnBattery.setVisibility(exempt ? View.GONE : View.VISIBLE);
        tvWarn.setText(w.toString().trim());
        tvWarn.setVisibility(w.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void requestBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
