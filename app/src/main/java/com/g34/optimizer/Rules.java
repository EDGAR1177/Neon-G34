package com.g34.optimizer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Perfis e interpretacao das respostas do Android. Sem dependencias do Android. */
public final class Rules {
    public static final int NONE = 0, ECONOMY = 1, BALANCED = 2, EXTREME = 3;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    private static final Pattern CURRENT_MODE =
            Pattern.compile("current mode: (standard|performance|battery|custom)\\b");
    private static final Pattern MODES = Pattern.compile("available game modes: \\[([a-z, ]*)\\]");

    private Rules() { }

    public static String name(int profile) {
        switch (profile) {
            case ECONOMY: return "Economia de bateria";
            case BALANCED: return "Equilibrado";
            case EXTREME: return "Extreme";
            default: return "Nenhum";
        }
    }

    public static int monitorSeconds(int profile) {
        return profile == ECONOMY ? 60 : profile == EXTREME ? 20 : 30;
    }

    /** gameMode e dnd = usuario autorizou; hot = aquecimento severo. */
    public static List<Engine.Change> changes(int profile, String game, Collection<String> apps,
            boolean gameMode, boolean dnd, boolean hot) {
        List<Engine.Change> list = new ArrayList<>();
        if (profile == NONE) return list;
        String bucket = profile == BALANCED ? "30" : "40"; // 30 = frequent, 40 = rare
        for (String app : apps) {
            if (!validPackage(app) || app.equals(game)) continue;
            // A faixa vai antes do bloqueio, que pode trava-la.
            list.add(new Engine.Change(Engine.BUCKET, app, bucket));
            list.add(new Engine.Change(Engine.BACKGROUND, app, "ignore"));
            if (profile != BALANCED) list.add(new Engine.Change(Engine.WAKE_LOCK, app, "ignore"));
            if (profile == EXTREME) list.add(new Engine.Change(Engine.RUN_IN_BACKGROUND, app, "ignore"));
        }
        if (gameMode && validPackage(game) && profile != BALANCED && !(hot && profile == EXTREME)) {
            list.add(new Engine.Change(Engine.GAME_MODE, game, profile == ECONOMY ? "battery" : "performance"));
        }
        if (dnd && profile != ECONOMY && validPackage(game)) {
            list.add(new Engine.Change(Engine.DND, "sistema", "1"));
        }
        return list;
    }

    /** Equilibrado e Extreme liberam a memoria dos apps escolhidos ao ativar. */
    public static boolean freesMemory(int profile) {
        return profile == BALANCED || profile == EXTREME;
    }

    /** So o Extreme repete durante o jogo: memoria apertada, sem calor severo, a cada 5 min no maximo. */
    public static boolean freesAgain(int profile, long freeMb, boolean lowMemory, boolean hot, long seconds) {
        return profile == EXTREME && !hot && seconds >= 300 && (lowMemory || freeMb < 600);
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

    public static boolean modeAvailable(String output, String mode) {
        Matcher m = MODES.matcher(output);
        if (!m.find()) return false;
        for (String item : m.group(1).split(",")) {
            if (item.trim().equals(mode)) return true;
        }
        return false;
    }
}
