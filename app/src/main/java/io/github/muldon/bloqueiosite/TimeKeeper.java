package io.github.muldon.bloqueiosite;

/**
 * Contagem do tempo restante usando o relógio monotônico (elapsedRealtime), que não muda quando
 * o usuário altera a data/hora do sistema. Assim, adiantar o relógio não encerra o bloqueio.
 */
public final class TimeKeeper {
    private TimeKeeper() {}

    /**
     * Tempo decorrido desde o último registro. Se o aparelho reiniciou nesse meio-tempo, o período
     * desligado não é descontado (regra mais rígida: desligar o celular não "gasta" o bloqueio).
     */
    public static long elapsedSince(long lastTickElapsed, int lastBootCount,
                                    long nowElapsed, int nowBootCount) {
        boolean rebooted = (lastBootCount >= 0 && nowBootCount >= 0 && lastBootCount != nowBootCount)
                || nowElapsed < lastTickElapsed;
        return rebooted ? 0 : nowElapsed - lastTickElapsed;
    }
}
