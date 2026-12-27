package com.g34.optimizer;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Le o histograma "present2present" do dumpsys SurfaceFlinger --timestats. */
final class FrameStats {
    private static final Pattern BUCKET = Pattern.compile("(\\d+)ms=(\\d+)");

    private FrameStats() { }

    /** So nome e histograma das camadas do pacote, para nao trafegar (nem cortar) o dump inteiro. */
    static String filter(String dump, String pkg) {
        StringBuilder out = new StringBuilder();
        String[] blocks = dump.split("(?m)^\\s*layerName = ");
        for (int i = 1; i < blocks.length; i++) {
            int newline = blocks[i].indexOf('\n');
            String histogram = histogram(blocks[i]);
            if (newline > 0 && histogram != null && blocks[i].substring(0, newline).contains(pkg)) {
                out.append("layerName = ").append(blocks[i], 0, newline)
                        .append("\npresent2present histogram is as below:\n").append(histogram).append('\n');
            }
        }
        return out.toString();
    }

    private static String histogram(String block) {
        int header = block.indexOf("present2present histogram");
        int line = header < 0 ? -1 : block.indexOf('\n', header);
        if (line < 0) return null;
        int end = block.indexOf('\n', line + 1);
        return block.substring(line + 1, end < 0 ? block.length() : end);
    }

    /**
     * {quadros, soma em ms, lentos (>=25 ms), travadas (>=100 ms)} da camada com mais quadros, ou null.
     * A mesma camada pode vir em varios blocos (taxas diferentes, superficie recriada): sao somados.
     */
    static long[] parse(String filtered) {
        Map<String, long[]> layers = new HashMap<>();
        for (String block : filtered.split("(?m)^\\s*layerName = ")) {
            String histogram = histogram(block);
            if (histogram == null) continue;
            String name = block.substring(0, block.indexOf('\n')).replaceAll("#\\d+", "").trim();
            long[] r = layers.computeIfAbsent(name, key -> new long[5]);
            Matcher m = BUCKET.matcher(histogram);
            while (m.find()) {
                long ms = Long.parseLong(m.group(1)), count = Long.parseLong(m.group(2));
                if (ms <= 0 || ms >= 1000) continue; // 1 s ou mais: pausa, nao quadro
                r[0] += count;
                r[1] += ms * count;
                if (ms >= 25) r[2] += count;
                if (ms >= 100) r[3] += count;
                if (ms < 34) r[4] += count; // intervalos de 1 ms, guardados truncados
            }
        }
        long[] best = null;
        for (long[] r : layers.values()) {
            if (r[0] > 0 && (best == null || r[0] > best[0])) best = r;
        }
        return best == null ? null : new long[]{best[0], best[1] + best[4] / 2, best[2], best[3]};
    }
}
