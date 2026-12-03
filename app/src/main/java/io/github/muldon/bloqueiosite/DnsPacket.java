package io.github.muldon.bloqueiosite;

import java.util.Arrays;

/** Leitura de pacotes IPv4/IPv6 + UDP vindos da interface TUN e montagem das respostas DNS. */
public final class DnsPacket {
    private DnsPacket() {}

    public static final class Udp {
        public int version;
        public byte[] srcAddr, dstAddr;
        public int srcPort, dstPort;
        public byte[] payload;
    }

    static int u16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    static void put16(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 8);
        b[off + 1] = (byte) v;
    }

    /** Retorna o datagrama UDP contido no pacote IP, ou null se não for UDP válido. */
    public static Udp parseUdp(byte[] b, int len) {
        if (len < 1) return null;
        int ver = (b[0] & 0xff) >>> 4;
        Udp p = new Udp();
        p.version = ver;
        int udp, end;
        if (ver == 4) {
            if (len < 20) return null;
            int ihl = (b[0] & 0x0f) * 4;
            if (ihl < 20) return null;
            int total = u16(b, 2);
            if (total > len || total < ihl + 8) return null;
            if ((u16(b, 6) & 0x3fff) != 0) return null; // fragmentado
            if ((b[9] & 0xff) != 17) return null;
            p.srcAddr = Arrays.copyOfRange(b, 12, 16);
            p.dstAddr = Arrays.copyOfRange(b, 16, 20);
            udp = ihl;
            end = total;
        } else if (ver == 6) {
            if (len < 48) return null;
            int plen = u16(b, 4);
            if (40 + plen > len || plen < 8) return null;
            if ((b[6] & 0xff) != 17) return null; // sem cabeçalhos de extensão
            p.srcAddr = Arrays.copyOfRange(b, 8, 24);
            p.dstAddr = Arrays.copyOfRange(b, 24, 40);
            udp = 40;
            end = 40 + plen;
        } else {
            return null;
        }
        p.srcPort = u16(b, udp);
        p.dstPort = u16(b, udp + 2);
        int ulen = u16(b, udp + 4);
        if (ulen < 8 || udp + ulen > end) return null;
        p.payload = Arrays.copyOfRange(b, udp + 8, udp + ulen);
        return p;
    }

    /** Offset logo após o fim da primeira pergunta (nome + tipo + classe), ou -1. */
    static int questionEnd(byte[] dns) {
        if (dns.length < 12 || u16(dns, 4) < 1) return -1;
        int p = 12;
        while (true) {
            if (p >= dns.length) return -1;
            int l = dns[p] & 0xff;
            if (l == 0) { p++; break; }
            if ((l & 0xc0) != 0) return -1; // compressão não é usada em perguntas
            p += 1 + l;
            if (p - 12 > 255) return -1;
        }
        return p + 4 <= dns.length ? p + 4 : -1;
    }

    /** Nome perguntado na consulta DNS, em minúsculas, sem ponto final. Null se malformado. */
    public static String questionName(byte[] dns) {
        if (questionEnd(dns) < 0) return null;
        StringBuilder sb = new StringBuilder();
        int p = 12;
        while (true) {
            int l = dns[p] & 0xff;
            if (l == 0) break;
            if (sb.length() > 0) sb.append('.');
            for (int i = 1; i <= l; i++) sb.append(Character.toLowerCase((char) (dns[p + i] & 0xff)));
            p += 1 + l;
        }
        return sb.toString();
    }

    /** Resposta NXDOMAIN ("domínio não existe") para a consulta. */
    public static byte[] nxdomain(byte[] query) {
        int end = questionEnd(query);
        if (end < 0) return null;
        byte[] r = Arrays.copyOf(query, end);
        r[2] = (byte) (0x80 | (query[2] & 0x79)); // QR=1, mantém opcode e RD
        r[3] = (byte) (0x80 | 0x03);              // RA=1, RCODE=3
        put16(r, 4, 1);
        put16(r, 6, 0);
        put16(r, 8, 0);
        put16(r, 10, 0);
        return r;
    }

    private static long sum(byte[] b, int off, int len, long acc) {
        int i = off;
        for (; i + 1 < off + len; i += 2) acc += u16(b, i);
        if (i < off + len) acc += (b[i] & 0xff) << 8;
        return acc;
    }

    private static int fold(long acc) {
        while ((acc >>> 16) != 0) acc = (acc & 0xffff) + (acc >>> 16);
        return (int) (~acc & 0xffff);
    }

    /** Monta o pacote IP de resposta (origem/destino invertidos) carregando a resposta DNS. */
    public static byte[] buildReply(Udp req, byte[] dns) {
        int ulen = 8 + dns.length;
        byte[] p;
        int udp;
        long pseudo;
        if (req.version == 4) {
            p = new byte[20 + ulen];
            p[0] = 0x45;
            put16(p, 2, p.length);
            p[6] = 0x40; // DF
            p[8] = 64;
            p[9] = 17;
            System.arraycopy(req.dstAddr, 0, p, 12, 4);
            System.arraycopy(req.srcAddr, 0, p, 16, 4);
            put16(p, 10, fold(sum(p, 0, 20, 0)));
            udp = 20;
            pseudo = sum(p, 12, 8, 0) + 17 + ulen;
        } else {
            p = new byte[40 + ulen];
            p[0] = 0x60;
            put16(p, 4, ulen);
            p[6] = 17;
            p[7] = 64;
            System.arraycopy(req.dstAddr, 0, p, 8, 16);
            System.arraycopy(req.srcAddr, 0, p, 24, 16);
            udp = 40;
            pseudo = sum(p, 8, 32, 0) + 17 + ulen;
        }
        put16(p, udp, req.dstPort);
        put16(p, udp + 2, req.srcPort);
        put16(p, udp + 4, ulen);
        System.arraycopy(dns, 0, p, udp + 8, dns.length);
        int c = fold(sum(p, udp, ulen, pseudo));
        put16(p, udp + 6, c == 0 ? 0xffff : c);
        return p;
    }
}
