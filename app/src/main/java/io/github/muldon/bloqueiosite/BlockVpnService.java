package io.github.muldon.bloqueiosite;

import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * "VPN" local que não envia nada para fora do aparelho: ela só recebe as consultas DNS do
 * sistema. Domínios bloqueados recebem "não existe"; o resto é repassado ao DNS da rede atual.
 * O tráfego normal (páginas, vídeos etc.) não passa por aqui.
 */
public class BlockVpnService extends VpnService {
    public static final String ACTION_START = "io.github.muldon.bloqueiosite.START";
    private static final String TAG = "BloqueioVpn";

    private static final String VPN_ADDR = "10.111.222.1";
    private static final String VPN_DNS = "10.111.222.2";
    private static final String VPN_ADDR6 = "fd00:6f62:6c6b::1";
    private static final long TICK_MS = 20_000;

    static volatile boolean running;
    /** true enquanto o carro está conectado: a VPN sai do ar para o Android Auto funcionar. */
    static volatile boolean paused;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService control = Executors.newSingleThreadExecutor();
    private final Object ioLock = new Object();

    private ParcelFileDescriptor tun;
    private Thread reader;
    private FileDescriptor wakeWrite;
    private ExecutorService dnsPool;

    private volatile Set<String> blocked = Collections.emptySet();
    private volatile List<InetAddress> upstreams = Collections.emptyList();
    private volatile String privateDnsName;

    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback netCb;
    private CarDetector car;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            if (running) main.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        BlockState st = BlockState.tickNow(this);
        goForeground(st); // sempre, para cumprir a regra do startForegroundService
        if (!st.active) {
            finishBlock(false);
            return START_NOT_STICKY;
        }
        blocked = Domains.withDoh(st.domains);
        if (!running) {
            running = true;
            Watchdog.schedule(this);
            cm = getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            onLinkProps(n == null ? null : cm.getLinkProperties(n), false);
            registerNetworkCallback();
            car = new CarDetector(this, this::onCarChanged);
            car.start();
            control.execute(this::establish);
            main.removeCallbacks(ticker);
            main.postDelayed(ticker, TICK_MS);
        }
        return START_STICKY;
    }

    private void goForeground(BlockState st) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifs.ID_ONGOING, Notifs.ongoing(this, st),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(Notifs.ID_ONGOING, Notifs.ongoing(this, st));
        }
    }

    private void refresh() {
        BlockState st = BlockState.tickNow(this);
        if (!st.active) {
            finishBlock(true);
            return;
        }
        blocked = Domains.withDoh(st.domains);
        try {
            getSystemService(NotificationManager.class).notify(Notifs.ID_ONGOING, Notifs.ongoing(this, st));
        } catch (SecurityException ignored) { }
    }

    // ---------------------------------------------------------------- carro / Android Auto

    private void onCarChanged(boolean connected) {
        if (!running) return;
        paused = connected;
        if (connected) {
            control.execute(this::stopIo);   // derruba a VPN: o Android Auto não abre com VPN ativa
        } else {
            control.execute(this::establish); // carro desconectado: volta a bloquear
        }
        refresh();
    }

    // ---------------------------------------------------------------- rede / DNS da rede atual

    private void registerNetworkCallback() {
        netCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                onLinkProps(cm.getLinkProperties(network), true);
            }
            @Override public void onLinkPropertiesChanged(Network network, LinkProperties lp) {
                onLinkProps(lp, true);
            }
        };
        try {
            // Como este app é excluído da própria VPN, a rede padrão dele é a rede "real" (Wi-Fi/4G/5G).
            cm.registerDefaultNetworkCallback(netCb);
        } catch (RuntimeException e) {
            netCb = null;
        }
    }

    private void onLinkProps(LinkProperties lp, boolean mayRestart) {
        List<InetAddress> ups = new ArrayList<>();
        String pd = null;
        if (lp != null) {
            for (InetAddress a : lp.getDnsServers()) {
                if (!VPN_DNS.equals(a.getHostAddress())) ups.add(a);
            }
            if (lp.isPrivateDnsActive()) pd = lp.getPrivateDnsServerName(); // só no modo "nome do host"
        }
        upstreams = ups;
        if (!Objects.equals(pd, privateDnsName)) {
            privateDnsName = pd;
            if (mayRestart && running) {
                control.execute(this::establish); // refaz as rotas para cobrir o novo DNS privado
                if (pd != null) {
                    Notifs.alert(this, "DNS privado detectado",
                            "Enquanto o bloqueio estiver ativo, o DNS privado \"" + pd + "\" fica bloqueado "
                                    + "e a internet pode parar. Em Configurações > Conexões > Mais configurações "
                                    + "de conexão > DNS privado, escolha \"Automático\".");
                }
            }
        }
    }

    private List<InetAddress> currentUpstreams() {
        List<InetAddress> l = new ArrayList<>(upstreams);
        try {
            l.add(InetAddress.getByName("1.1.1.1"));
            l.add(InetAddress.getByName("8.8.8.8"));
        } catch (IOException ignored) { }
        return l;
    }

    // ---------------------------------------------------------------- interface VPN

    /**
     * Apps que ficam fora da VPN. O Android Auto recusa conectar quando detecta uma VPN
     * ("Erro de comunicação 21"), então ele e o próprio app são excluídos.
     */
    private List<String> excludedApps() {
        return Arrays.asList(
                getPackageName(),
                "com.google.android.projection.gearhead",          // Android Auto
                "com.google.android.apps.automotive.templates.host" // apps de navegação no Auto
        );
    }

    private void establish() {
        if (!running || paused) return;
        try {
            Builder b = new Builder();
            b.setSession(getString(R.string.app_name));
            b.addAddress(VPN_ADDR, 32);
            b.addAddress(VPN_ADDR6, 128);
            b.addDnsServer(VPN_DNS);
            b.addRoute(VPN_DNS, 32);
            for (String r : Domains.DOH_ROUTES) {
                String[] p = r.split("/");
                b.addRoute(p[0], Integer.parseInt(p[1]));
            }
            String pd = privateDnsName;
            if (pd != null) {
                try {
                    for (InetAddress a : InetAddress.getAllByName(pd)) {
                        b.addRoute(a, a instanceof Inet4Address ? 32 : 128);
                    }
                } catch (IOException ignored) { }
            }
            for (String pkg : excludedApps()) {
                try {
                    b.addDisallowedApplication(pkg);
                } catch (PackageManager.NameNotFoundException ignored) {
                    // app não instalado
                }
            }
            b.setBlocking(true);
            b.setMetered(false);
            b.setConfigureIntent(Notifs.openApp(this));
            ParcelFileDescriptor pfd = b.establish();
            if (pfd == null) { // permissão de VPN revogada
                main.post(this::interrupted);
                return;
            }
            startIo(pfd);
        } catch (Exception e) {
            Log.e(TAG, "Falha ao criar a VPN", e);
            main.post(this::interrupted);
        }
    }

    private void startIo(ParcelFileDescriptor pfd) throws ErrnoException {
        synchronized (ioLock) {
            stopIo();
            FileDescriptor[] pipe = Os.pipe();
            tun = pfd;
            wakeWrite = pipe[1];
            dnsPool = Executors.newFixedThreadPool(6);
            final ExecutorService pool = dnsPool;
            final FileOutputStream out = new FileOutputStream(pfd.getFileDescriptor());
            final FileDescriptor wakeRead = pipe[0];
            reader = new Thread(() -> readLoop(pfd, wakeRead, out, pool), "tun-reader");
            reader.start();
        }
    }

    private void stopIo() {
        synchronized (ioLock) {
            if (wakeWrite != null) {
                try { Os.close(wakeWrite); } catch (ErrnoException ignored) { }
                wakeWrite = null;
            }
            if (reader != null) {
                try { reader.join(1500); } catch (InterruptedException ignored) { }
                reader = null;
            }
            if (dnsPool != null) {
                dnsPool.shutdownNow();
                dnsPool = null;
            }
            if (tun != null) {
                try { tun.close(); } catch (IOException ignored) { }
                tun = null;
            }
        }
    }

    private void readLoop(ParcelFileDescriptor pfd, FileDescriptor wakeRead,
                          FileOutputStream out, ExecutorService pool) {
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        StructPollfd tunPoll = new StructPollfd();
        tunPoll.fd = pfd.getFileDescriptor();
        tunPoll.events = (short) OsConstants.POLLIN;
        StructPollfd wakePoll = new StructPollfd();
        wakePoll.fd = wakeRead;
        wakePoll.events = (short) (OsConstants.POLLIN | OsConstants.POLLHUP);
        byte[] buf = new byte[32767];
        try {
            while (true) {
                tunPoll.revents = 0;
                wakePoll.revents = 0;
                try {
                    Os.poll(new StructPollfd[]{tunPoll, wakePoll}, -1);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR) continue;
                    break;
                }
                if (wakePoll.revents != 0) break;
                if ((tunPoll.revents & OsConstants.POLLIN) != 0) {
                    int n = in.read(buf);
                    if (n > 0) handlePacket(Arrays.copyOf(buf, n), out, pool);
                } else if (tunPoll.revents != 0) {
                    break;
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Leitura da VPN encerrada", e);
        } finally {
            try { Os.close(wakeRead); } catch (ErrnoException ignored) { }
        }
    }

    private void handlePacket(byte[] pkt, FileOutputStream out, ExecutorService pool) {
        DnsPacket.Udp p = DnsPacket.parseUdp(pkt, pkt.length);
        if (p == null || p.dstPort != 53) return; // DoH/DoT/QUIC para resolvedores públicos: descarta
        String q = DnsPacket.questionName(p.payload);
        if (q != null && Domains.isBlocked(q, blocked)) {
            byte[] r = DnsPacket.nxdomain(p.payload);
            if (r != null) write(out, DnsPacket.buildReply(p, r));
            return;
        }
        try {
            pool.execute(() -> forward(p, out));
        } catch (RejectedExecutionException ignored) { }
    }

    private void forward(DnsPacket.Udp p, FileOutputStream out) {
        for (InetAddress server : currentUpstreams()) {
            try (DatagramSocket s = new DatagramSocket()) {
                protect(s);
                s.setSoTimeout(3000);
                s.send(new DatagramPacket(p.payload, p.payload.length, server, 53));
                byte[] rb = new byte[4096];
                DatagramPacket rp = new DatagramPacket(rb, rb.length);
                s.receive(rp);
                if (rp.getLength() >= 2 && rb[0] == p.payload[0] && rb[1] == p.payload[1]) {
                    write(out, DnsPacket.buildReply(p, Arrays.copyOf(rb, rp.getLength())));
                    return;
                }
            } catch (IOException ignored) {
                // tenta o próximo servidor
            }
        }
    }

    private static void write(FileOutputStream out, byte[] pkt) {
        synchronized (out) {
            try {
                out.write(pkt);
            } catch (IOException ignored) { }
        }
    }

    // ---------------------------------------------------------------- encerramento

    private void teardown() {
        running = false;
        paused = false;
        if (car != null) {
            car.stop();
            car = null;
        }
        main.removeCallbacks(ticker);
        if (netCb != null && cm != null) {
            try { cm.unregisterNetworkCallback(netCb); } catch (RuntimeException ignored) { }
            netCb = null;
        }
        stopIo();
    }

    /** O prazo acabou (ou não havia bloqueio). */
    private void finishBlock(boolean announce) {
        teardown();
        Watchdog.cancel(this);
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (announce) Notifs.alert(this, "Bloqueio encerrado", "Os sites foram liberados.");
        stopSelf();
    }

    /** A VPN caiu antes do prazo (desligada nas configurações ou substituída por outra VPN). */
    private void interrupted() {
        BlockState st = BlockState.tickNow(this);
        teardown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (st.active) Notifs.needsReactivation(this, st);
        stopSelf();
    }

    @Override
    public void onRevoke() {
        interrupted();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        if (running) teardown();
        control.shutdownNow();
        super.onDestroy();
    }
}
