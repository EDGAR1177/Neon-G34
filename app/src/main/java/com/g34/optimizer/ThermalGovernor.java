package com.g34.optimizer;

/** Decide entre 45 e 60 FPS pela temperatura, com histerese. Sem Android, para testar. */
final class ThermalGovernor {
    /** Valores de PowerManager.THERMAL_STATUS_LIGHT e _SEVERE. */
    static final int LIGHT = 1, SEVERE = 3;
    static final long RETRY_MILLIS = 60_000, MIN_BETWEEN_CHANGES = 120_000;

    private int hotReadings, coolReadings;

    /** "45", "60" ou null (manter como esta). NaN = sensor indisponivel. */
    String read(int status, float batteryC, float headroom) {
        boolean hot = status >= SEVERE || batteryC >= 41.5f || headroom >= 1.0f;
        boolean cool = status <= LIGHT && batteryC < 39f && (Float.isNaN(headroom) || headroom < 0.5f);
        if (hot) {
            coolReadings = 0;
            hotReadings++;
            return status >= SEVERE || hotReadings >= 2 ? "45" : null;
        }
        hotReadings = 0;
        if (!cool) {
            coolReadings = 0;
            return null;
        }
        return ++coolReadings >= 5 ? "60" : null;
    }

    void reset() {
        hotReadings = 0;
        coolReadings = 0;
    }

    /** Evita repetir tentativa em seguida e trocar de limite a todo momento. 0 = nunca. */
    static boolean mayChange(long now, long lastAttempt, long lastChange) {
        return now - lastAttempt >= RETRY_MILLIS
                && (lastChange == 0 || now - lastChange >= MIN_BETWEEN_CHANGES);
    }
}
