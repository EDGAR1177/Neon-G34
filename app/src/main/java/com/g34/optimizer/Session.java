package com.g34.optimizer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/** Uma partida registrada e a comparacao entre partidas. Sem Android, para ser testado. */
final class Session {
    static final int MIN_SECONDS = 30, MIN_FRAMES = 600;
    private static final int TIMELINE_LIMIT = 120;

    String game = "", frameNote = "nenhuma leitura de quadros";
    long start, end, lastSample;
    boolean charging, interrupted;
    int appsFirst = -1, appsLast = -1;
    final Map<String, Float> sensors = new LinkedHashMap<>();
    long ramStart, ramEnd, ramMin, ramMax;
    float tempStart = Float.NaN, tempEnd = Float.NaN, tempMax = Float.NaN;
    float headroomStart = Float.NaN, headroomEnd = Float.NaN, headroomMax = Float.NaN;
    int thermalStart, thermalWorst, samples, gaps;
    long gapSeconds, frames, frameMs, slow, freezes;
    final List<String> info = new ArrayList<>(), timeline = new ArrayList<>();

    static Session begin(String game, long now, long ram, float temp, int thermal) {
        return begin(game, now, ram, temp, thermal, Float.NaN);
    }

    static Session begin(String game, long now, long ram, float temp, int thermal, float headroom) {
        Session s = new Session();
        s.game = game;
        s.start = s.end = s.lastSample = now;
        s.ramStart = s.ramEnd = s.ramMin = s.ramMax = ram;
        s.tempStart = s.tempEnd = s.tempMax = temp;
         s.thermalStart = s.thermalWorst = thermal;
        s.setHeadroom(headroom, true);
        s.samples = 1;
        s.addTimeline(now, ram, temp, thermal, headroom);
        return s;
    }

    void sample(long now, long ram, float temp, int thermal) {
        sample(now, ram, temp, thermal, Float.NaN);
    }

    void sample(long now, long ram, float temp, int thermal, float headroom) {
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
        setHeadroom(headroom, false);
        addTimeline(now, ram, temp, thermal, headroom);
    }

    /** Guarda o maior valor visto de cada sensor. */
    void addSensors(Map<String, Float> values) {
        for (Map.Entry<String, Float> e : values.entrySet()) {
            sensors.merge(e.getKey(), e.getValue(), Math::max);
        }
    }

