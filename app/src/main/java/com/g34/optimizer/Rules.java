package com.g34.optimizer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Regras do modo unico, "Estabilidade Gamer". Sem Android, para testar. */
public final class Rules {
    public static final String MODE = "Estabilidade Gamer";

    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    private static final Pattern CURRENT_MODE =
            Pattern.compile("current mode: (standard|performance|battery|custom)\\b");
    private static final Pattern MODES = Pattern.compile("available game modes: \\[([a-z, ]*)\\]");
    private static final Pattern PRESSURE = Pattern.compile("(?m)^some avg10=([0-9]+(?:\\.[0-9]+)?)\\b");
    // Formato real do "cmd game list-configs" no Android 15:
    // Modes: {4=[Game Mode:4,Scaling:-1.0,Use Angle:false,Fps:60,Loading Boost Duration:-1]}
    private static final Pattern CUSTOM_MODE = Pattern.compile("\\[Game Mode:4\\b([^\\]]*)\\]");
    private static final Pattern OTHER_MODE = Pattern.compile("\\[Game Mode:[0-35-9]\\b");
    private static final Pattern FPS = Pattern.compile(",Fps:([0-9]+)\\b");

    private Rules() { }

    /** Conversa, voz e musica: protegidos ate o usuario desmarcar. */
    static final java.util.Set<String> PROTECTED_DEFAULT = java.util.Collections.unmodifiableSet(
            new java.util.HashSet<>(java.util.Arrays.asList("com.whatsapp", "com.whatsapp.w4b",
                    "org.telegram.messenger", "com.discord", "com.facebook.orca", "com.spotify.music",
                    "com.google.android.apps.youtube.music", "deezer.android.app",
                    "com.google.android.apps.messaging")));

    /** Banco, pagamento, autenticador e VPN: avisos e conexao nao podem atrasar. */
    static boolean sensitive(String pkg) {
        String name = pkg.toLowerCase(java.util.Locale.ROOT);
        for (String part : new String[]{"bank", "banco", "vpn", "authenticator", "br.gov.", "com.nu.production",
                "intermedium", "com.itau", "bradesco", "santander", "br.com.bb.", "caixa", "mercadopago",
                "picpay", "c6bank", "com.paypal", "wallet"}) {
            if (name.contains(part)) return true;
        }
        return false;
    }

    /** App do sistema so pode ser limitado se for um dos pesados conhecidos; protegido, nunca. */
    static boolean canLimit(String pkg, boolean systemApp, boolean knownHeavy, java.util.Set<String> protectedApps) {
        return validPackage(pkg) && !sensitive(pkg) && !protectedApps.contains(pkg) && (!systemApp || knownHeavy);
    }

    /**
     * Limita somente execucao em segundo plano nos apps escolhidos.
     * Nao altera standby bucket: ele controla principalmente jobs/alarmes e o Android o reclassifica sozinho.
     */
    public static List<Engine.Change> changes(String game, Collection<String> apps, boolean dnd) {
        return changes(game, apps, dnd, "60");
    }

    public static List<Engine.Change> changes(String game, Collection<String> apps, boolean dnd, String gameFps) {
        if (gameFps == null || !gameFps.matches("45|60")) throw new IllegalArgumentException("limite FPS invalido");
        List<Engine.Change> list = new ArrayList<>();
        // Mantem a tela em 60 Hz durante qualquer jogo; restaura os valores ao sair.
        list.add(new Engine.Change(Engine.DISPLAY_REFRESH, "sistema", "60.0|60.0"));
        // Tenta limitar qualquer jogo reconhecido a 60 FPS pelo Game Mode.
        // ShellDevice so aplica se o Android oferecer custom e nao houver override preexistente.
        list.add(new Engine.Change(Engine.GAME_MODE, game, "custom|" + gameFps));
        // Perfil global temporario: so e aplicado apos leitura verificavel e filtro termico no motor.
        list.add(new Engine.Change(Engine.FIXED_PERFORMANCE, "sistema", "true"));
        for (String app : apps) {
            if (!validPackage(app) || app.equals(game)) continue;
            // Duas protecoes independentes de AppOps: execucao em segundo plano
            // e inicio de operacoes em segundo plano. Ambas sao registradas e restauradas.
            list.add(new Engine.Change(Engine.BACKGROUND, app, "ignore"));
            list.add(new Engine.Change(Engine.RUN_IN_BACKGROUND, app, "ignore"));
        }
        if (dnd) list.add(new Engine.Change(Engine.DND, "sistema", "1"));
        return list;
    }



