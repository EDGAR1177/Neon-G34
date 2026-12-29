package com.g34.optimizer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aplica e restaura ajustes. Regra central: so altera o que conseguiu ler e registrar antes.
 * Sem dependencias do Android, para poder ser testado.
 */
public class Engine {
    public static final String BACKGROUND = "segundo_plano";
    public static final String GAME_MODE = "modo_de_jogo";
    /** Limita a tela a 60 Hz durante o jogo e restaura os dois valores anteriores. */
    public static final String DISPLAY_REFRESH = "taxa_tela";
    /** Modo de desempenho fixo do Power HAL, temporario durante sessao fresca. */
    public static final String FIXED_PERFORMANCE = "desempenho_fixo";
    /** Faixa de espera do app. O proprio Android a muda quando o app e usado. */
    public static final String BUCKET = "faixa_de_espera";

    public static final String WAKE_LOCK = "wake_lock";
    public static final String RUN_IN_BACKGROUND = "inicio_em_segundo_plano";
    /** Nao perturbe (ajuste do sistema, nao de um app). */
    public static final String DND = "nao_perturbe";

    public interface Device {
        /** Valor atual normalizado. Lanca excecao se nao for possivel ler com seguranca. */
        String read(String type, String pkg) throws Exception;

        void write(String type, String pkg, String value) throws Exception;

        /** Motivo para nao aplicar o valor, ou null se puder. */
        String unsupported(String type, String pkg, String value) throws Exception;
    }

    public interface Store {
        List<String> entries();

        /** Gravacao sincrona. false = nao foi possivel guardar, entao nada deve ser alterado. */
        boolean save(List<String> entries);

        void history(String line);
    }

    public enum Outcome { APPLIED, ALREADY, RESTORED, SKIPPED, FAILED, CONFLICT }

    public static class Result {
        public final String type, pkg, detail;
        public final Outcome outcome;

        Result(String type, String pkg, Outcome outcome, String detail) {
            this.type = type;
            this.pkg = pkg;
            this.outcome = outcome;
            this.detail = detail;
        }
    }

    public static class Entry {
        public String type, pkg, original, applied, state;
        public long time;

        Entry(String type, String pkg, String original, String applied, String state, long time) {
            this.type = type;
            this.pkg = pkg;
            this.original = original;
            this.applied = applied;
            this.state = state;
            this.time = time;
        }

        public String key() {
            return type + "|" + pkg;
        }

        String encode() {
            return type + "\t" + pkg + "\t" + original + "\t" + applied + "\t" + state + "\t" + time;
        }

