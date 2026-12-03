package io.github.muldon.bloqueiosite;

import java.net.IDN;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Normalização e checagem de domínios (Java puro, sem dependências Android). */
public final class Domains {
    private Domains() {}

    /**
     * Hosts de DNS-over-HTTPS / DoT conhecidos. Durante o bloqueio eles respondem "não existe",
     * para que navegadores não contornem o filtro usando um DNS próprio.
     * "use-application-dns.net" é o sinal oficial que faz o Firefox desligar o DoH automático.
     */
    public static final String[] DOH_HOSTS = {
            "use-application-dns.net",
            "dns.google", "dns.google.com", "8888.google", "dns64.dns.google",
            "cloudflare-dns.com", "one.one.one.one", "1dot1dot1dot1.cloudflare-dns.com",
            "quad9.net",
            "doh.opendns.com", "dns.opendns.com", "doh.familyshield.opendns.com",
            "dns.adguard.com", "adguard-dns.com", "dns.adguard-dns.com",
            "dns.nextdns.io",
            "doh.cleanbrowsing.org",
            "dns.mullvad.net", "doh.mullvad.net",
            "dns.controld.com", "freedns.controld.com",
            "doh.dns.sb", "dns.alidns.com", "doh.pub", "dot.pub",
    };

    /**
     * IPs de resolvedores públicos. São roteados para dentro da VPN: DNS comum (UDP 53) para eles
     * é respondido pelo filtro; DoH/DoT (TCP 443/853, QUIC) para eles é descartado.
     */
    public static final String[] DOH_ROUTES = {
            // Google
            "8.8.8.8/32", "8.8.4.4/32",
            "2001:4860:4860::8888/128", "2001:4860:4860::8844/128",
            "2001:4860:4860::64/128", "2001:4860:4860::6464/128",
            // Cloudflare
            "1.1.1.1/32", "1.0.0.1/32", "1.1.1.2/32", "1.0.0.2/32", "1.1.1.3/32", "1.0.0.3/32",
            "2606:4700:4700::1111/128", "2606:4700:4700::1001/128",
            "2606:4700:4700::1112/128", "2606:4700:4700::1002/128",
            "2606:4700:4700::1113/128", "2606:4700:4700::1003/128",
            // Quad9
            "9.9.9.9/32", "149.112.112.112/32", "9.9.9.10/32", "149.112.112.10/32",
            "9.9.9.11/32", "149.112.112.11/32",
            "2620:fe::fe/128", "2620:fe::9/128", "2620:fe::10/128", "2620:fe::11/128",
            // OpenDNS
            "208.67.222.222/32", "208.67.220.220/32", "208.67.222.123/32", "208.67.220.123/32",
            "2620:119:35::35/128", "2620:119:53::53/128",
            // AdGuard
            "94.140.14.14/32", "94.140.15.15/32", "94.140.14.15/32", "94.140.15.16/32",
            "94.140.14.140/32", "94.140.14.141/32",
            "2a10:50c0::ad1:ff/128", "2a10:50c0::ad2:ff/128",
            // NextDNS
            "45.90.28.0/24", "45.90.30.0/24", "2a07:a8c0::/32", "2a07:a8c1::/32",
            // CleanBrowsing
            "185.228.168.9/32", "185.228.169.9/32", "185.228.168.10/32", "185.228.169.11/32",
            "185.228.168.168/32", "185.228.169.168/32",
            // Mullvad, Control D
            "194.242.2.0/24", "76.76.2.0/24", "76.76.10.0/24",
    };

    /** Converte o que o usuário digitou ("https://www.Site.com/abc") em "site.com". Null se inválido. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return null;
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int cut = s.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int k = s.indexOf(c);
            if (k >= 0 && k < cut) cut = k;
        }
        s = s.substring(0, cut);
        int at = s.lastIndexOf('@');
        if (at >= 0) s = s.substring(at + 1);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(0, colon);
        while (s.startsWith("*.") || s.startsWith(".")) s = s.substring(s.charAt(0) == '*' ? 2 : 1);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("www.")) s = s.substring(4);
        try {
            s = IDN.toASCII(s, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (s.length() > 253 || !s.matches("[a-z0-9-]+(\\.[a-z0-9-]+)+")) return null;
        return s;
    }

    /** Lê uma lista separada por linhas, espaços, vírgulas ou ponto e vírgula. Ignora inválidos. */
    public static List<String> parseList(String text) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (text != null) {
            for (String part : text.split("[\\s,;]+")) {
                String d = normalize(part);
                if (d != null) out.add(d);
            }
        }
        return new ArrayList<>(out);
    }

    /** Domínios do usuário + hosts de DoH. */
    public static Set<String> withDoh(Collection<String> userDomains) {
        HashSet<String> s = new HashSet<>(userDomains);
        Collections.addAll(s, DOH_HOSTS);
        return s;
    }

    /** true se o nome for um dos domínios ou subdomínio deles (m.site.com bate com site.com). */
    public static boolean isBlocked(String name, Set<String> blocked) {
        if (name == null || blocked.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        while (n.endsWith(".")) n = n.substring(0, n.length() - 1);
        while (!n.isEmpty()) {
            if (blocked.contains(n)) return true;
            int dot = n.indexOf('.');
            if (dot < 0) break;
            n = n.substring(dot + 1);
        }
        return false;
    }
}
