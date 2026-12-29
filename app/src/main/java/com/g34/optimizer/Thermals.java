package com.g34.optimizer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sensores de "dumpsys thermalservice". Vazio se o aparelho nao informar. */
final class Thermals {
    private static final Pattern SENSOR = Pattern.compile(
            "Temperature\\{mValue=(-?[0-9.]+), mType=-?\\d+, mName=([^,}]+)");

    private Thermals() { }

    static Map<String, Float> parse(String dump) {
        Map<String, Float> out = new LinkedHashMap<>();
        int start = dump.indexOf("Current temperatures from HAL:");
        if (start < 0) start = dump.indexOf("Cached temperatures:");
        if (start < 0) return out;
        String[] lines = dump.substring(start).split("\n");
        for (int i = 1; i < lines.length && out.size() < 16; i++) {
            Matcher m = SENSOR.matcher(lines[i]);
            if (!m.find()) break;
            try {
                float value = Float.parseFloat(m.group(1));
                if (value > -30 && value < 200) out.put(m.group(2).trim().replace('=', ' '), value);
            } catch (NumberFormatException ignored) {
                // sensor sem leitura
            }
        }
        return out;
    }
}