    /** Le apenas os parsers de saidas usados pelo adaptador; nao ativa limpeza de memoria. */
    static double parsePressure(String text) {
        Matcher m = PRESSURE.matcher(text);
        return m.find() ? Double.parseDouble(m.group(1)) : Double.NaN;
    }

    /** Saida de "am get-standby-bucket PKG": um numero conhecido. */
    public static String parseBucket(String output) {
        String value = output.trim();
        return value.matches("5|10|20|30|40|45|50") ? value : null;
    }

    public static boolean validPackage(String pkg) {
        return pkg != null && PACKAGE.matcher(pkg).matches();
    }

    /** Le a saida de "cmd appops get PKG RUN_ANY_IN_BACKGROUND". null = nao reconhecida. */
    public static String parseBackground(String output) {
        return parseOp(output, "RUN_ANY_IN_BACKGROUND");
    }

    public static String parseOp(String output, String op) {
        boolean none = false;
        String mode = null;
        String stock = null;
        for (String raw : output.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("Uid mode:")) return null; // modo por UID tem prioridade: nao mexer
            if (line.equals("No operations.")) none = true;
            if (line.startsWith("Default mode:")) {
                String value = line.substring("Default mode:".length()).trim();
                if (value.matches("allow|ignore|deny|foreground")) stock = value;
            }
            if (line.startsWith(op + ":")) {
                String value = line.substring(line.indexOf(':') + 1).split(";")[0].trim();
                if (!value.matches("allow|ignore|deny|default|foreground")) return null;
                mode = value;
            }
        }
        if (mode != null) return mode;
        // Sem operacao gravada vale o padrao informado. Gravar "default" restringiria o app.
        return none ? stock : null;
    }

    public static String parseCurrentMode(String output) {
        Matcher m = CURRENT_MODE.matcher(output);
        return m.find() ? m.group(1) : null;
    }

    /** Le o FPS apenas da intervencao custom (modo 4), nunca de outro modo. "0" = sem limite. */
    public static String parseCustomFps(String output) {
        Matcher mode = CUSTOM_MODE.matcher(output);
        if (!mode.find()) return "0";
        Matcher fps = FPS.matcher(mode.group(1));
        return fps.find() ? fps.group(1) : "0";
    }

    /** O Android respondeu que o jogo nao tem nenhuma intervencao? */
    public static boolean noInterventions(String configs) {
        return configs.contains("No intervention found");
    }

    /** Ha ajustes de outros modos (de fabrica ou de outra ferramenta) que nao podem ser apagados? */
    public static boolean hasOtherModes(String configs) {
        return OTHER_MODE.matcher(configs).find();
    }

    public static boolean hasCustomConfig(String output) {
        return CUSTOM_MODE.matcher(output).find();
    }

    public static String gameModeState(String modes, String configs) {
        String mode = parseCurrentMode(modes);
        // O limite personalizado so vale com o modo "custom" escolhido; fora dele fica guardado sem efeito.
        String fps = "custom".equals(mode) ? parseCustomFps(configs) : "0";
        return mode == null ? null : mode + "|" + fps;
    }

    public static boolean modeAvailable(String output, String mode) {
        Matcher m = MODES.matcher(output);
        if (!m.find()) return false;
        for (String item : m.group(1).split(",")) {
            if (item.trim().equals(mode)) return true;
        }
        return false;
    }
}
