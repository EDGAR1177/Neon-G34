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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Detecta jogos sozinho. Regra: dentro de uma sessao aplica; fora dela o registro tem que ficar vazio.
 * check() roda sempre na thread do servico, a unica que mexe na sessao aberta.
 */
final class GameWatcher {
    private static final long LEAVE_MILLIS = 15_000, SAMPLE_MILLIS = 15_000,
            MEASURE_MILLIS = 300_000, RETRY_MILLIS = 60_000;

    private final Context context;
    private final AppState state;
    private final Handler handler;
    private String foreground = "";
    private long lastQuery = System.currentTimeMillis() - 3_600_000;
    private long leftAt, lastMeasure, lastRestore;
    private volatile long lastApplyAttempt;
    private boolean loaded;
    private volatile boolean applied;
    private volatile boolean busy;
    private volatile Session session;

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
            restoreOutsideGame();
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

        boolean inGame = state.enabled() && Games.isGame(context, state, foreground)
                && context.getSystemService(PowerManager.class).isInteractive();
        // Registro antigo demais (servico morto): fecha como interrompido.
        if (session != null && now - session.lastSample > 600_000) {
            session.interrupted = true;
            finish(session.lastSample, false);
        }
        if (inGame) {
            leftAt = 0;
            if (session != null && !session.game.equals(foreground)) finish(session.lastSample, false);
            if (session == null) begin(now);
            else if (now - session.lastSample >= SAMPLE_MILLIS) sample(now);
            applyOnce();
        } else if (session != null) {
            if (leftAt == 0) leftAt = now;
            else if (now - leftAt >= LEAVE_MILLIS || !state.enabled()) finish(leftAt, false);
        } else {
            restoreOutsideGame();
        }
    }

    private void applyOnce() {
        long now = System.currentTimeMillis();
        if (applied || busy || now - lastApplyAttempt < RETRY_MILLIS || !ShizukuDevice.authorized()) return;
        Session s = session;
        if (s == null) return;
        lastApplyAttempt = now;
        submit(() -> {
            if (!state.enabled() || session != s) return;
            state.prefs.edit().putBoolean("running_ops", true).apply();
            boolean retry = false;
            try {
                state.dropPending(s.start);
                List<String> ops = Optimizer.apply(context, s.game);
                state.addOps(s.start, ops);
                retry = Ops.needsRetry(ops);
                if (!retry) {
                    applied = true;
                    for (String op : ops) {
                        if (Ops.is(op, Ops.APPLY, Ops.CONFIRMED)) {
                            state.prefs.edit().putString("ok_auto_apply",
                                    AppState.time(System.currentTimeMillis())).apply();
                            break;
                        }
                    }
                }
            } catch (RuntimeException e) {
                retry = true;
                state.prefs.edit().putString("service_error", e.toString()).apply();
            } finally {
                if (retry) {
                    applied = false;
                    lastApplyAttempt = System.currentTimeMillis();
                }
                state.prefs.edit().putBoolean("running_ops", false).apply();
            }
        });
    }

    private void restoreOutsideGame() {
        long now = System.currentTimeMillis();
        boolean waiting = Optimizer.pendingRestore(context) && !ShizukuDevice.authorized();
        state.prefs.edit().putBoolean("restore_waiting", waiting).apply();
        if (busy || waiting || now - lastRestore < RETRY_MILLIS || !Optimizer.pendingRestore(context)) return;
        lastRestore = now;
        submit(() -> {
            try {
                List<String> ops = Optimizer.restore(context, false);
                List<Session> sessions = state.sessions();
                Session last = sessions.isEmpty() ? null : sessions.get(sessions.size() - 1);
                // Restauracao muito depois (ex.: reinicio) nao pertence a ultima sessao.
                state.addOps(last != null && System.currentTimeMillis() - last.end < 600_000 ? last.start : 0, ops);
                boolean pending = Optimizer.pendingRestore(context);
                state.prefs.edit().putBoolean("restore_waiting", pending)
                        .putString("ok_auto_restore", pending ? "" : AppState.time(System.currentTimeMillis())).apply();
                if (!pending) lastRestore = 0;
            } catch (RuntimeException e) {
                state.prefs.edit().putBoolean("restore_waiting", true)
                        .putString("service_error", "restauracao pendente: " + e).apply();
            }
        });
    }

    /** Servico parando: fecha a sessao com o que foi medido ate aqui. */
    void stop() {
        if (session != null) finish(session.lastSample, true);
    }

    private void begin(long now) {
        MonitorService.Reading r = MonitorService.read(context);
        Session s = Session.begin(foreground, now, r.freeMb, r.batteryC, r.thermal);
        s.charging = plugged();
        s.info.add("Modo: " + Rules.MODE);
        s.info.add("Serviço: ativo");
        s.info.add("Shizuku: " + (ShizukuDevice.authorized() ? "autorizado" : "indisponível ou sem autorização"));
        s.info.add("Apps escolhidos para limitar: " + state.backgroundApps().size());
        s.frameNote = "FPS nao medidos durante a otimizacao para evitar instrumentacao global";
        lastMeasure = now;
        session = s;
        loaded = false;
        applied = false;
        lastApplyAttempt = 0;
        state.prefs.edit().putString("session_open", s.encode()).commit();
        if (!ShizukuDevice.authorized()) {
            state.addOps(s.start, java.util.Collections.singletonList(
                    Ops.line(Ops.APPLY, Ops.PENDING, "aguardando o Shizuku autorizado: nada foi enviado")));
        }
        // A otimização não ativa instrumentação global do SurfaceFlinger.
        // Medição de quadros deve ser uma ação explícita de Diagnóstico, nunca automática.

    }

    private void sample(long now) {
        Session s = session;
        MonitorService.Reading r = MonitorService.read(context);
        s.sample(now, r.freeMb, r.batteryC, r.thermal);
        loaded = false;
        if (plugged()) s.charging = true;
        state.prefs.edit().putString("session_open", s.encode()).apply();
        if (now - lastMeasure >= MEASURE_MILLIS) {
            lastMeasure = now;
            AppState.WORKER.execute(() -> measureThermals(s));
        }
    }

    private void measureThermals(Session s) {
        ShizukuDevice device = new ShizukuDevice(context);
        try {
            Map<String, Float> sensors = device.thermals();
            int apps = device.appProcesses();
            handler.post(() -> {
                if (session == s) {
                    if (sensors != null) s.addSensors(sensors);
                    s.addAppProcesses(apps);
                    state.prefs.edit().putString("session_open", s.encode()).apply();
                }
            });
        } catch (Exception e) {
            state.history("leitura termica indisponivel: " + e.getMessage());
        }
    }

    /** stopping = o servico esta parando agora, entao os contadores ainda sao desta sessao. */
    private void finish(long end, boolean stopping) {
        Session s = session;
        // Recuperada do disco sem nova leitura: os contadores podem ser de outra coisa.
        if (loaded) s.interrupted = true;
        session = null;
        leftAt = 0;
        lastRestore = 0;
        s.end = Math.max(s.start, Math.min(end, s.lastSample + SAMPLE_MILLIS));
        state.addSession(s);
        state.prefs.edit().remove("session_open").commit();
        AppState.WORKER.execute(() -> {
            if (!loaded && ShizukuDevice.authorized()) {
                try {
                    Map<String, Float> sensors = new ShizukuDevice(context).thermals();
                    if (sensors != null) s.addSensors(sensors);
                    s.addAppProcesses(new ShizukuDevice(context).appProcesses());
                    verify(new ShizukuDevice(context), s);
                } catch (Exception e) {
                    state.history("leitura final indisponivel: " + e.getMessage());
                }
            }
            state.replaceSession(s);

            // A restauracao fica na mesma tarefa de encerramento: se o servico parar
            // enquanto uma aplicacao estiver ocupada, nao dependemos de outro tick.
            if (Optimizer.pendingRestore(context)) {
                if (ShizukuDevice.authorized()) {
                    try {
                        List<String> ops = Optimizer.restore(context, false);
                        state.addOps(s.start, ops);
                        boolean pending = Optimizer.pendingRestore(context);
                        state.prefs.edit().putBoolean("restore_waiting", pending)
                                .putString("ok_auto_restore", pending ? "" : AppState.time(System.currentTimeMillis()))
                                .apply();
                    } catch (RuntimeException e) {
                        state.prefs.edit().putBoolean("restore_waiting", true)
                                .putString("service_error", "restauracao pendente: " + e).apply();
                    }
                } else {
                    state.prefs.edit().putBoolean("restore_waiting", true).apply();
                }
            }
        });
        // Tambem tenta restaurar se o servico continuar ativo; a fila serializa as operacoes.
        restoreOutsideGame();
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
