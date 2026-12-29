package com.g34.optimizer;

/** Leitura de rede/VPN usada apenas no perfil cloud gaming; não altera conectividade. */
final class NetworkCheck {
    private NetworkCheck() { }

    static CommandResult read(ShizukuCommandRunner runner) throws Exception {
        return runner.execute("dumpsys", "connectivity");
    }

    static String summarize(CommandResult result) {
        if (!result.succeeded()) return "leitura indisponível: " + result.detail();
        String dump = result.stdout;
        if (dump.contains("TRANSPORT_VPN") || dump.contains("VPN") || dump.contains("VpnNetworkAgent")) {
            return "há referência a VPN na saída do ConnectivityService; conferir rota ativa";
        }
        return "estado de conectividade lido; VPN ativa não identificada no trecho retornado";
    }
}
