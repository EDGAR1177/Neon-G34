package com.g34.optimizer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Leitura e decisão térmica conservadora; não escreve em clocks, drivers ou interfaces OEM. */
final class ThermalGuard {
    private static final Pattern STATUS = Pattern.compile("(?m)^Thermal Status:\\s*(\\d+)");
    private static final Pattern TEMP = Pattern.compile("Temperature\\{mValue=([0-9.]+), mType=\\d+, mName=(battery|skin),");

    static final class Reading {
        final int status;
        final float batteryC;
        final float skinC;
        Reading(int status, float batteryC, float skinC) {
            this.status = status; this.batteryC = batteryC; this.skinC = skinC;
        }
        boolean severe() { return status >= 3 || batteryC >= 41.5f || skinC >= 43f; }
        String suggestedFps() { return severe() ? "45" : "60"; }
    }

    static Reading parse(String dump) {
        Matcher statusMatcher = STATUS.matcher(dump == null ? "" : dump);
        int status = statusMatcher.find() ? Integer.parseInt(statusMatcher.group(1)) : -1;
        float battery = Float.NaN, skin = Float.NaN;
        Matcher temp = TEMP.matcher(dump == null ? "" : dump);
        while (temp.find()) {
            float value = Float.parseFloat(temp.group(1));
            if ("battery".equals(temp.group(2))) battery = value;
            if ("skin".equals(temp.group(2))) skin = value;
        }
        return new Reading(status, battery, skin);
    }

    static String powerHalStatus(CommandResult result) {
        if (result.exitCode == 2) return "NAO_SUPORTADO: Power HAL não expõe estado verificável";
        if (!result.succeeded()) return "FALHOU: " + result.detail();
        return "CONFIRMADO: " + result.stdout.trim();
    }
}
