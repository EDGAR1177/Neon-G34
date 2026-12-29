package com.g34.optimizer;

/** Estado verdadeiro de cada operacao. Linha: tipo TAB estado TAB texto. Sem Android, para testar. */
final class Ops {
    static final String CONFIRMED = "CONFIRMADA", PENDING = "PENDENTE", FAILED = "FALHOU",
            UNSUPPORTED = "NÃO SUPORTADA";
    /** A = aplicar, R = restaurar, V = conferir durante o jogo, N = nada precisou ser feito. */
    static final String APPLY = "A", RESTORE = "R", CHECK = "V", NOTHING = "N";

    private Ops() { }

    static String line(String kind, String state, String text) {
        return kind + "\t" + state + "\t" + text.replace('\t', ' ').replace('\n', ' ');
    }

    /** O Engine so devolve APPLIED e RESTORED depois de reler o valor no sistema. */
    static String from(Engine.Result r) {
        String text = r.type.replace('_', ' ') + " " + r.pkg + ": " + r.detail;
        switch (r.outcome) {
            case APPLIED:
                return line(APPLY, CONFIRMED, text);
            case RESTORED:
                return line(RESTORE, CONFIRMED, text);
            case ALREADY:
                return line(NOTHING, CONFIRMED, text);
            case SKIPPED:
                return r.detail.contains("restrita") ? line(NOTHING, CONFIRMED, text)
                        : line(APPLY, UNSUPPORTED, text);
            default:
                return line(r.detail.startsWith("restauracao") || r.outcome == Engine.Outcome.CONFLICT
                        ? RESTORE : APPLY, FAILED, text);
        }
    }

    static boolean needsRetry(java.util.List<String> lines) {
        for (String line : lines) {
            if (is(line, APPLY, PENDING) || is(line, APPLY, FAILED)
                    || (is(line, RESTORE, FAILED) && !line.contains("alterado por fora"))) return true;
        }
        return false;
    }

    static boolean is(String line, String kind, String state) {
        return line.startsWith(kind + "\t" + state + "\t");
    }
}
