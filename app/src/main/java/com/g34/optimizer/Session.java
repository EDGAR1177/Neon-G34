package com.g34.optimizer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Uma partida registrada e a comparacao entre partidas. Sem Android, para ser testado. */
final class Session {
    static final int MIN_SECONDS = 30, MIN_FRAMES = 600;
    private static final int TIMELINE_LIMIT = 120;

    String game = "", frameNote = "nenhuma leitura de quadros", signature = "";
    long start, end, lastSample;
    int profile = -1;
    boolean optimized, mixed, charging, interrupted;
    long ramStart, ramEnd, ramMin, ramMax;
    float tempStart = Float.NaN, tempEnd = Float.NaN, tempMax = Float.NaN;
    int thermalStart, thermalWorst, samples, gaps;
    long gapSeconds, frames, frameMs, slow, freezes;
    final List<String> before = new ArrayList<>(), applied = new ArrayList<>(),
            events = new ArrayList<>(), info = new ArrayList<>(), timeline = new ArrayList<>();

    static Session begin(String game, long now, long ram, float temp, int thermal) {
        Session s = new Session();
        s.game = game;
        s.start = s.end = s.lastSample = now;
        s.ramStart = s.ramEnd = s.ramMin = s.ramMax = ram;
        s.tempStart = s.tempEnd = s.tempMax = temp;
        s.thermalStart = s.thermalWorst = thermal;
        s.samples = 1;
        s.addTimeline(now, ram, temp, thermal);
        return s;
    }

    void sample(long now, long ram, float temp, int thermal) {
        long silent = (now - lastSample) / 1000;
        if (silent > 45) {
            gaps++;
            gapSeconds += silent;
        }
        lastSample = end = now;
        samples++;
        ramEnd = ram;
        ramMin = Math.min(ramMin, ram);
        ramMax = Math.max(ramMax, ram);
        if (!Float.isNaN(temp)) {
            tempEnd = temp;
            if (Float.isNaN(tempMax) || temp > tempMax) tempMax = temp;
        }
        thermalWorst = Math.max(thermalWorst, thermal);
        addTimeline(now, ram, temp, thermal);
    }

    /** Condicao de otimizacao; se mudar no meio, a partida nao serve para comparar. */
    void condition(int profileNow, boolean optimizedNow, String signatureNow) {
        if (profile == -1) {
            profile = profileNow;
            optimized = optimizedNow;
            signature = signatureNow;
        } else if (optimized != optimizedNow || !signature.equals(signatureNow)
                || (optimizedNow && profile != profileNow)) {
            mixed = true;
        }
    }

    /** Leituras acumuladas: vale a que tiver mais quadros. */
    void setFrames(long[] data) {
        if (data != null && data[0] >= frames) {
            frames = data[0];
            frameMs = data[1];
            slow = data[2];
            freezes = data[3];
        }
    }

    long seconds() {
        return Math.max(0, (end - start) / 1000);
    }

    boolean measured() {
        return frames >= MIN_FRAMES && frameMs > 0;
    }

    double fps() {
        return 1000.0 * frames / frameMs;
    }

    double slowPercent() {
        return 100.0 * slow / frames;
    }

    private void addTimeline(long now, long ram, float temp, int thermal) {
        timeline.add((now - start) / 1000 + "," + temp + "," + ram + "," + thermal);
        if (timeline.size() > TIMELINE_LIMIT) {
            for (int i = timeline.size() - 2; i > 0; i -= 2) timeline.remove(i);
        }
    }

    String encode() {
        StringBuilder s = new StringBuilder();
        s.append("g=").append(game).append("\nn=").append(frameNote.replace('\n', ' '));
        s.append("\nv=").append(start).append(',').append(end).append(',').append(lastSample)
                .append(',').append(profile).append(',').append(optimized).append(',').append(mixed)
                .append(',').append(charging).append(',').append(interrupted).append(',').append(ramStart)
                .append(',').append(ramEnd).append(',').append(ramMin).append(',').append(ramMax)
                .append(',').append(tempStart).append(',').append(tempEnd).append(',').append(tempMax)
                .append(',').append(thermalStart).append(',').append(thermalWorst).append(',').append(samples)
                .append(',').append(gaps).append(',').append(gapSeconds).append(',').append(frames)
                .append(',').append(frameMs).append(',').append(slow).append(',').append(freezes);
        s.append("\ns=").append(signature);
        for (String x : info) s.append("\ni=").append(x.replace('\n', ' '));
        for (String x : before) s.append("\nb=").append(x.replace('\n', ' '));
        for (String x : applied) s.append("\na=").append(x.replace('\n', ' '));
        for (String x : events) s.append("\ne=").append(x.replace('\n', ' '));
        for (String x : timeline) s.append("\nt=").append(x);
        return s.toString();
    }

