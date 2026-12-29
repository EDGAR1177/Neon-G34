package com.g34.optimizer;


/** Leitura e escrita dos ajustes pelo servico shell. Sem Shizuku aqui, para poder testar. */
abstract class ShellDevice implements Engine.Device {
    abstract IDiagnostics service() throws Exception;

    Exception fail(String message) {
        return new Exception(message);
    }

    private static String op(String type) {
        if (type.equals(Engine.WAKE_LOCK)) return "WAKE_LOCK";
        return type.equals(Engine.RUN_IN_BACKGROUND) ? "RUN_IN_BACKGROUND" : null;
    }

    /** Devolve o texto se o comando saiu com 0; senao lanca excecao. */
    String text(String response) throws Exception {
        int newline = response.indexOf('\n');
        String code = newline < 0 ? response : response.substring(0, newline);
        String text = newline < 0 ? "" : response.substring(newline + 1);
        if (!code.equals("0")) throw fail("comando falhou (" + code + "): " + shortText(text));
        return text;
    }

    @Override
    public String read(String type, String pkg) throws Exception {
        String output;
        String value;
        if (op(type) != null) {
            output = text(service().getOp(pkg, op(type)));
            value = Rules.parseOp(output, op(type));
        } else if (type.equals(Engine.DND)) {
            output = text(service().getDnd());
            value = output.trim().matches("[0-3]") ? output.trim() : null;
        } else if (type.equals(Engine.BACKGROUND)) {
            output = text(service().getBackground(pkg));
            value = Rules.parseBackground(output);
        } else if (type.equals(Engine.BUCKET)) {
            output = text(service().getBucket(pkg));
            value = Rules.parseBucket(output);
        } else if (type.equals(Engine.FIXED_PERFORMANCE)) {
            output = text(service().getFixedPerformance());
            value = output.trim().matches("true|false") ? output.trim() : null;
        } else if (type.equals(Engine.DISPLAY_REFRESH)) {
            output = text(service().getDisplayRefresh());
            value = output.trim().matches("(?s)(?:unset|[0-9]+(?:\\.[0-9]+)?)\\|(?:unset|[0-9]+(?:\\.[0-9]+)?)")
                    ? output.trim() : null;
        } else if (type.equals(Engine.GAME_MODE)) {
            String modes = text(service().listModes(pkg));
            String configs = text(service().listConfigs(pkg));
            output = modes + "\n" + configs;
            value = Rules.gameModeState(modes, configs);
        } else {
            throw fail("tipo de ajuste desconhecido");
        }
        if (value == null) throw fail("resposta nao reconhecida: " + shortText(output));
        return value;
    }

    @Override
    public void write(String type, String pkg, String value) throws Exception {
        if (op(type) != null) text(service().setOp(pkg, op(type), value));
        else if (type.equals(Engine.DND)) text(service().setDnd(value));
        else if (type.equals(Engine.BACKGROUND)) text(service().setBackground(pkg, value));
        else if (type.equals(Engine.BUCKET)) text(service().setBucket(pkg, value));
        else if (type.equals(Engine.DISPLAY_REFRESH)) text(service().setDisplayRefresh(value));
        else if (type.equals(Engine.FIXED_PERFORMANCE)) {
            if (!value.matches("true|false")) throw fail("estado de desempenho fixo invalido");
            text(service().setFixedPerformance(value));
        }
        else if (type.equals(Engine.GAME_MODE)) {
            String[] state = value.split("\\|", -1);
            if (state.length != 2 || !state[0].matches("standard|performance|battery|custom")
                    || !state[1].matches("0|45|60")) throw fail("estado de Game Mode invalido");
            if (state[0].equals("custom") && state[1].matches("45|60")) {
                // Android aplica o modo custom ao executar "cmd game set".
                text(service().setGameModeFps(pkg, state[1]));
            } else {
                // O reset sem --mode remove somente overrides do usuario; a preflight exige
                // que nao existam overrides anteriores, preservando as configuracoes OEM.
                text(service().resetGameModeConfig(pkg));
                text(service().setGameMode(pkg, state[0]));
            }
        } else throw fail("tipo de ajuste desconhecido");
    }

    @Override
    public String unsupported(String type, String pkg, String value) throws Exception {
        if (type.equals(Engine.FIXED_PERFORMANCE)) {
            try { read(type, pkg); return null; }
            catch (Exception e) { return "Power HAL nao expoe estado verificavel do modo fixo; mantido"; }
        }
        if (type.equals(Engine.BUCKET)) {
            // So mexe em faixas que da para restaurar e nunca afrouxa uma mais restrita.
            String now = read(type, pkg);
            return now.matches("10|20|30|40") ? null : "faixa " + now + " mantida (isenta ou mais restrita)";
        }
        if (!type.equals(Engine.GAME_MODE)) return null;
        // Protecao da tela: nao trocar o modo se houver reducao de resolucao configurada.
        String overlay = text(service().getOverlay(pkg));
        if (overlay.contains("downscaleFactor")) {
            return "o sistema tem reducao de resolucao configurada para este jogo";
        }
        String configs = text(service().listConfigs(pkg));
        String skipReason = Rules.gameModeSkipReason(configs);
        if (skipReason != null) return skipReason;
        if (!Rules.noInterventions(configs)) {
            return "o Android ja possui intervencoes configuradas para o jogo; mantidas";
        }
        String modes = text(service().listModes(pkg));
        if (!Rules.modeAvailable(modes, "custom")) {
            return "o Android nao oferece modo personalizado para este jogo; mantido";
        }
        if ("custom".equals(Rules.parseCurrentMode(modes))) {
            return "o jogo ja usa um modo personalizado; mantido";
        }
        if (Rules.hasCustomConfig(configs)) {
            return "ja existe uma configuracao personalizada do jogo; mantida";
        }
        return value.matches("custom\\|(45|60)") ? null : "modo personalizado solicitado invalido";
    }

    private static String shortText(String text) {
        String flat = text.replace('\n', ' ').replace('\t', ' ');
        return flat.length() > 160 ? flat.substring(0, 160) : flat;
    }
}