    void addAppProcesses(int count) {
        if (count < 0) return;
        if (appsFirst < 0) appsFirst = count;
        appsLast = count;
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

    private void setHeadroom(float value, boolean first) {
        if (Float.isNaN(value) || Float.isInfinite(value) || value < 0f || value > 1.5f) return;
        if (first || Float.isNaN(headroomStart)) headroomStart = value;
        headroomEnd = value;
        if (Float.isNaN(headroomMax) || value > headroomMax) headroomMax = value;
    }

    private void addTimeline(long now, long ram, float temp, int thermal, float headroom) {
        timeline.add((now - start) / 1000 + "," + temp + "," + ram + "," + thermal + "," + headroom);
        if (timeline.size() > TIMELINE_LIMIT) {
            for (int i = timeline.size() - 2; i > 0; i -= 2) timeline.remove(i);
        }
    }

    String encode() {
        StringBuilder s = new StringBuilder();
        s.append("g=").append(game).append("\nn=").append(frameNote.replace('\n', ' '));
        s.append("\nw=").append(start).append(',').append(end).append(',').append(lastSample)
                .append(',').append(charging).append(',').append(interrupted).append(',').append(ramStart)
                .append(',').append(ramEnd).append(',').append(ramMin).append(',').append(ramMax)
                .append(',').append(tempStart).append(',').append(tempEnd).append(',').append(tempMax)
                .append(',').append(thermalStart).append(',').append(thermalWorst).append(',').append(samples)
                .append(',').append(gaps).append(',').append(gapSeconds).append(',').append(frames)
                .append(',').append(frameMs).append(',').append(slow).append(',').append(freezes)
                 .append(',').append(appsFirst).append(',').append(appsLast)
                .append(',').append(headroomStart).append(',').append(headroomEnd).append(',').append(headroomMax);
        for (Map.Entry<String, Float> e : sensors.entrySet()) {
            s.append("\nx=").append(e.getValue()).append(',').append(e.getKey());
        }
        for (String x : info) s.append("\ni=").append(x.replace('\n', ' '));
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
                else if (key == 'i') s.info.add(x);
                else if (key == 't') s.timeline.add(x);
                else if (key == 'x') {
                    int comma = x.indexOf(',');
                    s.sensors.put(x.substring(comma + 1), Float.parseFloat(x.substring(0, comma)));
                } else if (key == 'w') {
                    String[] p = x.split(",");
                    int i = 0;
                    s.start = Long.parseLong(p[i++]);
                    s.end = Long.parseLong(p[i++]);
                    s.lastSample = Long.parseLong(p[i++]);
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
                    s.freezes = Long.parseLong(p[i++]);
                    s.appsFirst = Integer.parseInt(p[i++]);
                     s.appsLast = Integer.parseInt(p[i++]);
                    // Os registros antigos nao tinham telemetria de folga termica.
                    if (p.length >= i + 3) {
                        s.headroomStart = Float.parseFloat(p[i++]);
                        s.headroomEnd = Float.parseFloat(p[i++]);
                        s.headroomMax = Float.parseFloat(p[i]);
                    }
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

    static String headroom(float value) {
        return Float.isNaN(value) || Float.isInfinite(value) ? "não disponível"
                : String.format(Locale.ROOT, "%.2f", value);
    }

    private static float parseFloat(String value) {
        try { return Float.parseFloat(value); } catch (NumberFormatException e) { return Float.NaN; }
    }

    static String degrees(float value) {
        return Float.isNaN(value) ? "não lida" : String.format(Locale.ROOT, "%.1f C", value);
    }

    private static List<String> texts(List<String> ops, String kind, String state) {
        List<String> out = new ArrayList<>();
        for (String line : ops) {
            String[] p = line.split("\t", 3);
            if (p.length == 3 && p[0].equals(kind) && (state == null || p[1].equals(state))) {
                out.add((state == null ? p[1] + " | " : "") + p[2]);
            }
        }
        return out;
    }

    /** So conta o que foi conferido no sistema. RAM livre e FPS nunca entram na conclusao. */
    String conclusion(List<String> ops) {
        if (seconds() < MIN_SECONDS) return "DADOS INSUFICIENTES";
        List<String> confirmed = texts(ops, Ops.APPLY, Ops.CONFIRMED);
        if (confirmed.isEmpty()) return "NENHUMA INTERVENÇÃO APLICADA";
        boolean gameMode = false;
        for (String line : confirmed) {
            if (line.contains("modo de jogo com.roblox.client")) gameMode = true;
        }
        boolean problems = !texts(ops, Ops.APPLY, Ops.FAILED).isEmpty()
                || !texts(ops, Ops.APPLY, Ops.PENDING).isEmpty()
                || !texts(ops, Ops.APPLY, Ops.UNSUPPORTED).isEmpty()
                || !texts(ops, Ops.CHECK, Ops.FAILED).isEmpty();
        if (problems) return "INTERVENÇÕES PARCIALMENTE APLICADAS";
        return gameMode
                ? "LIMITE DE 60 FPS PELO GAME MODE APLICADO E VERIFICADO; BENEFÍCIO NO JOGO NÃO COMPROVADO"
                : "RESTRIÇÃO DE SEGUNDO PLANO APLICADA E VERIFICADA; BENEFÍCIO NO JOGO NÃO COMPROVADO";
    }

    private static void block(StringBuilder s, String title, List<String> lines) {
        s.append('\n').append(title).append(": ").append(lines.isEmpty() ? "nenhuma" : "");
        for (String line : lines) s.append("\n  ").append(line);
    }

    String report(List<String> ops) {
        SimpleDateFormat clock = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT);
        StringBuilder s = new StringBuilder("INFORMAÇÕES DA SESSÃO\nJogo identificado: ").append(game)
                .append("\nInício: ").append(clock.format(new Date(start)))
                .append("\nDuração: ").append(seconds() / 60).append(" min ").append(seconds() % 60).append(" s");
        for (String x : info) s.append('\n').append(x);

        s.append("\n\nOPERAÇÕES");
        List<String> requested = texts(ops, Ops.APPLY, null);
        List<String> confirmed = texts(ops, Ops.APPLY, Ops.CONFIRMED);
        List<String> failed = texts(ops, Ops.APPLY, Ops.FAILED);
        block(s, "Solicitadas (" + requested.size() + ")", requested);
        s.append("\nExecutadas: ").append(confirmed.size() + failed.size());
        s.append("\nConfirmadas: ").append(confirmed.size());
        s.append("\nFalharam: ").append(failed.size());
        s.append("\nPendentes: ").append(texts(ops, Ops.APPLY, Ops.PENDING).size());
        s.append("\nNão suportadas: ").append(texts(ops, Ops.APPLY, Ops.UNSUPPORTED).size());
        block(s, "Nada precisou ser feito", texts(ops, Ops.NOTHING, null));
        block(s, "Conferência durante o jogo", texts(ops, Ops.CHECK, null));
        block(s, "Restauração", texts(ops, Ops.RESTORE, null));

        s.append("\n\nMONITORAMENTO\nRAM disponível: início ").append(ramStart).append(", fim ").append(ramEnd)
                .append(", mínima ").append(ramMin).append(", máxima ").append(ramMax).append(" MB")
                .append("\nProcessos de apps em execução: ")
                .append(appsFirst < 0 ? "não lidos" : "primeira leitura " + appsFirst + ", última " + appsLast)
                .append("\nBateria: início ").append(degrees(tempStart)).append(", fim ").append(degrees(tempEnd))
                .append(", máxima ").append(degrees(tempMax))
                 .append("\nEstado térmico: início ").append(thermal(thermalStart)).append(", pior ")
                .append(thermal(thermalWorst))
                .append("\nFolga térmica prevista (10 s): início ").append(headroom(headroomStart))
                .append(", máxima ").append(headroom(headroomMax)).append(", final ").append(headroom(headroomEnd))
                .append("\nSensores térmicos (máximos): ").append(sensors.isEmpty() ? "não informados" : "");
        for (Map.Entry<String, Float> e : sensors.entrySet()) {
            s.append("\n  ").append(e.getKey()).append(": ").append(degrees(e.getValue()));
        }
        s.append("\nCarregando: ").append(charging ? "sim" : "não");
        if (measured()) {
            s.append(String.format(Locale.ROOT, "%nFPS médio: %.1f (%d quadros)", fps(), frames))
                    .append("\nOrigem do FPS: MEDIDO pelo contador do Android (SurfaceFlinger), aproximado")
                    .append(String.format(Locale.ROOT, "%nSlow frames (25 ms ou mais): %d (%.1f%%)", slow,
                            slowPercent()))
                    .append("\nTravamentos (100 ms ou mais): ").append(freezes);
        } else {
            s.append("\nFPS, slow frames e travamentos: NÃO MEDIDOS (").append(frameNote).append(')');
        }
        s.append("\nFalhas de monitoramento: ").append(gaps == 0 && !interrupted ? "nenhuma"
                : gaps + " lacuna(s), " + gapSeconds + " s" + (interrupted ? "; registro interrompido" : ""));
        s.append("\nLinha do tempo (tempo | bateria | RAM disponível | térmico):");
        for (String row : timeline) {
            String[] p = row.split(",");
            if (p.length < 4) continue;
            long t = Long.parseLong(p[0]);
            s.append(String.format(Locale.ROOT, "%n  %d:%02d | %s | %s MB | %s", t / 60, t % 60,
                    degrees(Float.parseFloat(p[1])), p[2], thermal(Integer.parseInt(p[3])))
                    + (p.length > 4 ? " | folga10s " + headroom(parseFloat(p[4])) : ""));
        }

        s.append("\n\nCONCLUSÃO: ").append(conclusion(ops));
        if (thermalWorst >= 3) s.append("\nEstado térmico severo observado; o Android pode reduzir o desempenho para controlar a temperatura.");
        return s.append("\nNo jogo, o app tenta aplicar um limite de 60 FPS pelo Game Mode do Android, sem reduzir a resolucao.\nA intervencao so e confirmada quando o sistema informa o modo custom e o limite de 60 FPS.\nO limite pode reduzir trabalho grafico quando o jogo tentaria ultrapassar 60 FPS, mas nao garante menos travamentos ou temperatura.\nApps usados recentemente podem receber restricao de segundo plano; isso nao encerra processos ja ativos nem libera RAM diretamente.\n")
                .toString();
    }
}
