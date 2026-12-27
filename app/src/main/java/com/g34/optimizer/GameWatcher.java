package com.g34.optimizer;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Detecta o jogo na frente: registra a partida e, se pedido, aplica e restaura o perfil.
 * check() roda sempre na thread do servico, a unica que mexe na partida aberta.
 */
final class GameWatcher {
    private static final long LEAVE_MILLIS = 15_000, SAMPLE_MILLIS = 15_000, MEASURE_MILLIS = 60_000,
            RETRY_MILLIS = 300_000;

    private final Context context;
    private final AppState state;
    private final Handler handler;
    private String foreground = "";
    private long lastQuery = System.currentTimeMillis() - 3_600_000;
    private long leftAt, lastMeasure, lastRestore, lastFree;
    private boolean loaded;
    private volatile boolean busy;
    private Session session;

    GameWatcher(Context context, AppState state, Handler handler) {
        this.context = context;
        this.state = state;
        this.handler = handler;
        session = Session.decode(state.prefs.getString("session_open", ""));
        loaded = session != null;
    }

    static boolean allowed(Context context) {
        return context.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    void check() {
        if (!allowed(context)) {
            // Sem o acesso nao da para saber quando o jogo fecha: desfazer agora.
            if (session != null) finish(session.lastSample, false);
            autoRestore();
            return;
        }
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
            finish(session.lastSample, false);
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
                if (session != null) finish(leftAt, false);
                autoRestore();
            }
        }
    }

    private void autoApply() {
        boolean done = state.prefs.getBoolean("auto_applied", false)
                && !state.prefs.getBoolean("restore_pending", false);
        if (busy || !state.prefs.getBoolean("auto", false) || done || !ShizukuDevice.authorized()) {
            return;
        }
        state.prefs.edit().putBoolean("auto_applied", true).remove("restore_pending").apply();
        submit(() -> {
            // O usuario pode ter desligado o automatico enquanto este pedido esperava.
            if (!state.prefs.getBoolean("auto", false)) return;
            Optimizer.Run run = Optimizer.activate(context, state.prefs.getInt("auto_profile", Rules.BALANCED), true);
            if (has(run, Engine.Outcome.APPLIED)) {
                state.prefs.edit().putString("ok_auto_apply", AppState.time(System.currentTimeMillis())).apply();
            }
            state.history("automatico: jogo aberto, perfil solicitado");
        });
    }

    private void autoRestore() {
        long now = System.currentTimeMillis();
        boolean retry = state.prefs.getBoolean("restore_pending", false);
        if (busy || !state.prefs.getBoolean("auto_applied", false) || !ShizukuDevice.authorized()
                || (retry && now - lastRestore < RETRY_MILLIS)) {
            return;
        }
        lastRestore = now;
        submit(() -> {
            Optimizer.Run run = Optimizer.restoreAll(context, false);
            // Conflito (alterado por fora) espera o usuario; falha e tentada de novo.
            boolean failed = has(run, Engine.Outcome.FAILED);
            boolean left = !new Engine(new ShizukuDevice(context), state).active().isEmpty();
            SharedPreferences.Editor edit = state.prefs.edit();
            edit.putBoolean("auto_applied", failed).putBoolean("restore_pending", failed);
            if (!left && has(run, Engine.Outcome.RESTORED)) {
                edit.putString("ok_auto_restore", AppState.time(System.currentTimeMillis()));
            }
            edit.commit();
            state.addToLastSession(run.results);
            state.history("automatico: jogo fechado, restauracao " + (left ? "INCOMPLETA" : "concluida"));
        });
    }

    private static boolean has(Optimizer.Run run, Engine.Outcome outcome) {
        for (Engine.Result r : run.results) if (r.outcome == outcome) return true;
        return false;
    }

    /** Servico parando: fecha a partida aberta com o que foi medido ate aqui. */
    void stop() {
        if (session != null) {
            session.interrupted = true;
            finish(session.lastSample, true);
        }
    }

    private void begin(long now) {
        MonitorService.Reading r = MonitorService.read(context);
        Session s = Session.begin(state.game(), now, r.freeMb, r.batteryC, r.thermal);
        for (Engine.Entry e : new Engine(new ShizukuDevice(context), state).active()) {
            s.before.add(e.type + " " + e.pkg + ": " + e.original + " -> " + e.applied + " (" + e.state + ")");
        }
        s.charging = plugged();
        boolean auto = state.prefs.getBoolean("auto", false);
        s.info.add("Perfil selecionado: " + Rules.name(auto
                ? state.prefs.getInt("auto_profile", Rules.BALANCED) : state.profile())
                + (auto ? " (automático)" : " (manual)"));
        s.info.add("Serviço: ativo");
        s.info.add("Shizuku: " + (ShizukuDevice.authorized() ? "autorizado" : "indisponível ou sem autorização"));
        s.info.add("Apps escolhidos para limitar: " + state.backgroundApps().size());
        session = s;
        loaded = false;
        lastMeasure = now - 40_000; // primeira conferencia cedo, por volta de 30 s
        lastFree = now;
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
        loaded = false;
        if (plugged()) s.charging = true;
        if (!busy && s.seconds() >= 30) {
            List<String> applied = new ArrayList<>();
            boolean pending = false;
            for (Engine.Entry e : new Engine(new ShizukuDevice(context), state).active()) {
                if (e.state.equals("APLICADO")) applied.add(e.key() + "=" + e.applied);
                else pending = true;
            }
            Collections.sort(applied);
            boolean changed = !applied.isEmpty();
            s.condition(changed ? state.profile() : Rules.NONE, changed, String.join(";", applied));
            if (pending) s.mixed = true;
        }
        state.prefs.edit().putString("session_open", s.encode()).apply();
        if (!busy && ShizukuDevice.authorized() && Rules.freesAgain(state.profile(), r.freeMb, r.lowMemory,
                state.prefs.getBoolean("thermal_hold", false), (now - lastFree) / 1000)) {
            lastFree = now;
            submit(() -> {
                Set<String> apps = state.backgroundApps();
                apps.removeIf(pkg -> Optimizer.essential(context, pkg) || pkg.equals(state.game()));
                if (state.profile() == Rules.EXTREME) {
                    Optimizer.freeMemory(context, new ShizukuDevice(context), state, apps,
                            state.prefs.getBoolean("close_fully", false), false);
                }
            });
        }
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
        List<String> checks = verify(device);
        long[] found = data;
        String reason = note;
        handler.post(() -> {
            if (session != s) return;
            s.setFrames(found);
            s.frameNote = reason;
            addNew(s, checks);
        });
    }

    /** Le de novo cada ajuste registrado e diz se o sistema ainda o mostra. */
    private List<String> verify(ShizukuDevice device) {
        List<String> checks = new ArrayList<>();
        for (Engine.Entry e : new Engine(device, state).active()) {
            String result;
            try {
                result = device.read(e.type, e.pkg).equals(e.applied) ? "conferido" : "NÃO confere";
            } catch (Exception ex) {
                result = "ilegível";
            }
            checks.add(e.type + " " + e.pkg + " " + e.applied + ": " + result);
        }
        return checks;
    }

    private static void addNew(Session s, List<String> checks) {
        for (String line : checks) if (!s.applied.contains(line)) s.applied.add(line);
    }

    /** stopping = o servico esta parando agora, entao os contadores ainda sao desta partida. */
    private void finish(long end, boolean stopping) {
        Session s = session;
        // Recuperada do disco sem nova leitura: os contadores podem ser de outra coisa.
        if (loaded) s.interrupted = true;
        boolean read = stopping || !s.interrupted;
        session = null;
        s.end = Math.max(s.start, Math.min(end, s.lastSample + SAMPLE_MILLIS));
        String events = state.prefs.getString("session_events", "");
        if (!events.isEmpty()) for (String line : events.split("\n")) s.events.add(line);
        state.addSession(s);
        state.prefs.edit().remove("session_open").remove("session_events").commit();
        AppState.WORKER.execute(() -> {
            ShizukuDevice device = new ShizukuDevice(context);
            if (read) try {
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
            if (read) addNew(s, verify(device));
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
