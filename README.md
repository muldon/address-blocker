# Bloqueio de Site (Android)

App para bloquear um ou mais sites no celular por um período definido. Depois de iniciado, o bloqueio
não tem botão de cancelar: ele só termina quando o tempo acaba.

## Como funciona

- O app cria uma "VPN" **local**: nada sai do aparelho e nenhum servidor externo é usado.
- Só as consultas de DNS passam por ela. Para os sites bloqueados (e todos os subdomínios deles) a
  resposta é "domínio não existe". O resto segue normalmente para o DNS da sua rede.
- O bloqueio vale para **todos os navegadores e apps** (Chrome, Samsung Internet, o app do próprio site etc.).
- Ele barra também os DNS "seguros" conhecidos (DoH/DoT do Google, Cloudflare, Quad9, AdGuard, NextDNS
  e outros), para que o navegador não contorne o filtro.
- O tempo é contado pelo relógio interno do sistema, então mudar a data e a hora não encerra o bloqueio.
  Se o celular ficar desligado, esse tempo **não** é descontado.
- Durante o bloqueio dá para **acrescentar** sites e tempo, mas não remover.
- **Android Auto:** ele não abre com nenhuma VPN ativa (erro de comunicação 21). Por isso o bloqueio
  pausa sozinho enquanto o celular está conectado ao carro por Bluetooth e volta quando desconecta.
  O tempo continua correndo. Conta como carro o aparelho escolhido no app ou qualquer som automotivo
  Bluetooth. Durante um bloqueio não dá para trocar o carro escolhido.
- O bloqueio volta sozinho ao reiniciar o celular. A cada ~15 min o app confere se ele continua rodando.

## Compilar e instalar no Galaxy S25

1. Abra a pasta no **Android Studio** (Ladybug ou mais novo) e aguarde a sincronização do Gradle.
2. No celular, ative as **Opções do desenvolvedor**: Configurações > Sobre o telefone >
   Informações do software > toque 7 vezes em "Número de compilação".
   Depois ative a **Depuração USB**.
3. Conecte o celular ao PC e clique em **Run ▶** no Android Studio.
   - Alternativa: menu *Build > Build APK(s)*, copie `app/build/outputs/apk/debug/app-debug.apk`
     para o celular e instale (permita "instalar apps desconhecidos").
   - Pela linha de comando: `./gradlew assembleDebug`.
4. Abra o app, digite os sites e a duração, toque em **Iniciar bloqueio** e aceite a permissão de VPN.
5. Recomendado: toque em **Permitir rodar sem restrição de bateria**. Em *Configurações > Aplicativos >
   Bloqueio de Site > Bateria*, deixe em **Irrestrito** para que o sistema da Samsung não feche o app.

## Para o bloqueio funcionar bem

- Em *Configurações > Conexões > Mais configurações de conexão > DNS privado*, use **Automático** ou
  **Desativado**. Com um nome de host definido, a internet para durante o bloqueio, porque esse DNS é barrado.
- No Chrome, deixe *Configurações > Privacidade e segurança > Usar DNS seguro* em "Com seu provedor de
  serviços atual". Com um provedor específico, o Chrome fica sem internet durante o bloqueio.
- Depois de iniciar, feche e reabra o navegador para descartar o cache de DNS.

## Limitações (modo simples)

Este app **dificulta**, mas não torna o bloqueio impossível de burlar. Ainda é possível:

- desligar a VPN em *Configurações > Conexões > Mais configurações de conexão > VPN*. Nesse caso o app
  avisa e religa o bloqueio quando é reaberto;
- desinstalar o app ou limpar os dados dele;
- ativar outro app de VPN (só pode haver uma VPN ativa por vez);
- usar navegadores com VPN ou proxy embutido (ex.: Opera com VPN).

A "VPN sempre ativa" do Android está desligada de propósito, para que a VPN possa sair ao fim do prazo.

Para um bloqueio realmente inviolável, o caminho é o modo *Device Owner* (configurado via adb, com as
contas removidas temporariamente), que pode ser adicionado numa versão futura.

## Estrutura

| Arquivo | Papel |
|---|---|
| `MainActivity.java` | Tela: sites, duração, confirmação, status |
| `BlockVpnService.java` | VPN local que filtra o DNS |
| `DnsPacket.java` | Leitura de pacotes IP/UDP e montagem das respostas DNS |
| `Domains.java` | Normalização dos sites e listas de DoH |
| `BlockState.java` / `TimeKeeper.java` | Estado persistido e contagem do tempo |
| `BootReceiver.java` / `Watchdog.java` | Religa após reiniciar e faz a verificação periódica |
| `Notifs.java` | Notificações |