        static Entry decode(String line) {
            String[] p = line.split("\t");
            if (p.length != 6) return null;
            try {
                return new Entry(p[0], p[1], p[2], p[3], p[4], Long.parseLong(p[5]));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    public static final class Change {
        final String type, pkg, value;

        public Change(String type, String pkg, String value) {
            this.type = type;
            this.pkg = pkg;
            this.value = value;
        }
    }

    private final Device device;
    private final Store store;

    public Engine(Device device, Store store) {
        this.device = device;
        this.store = store;
    }

    public List<Entry> active() {
        return new ArrayList<>(load().values());
    }

    private Map<String, Entry> load() {
        Map<String, Entry> map = new LinkedHashMap<>();
        for (String line : store.entries()) {
            Entry e = Entry.decode(line);
            if (e != null) map.put(e.key(), e);
        }
        return map;
    }

    private boolean save(Map<String, Entry> map) {
        List<String> lines = new ArrayList<>();
        for (Entry e : map.values()) lines.add(e.encode());
        return store.save(lines);
    }

    /** Deixa o aparelho com exatamente os ajustes pedidos; o resto do registro e restaurado. */
    public List<Result> apply(List<Change> changes) {
        List<Result> results = new ArrayList<>();
        Map<String, Change> wanted = new LinkedHashMap<>();
        for (Change c : changes) wanted.put(c.type + "|" + c.pkg, c);
        for (Entry e : active()) {
            if (!wanted.containsKey(e.key())) results.add(restore(e.key(), false));
        }
        for (Change c : wanted.values()) results.add(applyOne(c));
        return results;
    }

    private Result applyOne(Change c) {
        Map<String, Entry> map = load();
        String key = c.type + "|" + c.pkg;
        Entry previous = map.get(key);
        String current;
        try {
            // So permite mudar 60 <-> 45 FPS quando o registro aplicado prova que
            // este Game Mode foi criado e continua sob controle do NEON.
            boolean updatingOwnedGameMode = previous != null
                    && GAME_MODE.equals(c.type)
                    && "APLICADO".equals(previous.state)
                    && previous.applied.matches("custom\\|(45|60)")
                    && c.value.matches("custom\\|(45|60)");
            String reason = updatingOwnedGameMode ? null : device.unsupported(c.type, c.pkg, c.value);
            if (reason != null) {
                if (previous != null) {
                    Result undone = restore(key, false);
                    if (undone.outcome != Outcome.RESTORED) return undone;
                }
                return log(c.type, c.pkg, Outcome.SKIPPED, reason);
            }
            current = device.read(c.type, c.pkg);
        } catch (Exception ex) {
            return log(c.type, c.pkg, Outcome.SKIPPED, "valor original ilegivel: " + message(ex));
        }

        boolean moved = previous != null && !current.equals(previous.applied) && !current.equals(previous.original);
        if (moved && c.type.equals(BUCKET)) {
            // O Android reclassificou o app: o valor atual passa a ser o original.
            map.remove(key);
            previous = null;
            moved = false;
        }
        if (moved) {
            previous.state = "CONFLITO";
            save(map);
            return log(c.type, c.pkg, Outcome.CONFLICT, "alterado por fora para " + current + "; mantido");
        }
        String original = previous != null ? previous.original : current;
        if (c.type.equals(DND) && previous == null && !current.equals("0") && !current.equals(c.value)) {
            return log(c.type, c.pkg, Outcome.SKIPPED, "Nao perturbe ja configurado por voce (mais restrita), mantido");
        }
        if (c.type.equals(BUCKET) && number(original) > number(c.value)) {
            if (previous != null) {
                Result undone = restore(key, false);
                if (undone.outcome != Outcome.RESTORED) return undone;
            }
            return log(c.type, c.pkg, Outcome.SKIPPED, "faixa original ja mais restrita (" + original + ")");
        }
        if (current.equals(c.value)) {
            if (previous != null) {
                if (c.value.equals(original)) {
                    map.remove(key);
                } else {
                    previous.applied = c.value;
                    previous.state = "APLICADO";
                }
                save(map);
            }
            return log(c.type, c.pkg, Outcome.ALREADY, "ja estava em " + current);
        }

        // Registro "PENDENTE" antes de escrever: sobrevive a um encerramento no meio.
        Entry entry = new Entry(c.type, c.pkg, original, c.value, "PENDENTE", System.currentTimeMillis());
        map.put(key, entry);
        if (!save(map)) return log(c.type, c.pkg, Outcome.SKIPPED, "nao foi possivel gravar o registro");

        String failure;
        try {
            device.write(c.type, c.pkg, c.value);
            String after = device.read(c.type, c.pkg);
            if (after.equals(c.value)) {
                if (c.value.equals(original)) map.remove(key);
                else entry.state = "APLICADO";
                save(map);
                return log(c.type, c.pkg, Outcome.APPLIED, current + " -> " + c.value + " (original " + original + ")");
            }
            // O Android pode aceitar so parte do pedido de faixa (ex.: app usado agora ha pouco).
            if (c.type.equals(BUCKET) && number(after) > number(current) && number(after) < number(c.value)) {
                entry.applied = after;
                entry.state = "APLICADO";
                save(map);
                return log(c.type, c.pkg, Outcome.APPLIED, current + " -> " + after + " (pedido " + c.value
                        + ", o Android limitou; original " + original + ")");
            }
            // Faixa que o Android se recusa a mudar nao e falha: nada foi alterado.
            if (c.type.equals(BUCKET) && after.equals(current)) {
                if (previous != null) map.put(key, previous);
                else map.remove(key);
                save(map);
                return log(c.type, c.pkg, previous != null ? Outcome.ALREADY : Outcome.SKIPPED,
                        "o Android manteve a faixa " + after);
            }
            failure = "o sistema manteve " + after;
        } catch (Exception ex) {
            failure = message(ex);
        }

        // Falhou: tenta voltar ao valor de antes desta tentativa.
        boolean reverted = false;
        try {
            if (!device.read(c.type, c.pkg).equals(current)) device.write(c.type, c.pkg, current);
            reverted = device.read(c.type, c.pkg).equals(current);
        } catch (Exception ex) {
            failure += "; reversao: " + message(ex);
        }
        if (reverted) {
            if (previous != null) map.put(key, previous);
            else map.remove(key);
        } else {
            entry.state = "FALHA_AO_RESTAURAR";
        }
        save(map);
        return log(c.type, c.pkg, Outcome.FAILED, failure);
    }

    /** Um ajuste isolado, sem mexer nos demais. */
    public Result add(Change change) {
        return applyOne(change);
    }

    /** force = restaurar mesmo que outra fonte tenha mudado o valor (so a pedido do usuario). */
    public Result restore(String key, boolean force) {
        Map<String, Entry> map = load();
        Entry e = map.get(key);
        if (e == null) {
            String[] p = key.split("\\|", 2);
            return new Result(p[0], p.length > 1 ? p[1] : "", Outcome.SKIPPED, "sem registro");
        }
        String failure;
        try {
            String current = device.read(e.type, e.pkg);
            if (!current.equals(e.original)) {
                if (!force && e.type.equals(BUCKET) && !current.equals(e.applied)) {
                    map.remove(key);
                    save(map);
                    return log(e.type, e.pkg, Outcome.ALREADY, "o Android ja reclassificou o app");
                }
                if (!force && !current.equals(e.applied) && !leftAfterReboot(e, current)) {
                    e.state = "CONFLITO";
                    save(map);
                    return log(e.type, e.pkg, Outcome.CONFLICT, "alterado por fora para " + current
                            + "; original era " + e.original);
                }
                device.write(e.type, e.pkg, e.original);
                current = device.read(e.type, e.pkg);
            }
            if (current.equals(e.original)) {
                map.remove(key);
                save(map);
                return log(e.type, e.pkg, Outcome.RESTORED, "voltou para " + e.original);
            }
            failure = "o sistema manteve " + current;
        } catch (Exception ex) {
            failure = message(ex);
        }
        e.state = "FALHA_AO_RESTAURAR";
        save(map);
        return log(e.type, e.pkg, Outcome.FAILED, "restauracao: " + failure);
    }

    /**
     * Ao reiniciar, o Android 15 volta o jogo para "standard" mas guarda o limite de FPS criado
     * pelo app. Essa sobra ainda e nossa e precisa ser removida.
     */
    private static boolean leftAfterReboot(Entry e, String current) {
        return e.type.equals(GAME_MODE) && e.original.equals("standard|0")
                && e.applied.startsWith("custom|")
                && current.equals("standard|" + e.applied.substring("custom|".length()));
    }

    /** Esquece um registro que nao da para restaurar (ex.: app desinstalado). Nao altera o aparelho. */
    public void discard(String key) {
        Map<String, Entry> map = load();
        Entry e = map.remove(key);
        if (e != null && save(map)) {
            store.history(e.type + " " + e.pkg + " registro descartado; original era " + e.original);
        }
    }

    public List<Result> restoreAll(boolean force) {
        List<Result> results = new ArrayList<>();
        // Faixa de espera por ultimo: enquanto o app esta bloqueado o Android pode segura-la.
        for (Entry e : active()) if (!e.type.equals(BUCKET)) results.add(restore(e.key(), force));
        for (Entry e : active()) if (e.type.equals(BUCKET)) results.add(restore(e.key(), force));
        return results;
    }

    private Result log(String type, String pkg, Outcome outcome, String detail) {
        store.history(type + " " + pkg + " " + outcome + ": " + detail);
        return new Result(type, pkg, outcome, detail);
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE; // desconhecido: nao mexer
        }
    }

    private static String message(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }
}
