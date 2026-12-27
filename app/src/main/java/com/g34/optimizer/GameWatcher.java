package com.g34.optimizer;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.Process;

/**
 * Detecta o jogo na frente: registra a partida e, se pedido, aplica e restaura o perfil.
 * check() roda sempre na thread do servico, a unica que mexe na partida aberta.
 */
final class GameWatcher {
    private static final long LEAVE_MILLIS = 15_000, SAMPLE_MILLIS = 15_000, MEASURE_MILLIS = 60_000;

    private final Context context;
    private final AppState state;
    private final Handler handler;
    private String foreground = "";
    private long lastQuery = System.currentTimeMillis() - 3_600_000;
    private long leftAt, lastMeasure;
    private volatile boolean busy;
    private Session session;

    GameWatcher(Context context, AppState state, Handler handler) {
        this.context = context;
        this.state = state;
        this.handler = handler;
        session = Session.decode(state.prefs.getString("session_open", ""));
    }

    static boolean allowed(Context context) {
        return context.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    void check() {
        if (!allowed(context)) return;
        long now = System.currentTimeMillis();
        UsageEvents events = context.getSystemService(UsageStatsManager.class).queryEvents(lastQuery, now);
        UsageEvents.Event event = new UsageEvents.Event();
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event);
            if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) foreground = event.getPackageName();
        }
        lastQuery = now - 1000;

        boolean inGame = !state.game().isEmpty() && state.game().equals(foreground)
                && context.getSystemService(PowerManager.class).isInteractive();
        // Registro antigo demais (servico morto): fecha como interrompido.
        if (session != null && (now - session.lastSample > 600_000 || !session.game.equals(state.game()))) {
            session.interrupted = true;
            finish(session.lastSample);
        }
        if (inGame) {
            leftAt = 0;
            if (session == null) begin(now);
            else if (now - session.lastSample >= SAMPLE_MILLIS) sample(now);
            autoApply();
        } else if (session != null || state.prefs.getBoolean("auto_applied", false)) {
            if (leftAt == 0) {
                leftAt = now;
            } else if (now - leftAt >= LEAVE_MILLIS) {
                if (session != null) finish(leftAt);
                autoRestore();
            }
        }
    }

    private void autoApply() {
        if (busy || !state.prefs.getBoolean("auto", false) || state.prefs.getBoolean("auto_applied", false)
                || !ShizukuDevice.authorized()) {
            return;
        }
        state.prefs.edit().putBoolean("auto_applied", true).apply();
        submit(() -> {
            // O usuario pode ter desligado o automatico enquanto este pedido esperava.
            if (!state.prefs.getBoolean("auto", false)) return;
            Optimizer.activate(context, state.prefs.getInt("auto_profile", Rules.BALANCED));
            state.history("automatico: jogo aberto, perfil aplicado");
        });
    }

    private void autoRestore() {
        if (busy || !state.prefs.getBoolean("auto_applied", false) || !ShizukuDevice.authorized()) return;
        submit(() -> {
            Optimizer.restoreAll(context, false);
            state.prefs.edit().putBoolean("auto_applied", false).commit();
            state.history("automatico: jogo fechado, restauracao executada");
        });
    }

    private void begin(long now) {
        MonitorService.Reading r = MonitorService.read(context);
        Session s = Session.begin(state.game(), now, r.freeMb, r.batteryC, r.thermal);
        for (Engine.Entry e : new Engine(new ShizukuDevice(context), state).active()) {
            s.before.add(e.type + " " + e.pkg + ": " + e.original + " -> " + e.applied + " (" + e.state + ")");
        }
        s.charging = plugged();
        session = s;
        lastMeasure = now;
        state.prefs.edit().remove("session_events").putString("session_open", s.encode()).commit();
        AppState.WORKER.execute(() -> {
            try {
                new ShizukuDevice(context).startFrames();
            } catch (Exception e) {
                String note = "não foi possível iniciar a medição: " + e.getMessage();
                handler.post(() -> {
                    if (session == s) s.frameNote = note;
                });
            }
        });
    }

    private void sample(long now) {
        Session s = session;
        MonitorService.Reading r = MonitorService.read(context);
        s.sample(now, r.freeMb, r.batteryC, r.thermal);
        if (plugged()) s.charging = true;
        if (!busy && s.seconds() >= 30) {
            boolean changed = !new Engine(new ShizukuDevice(context), state).active().isEmpty();
            s.condition(changed ? state.profile() : Rules.NONE, changed);
        }
        state.prefs.edit().putString("session_open", s.encode()).apply();
        if (now - lastMeasure >= MEASURE_MILLIS) {
            lastMeasure = now;
            AppState.WORKER.execute(() -> measure(s));
        }
    }

    /** Fora da thread do servico: le quadros e confere os ajustes; devolve o resultado para ela. */
    private void measure(Session s) {
        ShizukuDevice device = new ShizukuDevice(context);
        long[] data = null;
        String note;
        try {
            data = FrameStats.parse(device.frames(s.game));
            note = data == null ? "o Android não informou quadros deste jogo" : "poucos quadros";
        } catch (Exception e) {
            note = "leitura falhou: " + e.getMessage();
        }
        StringBuilder checks = new StringBuilder();
        for (Engine.Entry e : new Engine(device, state).active()) {
            String result;
            try {
                result = device.read(e.type, e.pkg).equals(e.applied) ? "conferido" : "NÃO confere";
            } catch (Exception ex) {
                result = "ilegível";
            }
            checks.append(e.type).append(' ').append(e.pkg).append(' ').append(e.applied)
                    .append(": ").append(result).append('\n');
        }
        long[] found = data;
        String reason = note;
        handler.post(() -> {
            if (session != s) return;
            s.setFrames(found);
            s.frameNote = reason;
            for (String line : checks.toString().split("\n")) {
                if (!line.isEmpty() && !s.applied.contains(line)) s.applied.add(line);
            }
        });
    }

    private void finish(long end) {
        Session s = session;
        session = null;
        s.end = Math.max(s.start, Math.min(end, s.lastSample + SAMPLE_MILLIS));
        String events = state.prefs.getString("session_events", "");
        if (!events.isEmpty()) for (String line : events.split("\n")) s.events.add(line);
        state.addSession(s);
        state.prefs.edit().remove("session_open").remove("session_events").commit();
        AppState.WORKER.execute(() -> {
            ShizukuDevice device = new ShizukuDevice(context);
            try {
                long[] data = FrameStats.parse(device.frames(s.game));
                s.setFrames(data);
                if (data == null && s.frames == 0) s.frameNote = "o Android não informou quadros deste jogo";
            } catch (Exception e) {
                if (s.frames == 0) s.frameNote = "leitura falhou: " + e.getMessage();
            }
            try {
                device.stopFrames();
            } catch (Exception e) {
                state.history("medicao de quadros nao foi desligada: " + e.getMessage());
            }
            state.replaceSession(s);
        });
    }

    private boolean plugged() {
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private void submit(Runnable job) {
        busy = true;
        AppState.WORKER.execute(() -> {
            try {
                job.run();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", e.toString()).apply();
            } finally {
                busy = false;
            }
        });
    }
}
