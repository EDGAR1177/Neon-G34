package com.g34.optimizer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Uma partida registrada e a comparacao entre partidas. Sem Android, para ser testado. */
final class Session {
    static final int MIN_SECONDS = 300, MIN_FRAMES = 600, MIN_PER_SIDE = 2;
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
            events = new ArrayList<>(), timeline = new ArrayList<>();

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

    String label() {
        if (mixed) return "condição mudou no meio";
        if (profile == -1) return "curta demais para classificar";
        return optimized ? "com otimização (" + Rules.name(profile) + ")" : "sem otimização";
    }

    static String degrees(float value) {
        return Float.isNaN(value) ? "não lida" : String.format(Locale.ROOT, "%.1f C", value);
    }

    String report() {
        SimpleDateFormat clock = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT);
        StringBuilder s = new StringBuilder();
        s.append("ANTES DA PARTIDA\nJogo: ").append(game)
                .append("\nInício: ").append(clock.format(new Date(start)))
                .append("\nCondição: ").append(label())
                .append("\nRAM disponível: ").append(ramStart).append(" MB")
                .append("\nTemperatura da bateria: ").append(degrees(tempStart))
                .append("\nEstado térmico: ").append(thermal(thermalStart))
                .append("\nAjustes já ativos: ").append(before.isEmpty() ? "nenhum" : "");
        for (String x : before) s.append("\n  ").append(x);
        s.append("\n\nDURANTE A PARTIDA\nRAM: mínima ").append(ramMin).append(" MB, máxima ").append(ramMax)
                .append(" MB\nLinha do tempo (tempo | bateria | RAM livre | térmico):");
        for (String row : timeline) {
            String[] p = row.split(",");
            if (p.length != 4) continue;
            long t = Long.parseLong(p[0]);
            s.append(String.format(Locale.ROOT, "%n  %d:%02d | %s | %s MB | %s", t / 60, t % 60,
                    degrees(Float.parseFloat(p[1])), p[2], thermal(Integer.parseInt(p[3]))));
        }
        s.append("\nAjustes conferidos durante a partida: ").append(applied.isEmpty() ? "nenhum" : "");
        for (String x : applied) s.append("\n  ").append(x);
        s.append("\nFalhas de monitoramento: ").append(gaps == 0 && !interrupted ? "nenhuma"
                : gaps + " lacuna(s), " + gapSeconds + " s" + (interrupted ? "; registro interrompido" : ""));
        s.append("\nEventos: ").append(events.isEmpty() ? "nenhum" : "");
        for (String x : events) s.append("\n  ").append(x);
        s.append("\n\nDEPOIS DA PARTIDA\nDuração: ").append(seconds() / 60).append(" min ")
                .append(seconds() % 60).append(" s")
                .append("\nRAM final: ").append(ramEnd).append(" MB")
                .append("\nTemperatura final: ").append(degrees(tempEnd))
                .append("\nTemperatura máxima: ").append(degrees(tempMax))
                .append("\nPior estado térmico: ").append(thermal(thermalWorst))
                .append("\nCarregando durante a partida: ").append(charging ? "sim" : "não");
        if (measured()) {
            s.append(String.format(Locale.ROOT, "%nFPS médio aproximado (contador do Android): %.1f (%d quadros)", fps(), frames))
                    .append(String.format(Locale.ROOT, "%nQuadros lentos (25 ms ou mais): %.1f%%", slowPercent()))
                    .append("\nTravadas (100 ms ou mais): ").append(freezes);
        } else {
            s.append("\nFPS e travamentos: NÃO MEDIDOS (").append(frameNote).append(')');
        }
        return s.append('\n').toString();
    }

    private static boolean usable(Session s) {
        return !s.mixed && !s.interrupted && s.profile != -1 && s.measured() && s.seconds() >= MIN_SECONDS
                && s.gapSeconds * 10 <= s.seconds();
    }

    private static boolean similar(Session a, Session b) {
        return a.game.equals(b.game) && a.charging == b.charging
                && Math.abs(a.seconds() - b.seconds()) <= 0.3 * Math.max(a.seconds(), b.seconds())
                && Math.abs(a.tempStart - b.tempStart) <= 3f;
    }

    /** sessions em ordem cronologica. RAM livre nunca entra na conclusao. */
    static String compare(List<Session> sessions) {
        String none = "DADOS INSUFICIENTES\n";
        Session reference = null;
        for (int i = sessions.size() - 1; i >= 0 && reference == null; i--) {
            if (usable(sessions.get(i))) reference = sessions.get(i);
        }
        if (reference == null) {
            return none + "Nenhuma partida com FPS medido e pelo menos 5 minutos em uma única condição.\n";
        }
        int profile = reference.optimized ? reference.profile : -1;
        for (int i = sessions.size() - 1; i >= 0 && profile == -1; i--) {
            Session s = sessions.get(i);
            if (usable(s) && s.optimized && similar(reference, s)) profile = s.profile;
        }
        List<Session> with = new ArrayList<>(), without = new ArrayList<>();
        for (Session s : sessions) {
            if (!usable(s) || !similar(reference, s)) continue;
            if (!s.optimized) without.add(s);
            else if (s.profile == profile) with.add(s);
        }
        if (with.size() < MIN_PER_SIDE || without.size() < MIN_PER_SIDE) {
            return none + "Partidas semelhantes: " + with.size() + " com otimização e " + without.size()
                    + " sem. São necessárias " + MIN_PER_SIDE + " de cada, com duração parecida (30%), "
                    + "temperatura inicial parecida (3 C) e o mesmo estado de carregamento.\n";
        }
        int fps = direction(values(with, 0), values(without, 0), 3.0);
        int smooth = -direction(values(with, 1), values(without, 1), 2.0);
        String verdict = fps + smooth > 0 && fps >= 0 && smooth >= 0 ? "MELHORA DETECTADA"
                : fps + smooth < 0 && fps <= 0 && smooth <= 0 ? "PIORA DETECTADA"
                : "SEM DIFERENÇA SIGNIFICATIVA";
        return verdict + "\n" + String.format(Locale.ROOT,
                "Perfil comparado: %s%nCom (%d partidas): FPS %.1f, lentos %.1f%%, temperatura máx. %.1f C%n"
                        + "Sem (%d partidas): FPS %.1f, lentos %.1f%%, temperatura máx. %.1f C%n",
                Rules.name(profile), with.size(), median(values(with, 0)), median(values(with, 1)),
                median(values(with, 2)), without.size(), median(values(without, 0)),
                median(values(without, 1)), median(values(without, 2)))
                + "Poucas partidas e cenas diferentes do jogo podem enganar: trate como indício.\n";
    }

    private static List<Double> values(List<Session> list, int kind) {
        List<Double> out = new ArrayList<>();
        for (Session s : list) out.add(kind == 0 ? s.fps() : kind == 1 ? s.slowPercent() : (double) s.tempMax);
        Collections.sort(out);
        return out;
    }

    private static double median(List<Double> sorted) {
        int n = sorted.size();
        return (sorted.get((n - 1) / 2) + sorted.get(n / 2)) / 2;
    }

    /** +1 / -1 so quando a diferenca passa do minimo E os dois grupos nao se sobrepoem. */
    private static int direction(List<Double> a, List<Double> b, double minimum) {
        double difference = median(a) - median(b);
        if (difference >= minimum && a.get(0) > b.get(b.size() - 1)) return 1;
        if (difference <= -minimum && a.get(a.size() - 1) < b.get(0)) return -1;
        return 0;
    }
}
