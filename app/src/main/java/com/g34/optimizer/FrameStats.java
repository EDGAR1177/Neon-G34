package com.g34.optimizer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Le o histograma "present2present" do dumpsys SurfaceFlinger --timestats. */
final class FrameStats {
    private static final Pattern BUCKET = Pattern.compile("(\\d+)ms=(\\d+)");

    private FrameStats() { }

    /** So os blocos das camadas do pacote, para nao trafegar o dump inteiro. */
    static String filter(String dump, String pkg) {
        StringBuilder out = new StringBuilder();
        String[] blocks = dump.split("(?m)^\\s*layerName = ");
        for (int i = 1; i < blocks.length; i++) {
            int newline = blocks[i].indexOf('\n');
            if (newline > 0 && blocks[i].substring(0, newline).contains(pkg)) {
                out.append("layerName = ").append(blocks[i]).append('\n');
            }
        }
        return out.toString();
    }

    /** {quadros, soma em ms, lentos (>=25 ms), travadas (>=100 ms)} da camada com mais quadros, ou null. */
    static long[] parse(String filtered) {
        long[] best = null;
        String[] blocks = filtered.split("(?m)^\\s*layerName = ");
        for (String block : blocks) {
            int header = block.indexOf("present2present histogram");
            if (header < 0) continue;
            int line = block.indexOf('\n', header);
            if (line < 0) continue;
            int lineEnd = block.indexOf('\n', line + 1);
            Matcher m = BUCKET.matcher(block.substring(line + 1, lineEnd < 0 ? block.length() : lineEnd));
            long[] r = new long[4];
            while (m.find()) {
                long ms = Long.parseLong(m.group(1)), count = Long.parseLong(m.group(2));
                if (ms <= 0 || ms >= 1000) continue; // 1 s ou mais: pausa, nao quadro
                r[0] += count;
                r[1] += ms * count;
                if (ms >= 25) r[2] += count;
                if (ms >= 100) r[3] += count;
            }
            if (r[0] > 0 && (best == null || r[0] > best[0])) best = r;
        }
        return best;
    }
}