    static Session decode(String text) {
        Session s = new Session();
        try {
            for (String line : text.split("\n")) {
                if (line.length() < 2) continue;
                String x = line.substring(2);
                char key = line.charAt(0);
                if (key == 'g') s.game = x;
                else if (key == 'n') s.frameNote = x;
                else if (key == 's') s.signature = x;
                else if (key == 'i') s.info.add(x);
                else if (key == 'b') s.before.add(x);
                else if (key == 'a') s.applied.add(x);
                else if (key == 'e') s.events.add(x);
                else if (key == 't') s.timeline.add(x);
                else if (key == 'v') {
                    String[] p = x.split(",");
                    int i = 0;
                    s.start = Long.parseLong(p[i++]);
                    s.end = Long.parseLong(p[i++]);
                    s.lastSample = Long.parseLong(p[i++]);
                    s.profile = Integer.parseInt(p[i++]);
                    s.optimized = Boolean.parseBoolean(p[i++]);
                    s.mixed = Boolean.parseBoolean(p[i++]);
                    s.charging = Boolean.parseBoolean(p[i++]);
                    s.interrupted = Boolean.parseBoolean(p[i++]);
                    s.ramStart = Long.parseLong(p[i++]);
                    s.ramEnd = Long.parseLong(p[i++]);
                    s.ramMin = Long.parseLong(p[i++]);
                    s.ramMax = Long.parseLong(p[i++]);
                    s.tempStart = Float.parseFloat(p[i++]);
                    s.tempEnd = Float.parseFloat(p[i++]);
                    s.tempMax = Float.parseFloat(p[i++]);
                    s.thermalStart = Integer.parseInt(p[i++]);
                    s.thermalWorst = Integer.parseInt(p[i++]);
                    s.samples = Integer.parseInt(p[i++]);
                    s.gaps = Integer.parseInt(p[i++]);
                    s.gapSeconds = Long.parseLong(p[i++]);
                    s.frames = Long.parseLong(p[i++]);
                    s.frameMs = Long.parseLong(p[i++]);
                    s.slow = Long.parseLong(p[i++]);
                    s.freezes = Long.parseLong(p[i]);
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
        return s.start > 0 && !s.game.isEmpty() ? s : null;
    }

    static String thermal(int status) {
        String[] names = {"normal", "leve", "moderado", "severo", "critico", "emergencia", "desligamento"};
        return status >= 0 && status < names.length ? names[status] : "desconhecido";
    }

    static String degrees(float value) {
        return Float.isNaN(value) ? "não lida" : String.format(Locale.ROOT, "%.1f C", value);
    }

    private static List<String> matching(List<String> lines, String... keys) {
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            for (String key : keys) {
                if (line.contains(key)) {
                    out.add(line);
                    break;
                }
            }
        }
        return out;
    }

    private boolean heatActed() {
        return thermalWorst >= 3 || !matching(events, "protecao termica: aquecimento severo", "SUSPENSO").isEmpty();
    }

    /** So conta o que foi conferido no sistema. RAM livre nunca entra na conclusao. */
    String conclusion() {
        if (seconds() < MIN_SECONDS) return "DADOS INSUFICIENTES";
        if (heatActed()) return "PROTEÇÃO TÉRMICA ATIVADA";
        boolean confirmed = !matching(applied, ": conferido").isEmpty()
                || !matching(events, " ENCERRADO: ", " COMPACTADO: ").isEmpty();
        boolean problems = !matching(applied, "NÃO confere", "ilegível").isEmpty() || !problems().isEmpty();
        if (!confirmed) return "NENHUMA OTIMIZAÇÃO APLICADA";
        return problems ? "OTIMIZAÇÕES PARCIALMENTE APLICADAS" : "OTIMIZAÇÕES APLICADAS E VERIFICADAS";
    }

    private List<String> problems() {
        List<String> list = matching(events, " FAILED: ", " CONFLICT: ", " SKIPPED: ");
        list.removeIf(line -> line.contains("mais restrita"));
        return list;
    }

    private static void block(StringBuilder s, String title, List<String> lines) {
        s.append('\n').append(title).append(": ").append(lines.isEmpty() ? "nenhum" : "");
        for (String line : lines) s.append("\n  ").append(line);
    }

    String report() {
        SimpleDateFormat clock = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT);
        StringBuilder s = new StringBuilder("INFORMAÇÕES DA SESSÃO\nJogo: ").append(game)
                .append("\nInício: ").append(clock.format(new Date(start)))
                .append("\nDuração: ").append(seconds() / 60).append(" min ").append(seconds() % 60).append(" s");
        for (String x : info) s.append('\n').append(x);

        s.append("\n\nOTIMIZAÇÕES");
        block(s, "Já ativos ao abrir o jogo", before);
        block(s, "Aplicados durante a sessão", matching(events, " APPLIED: ", " ENCERRADO: ", " COMPACTADO: "));
        block(s, "Conferidos no sistema", applied);
        block(s, "Falhas e não aplicados", problems());
        block(s, "Proteção térmica", matching(events, "protecao termica", "SUSPENSO"));
        block(s, "Restaurados", matching(events, " RESTORED: "));
        block(s, "Outros registros", matching(events, "MANTIDO", "Memoria:", "sem ajustes", "automatico:"));

        s.append("\n\nMONITORAMENTO\nRAM livre: início ").append(ramStart).append(", fim ").append(ramEnd)
                .append(", mínima ").append(ramMin).append(", máxima ").append(ramMax).append(" MB")
                .append("\nBateria: início ").append(degrees(tempStart)).append(", fim ").append(degrees(tempEnd))
                .append(", máxima ").append(degrees(tempMax))
                .append("\nEstado térmico: início ").append(thermal(thermalStart)).append(", pior ")
                .append(thermal(thermalWorst))
                .append("\nCarregando: ").append(charging ? "sim" : "não");
        if (measured()) {
            s.append(String.format(Locale.ROOT, "%nFPS médio aproximado (contador do Android): %.1f (%d quadros)",
                    fps(), frames))
                    .append(String.format(Locale.ROOT, "%nQuadros lentos (25 ms ou mais): %.1f%%", slowPercent()))
                    .append("\nTravadas (100 ms ou mais): ").append(freezes);
        } else {
            s.append("\nFPS e travamentos: NÃO MEDIDOS (").append(frameNote).append(')');
        }
        s.append("\nFalhas de monitoramento: ").append(gaps == 0 && !interrupted ? "nenhuma"
                : gaps + " lacuna(s), " + gapSeconds + " s" + (interrupted ? "; registro interrompido" : ""));
        s.append("\nLinha do tempo (tempo | bateria | RAM livre | térmico):");
        for (String row : timeline) {
            String[] p = row.split(",");
            if (p.length != 4) continue;
            long t = Long.parseLong(p[0]);
            s.append(String.format(Locale.ROOT, "%n  %d:%02d | %s | %s MB | %s", t / 60, t % 60,
                    degrees(Float.parseFloat(p[1])), p[2], thermal(Integer.parseInt(p[3]))));
        }

        String conclusion = conclusion();
        s.append("\n\nCONCLUSÃO: ").append(conclusion).append('\n')
                .append("Ajustes conferidos: ").append(matching(applied, ": conferido").size())
                .append(". Apps com processos encerrados: ").append(matching(events, " ENCERRADO: ").size())
                .append(". Apps compactados: ").append(matching(events, " COMPACTADO: ").size())
                .append(". Falhas ou não aplicados: ").append(problems().size())
                .append(". Restaurados: ").append(matching(events, " RESTORED: ").size()).append('.');
        if (conclusion.startsWith("NENHUMA")) {
            s.append("\nMotivo provável: nenhum app escolhido, nenhum perfil ativo ou Shizuku sem autorização.");
        }
        return s.append("\nIsto diz o que foi feito e conferido; não prova ganho de FPS.\n").toString();
    }
}
