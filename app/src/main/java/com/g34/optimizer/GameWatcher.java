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
    private static final long LEAVE_MILLIS = 15_000, SAMPLE_MILLIS = 15_000, MEASURE_MILLIS = 300_000,
            RETRY_MILLIS = 60_000;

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
        session = s;
        loaded = false;
        applied = false;
        lastApplyAttempt = 0;
        lastMeasure = now; // leituras pesadas durante o jogo: no maximo uma a cada 5 min
        state.prefs.edit().putString("session_open", s.encode()).commit();
        if (!ShizukuDevice.authorized()) {
            state.addOps(s.start, java.util.Collections.singletonList(
                    Ops.line(Ops.APPLY, Ops.PENDING, "aguardando o Shizuku autorizado: nada foi enviado")));
        }
        // A captura de quadros depende do Shizuku autorizado.
        // Sem autorização, não inicia uma chamada que já vai falhar.
        if (ShizukuDevice.authorized()) {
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
    }

    private void sample(long now) {
        Session s = session;
        MonitorService.Reading r = MonitorService.read(context);
        s.sample(now, r.freeMb, r.batteryC, r.thermal);
        loaded = false;
        if ((r.thermal >= PowerManager.THERMAL_STATUS_MODERATE || r.batteryC >= 42f)
                && ShizukuDevice.authorized()) {
            AppState.WORKER.execute(() -> {
                try {
                    List<String> thermalOps = Optimizer.restoreGameMode(context, s.game);
                    if (!thermalOps.isEmpty()) state.addOps(s.start, thermalOps);
                } catch (RuntimeException e) {
                    state.prefs.edit().putString("service_error", "proteção térmica: " + e).apply();
                }
            });
        }
        if (plugged()) s.charging = true;
        state.prefs.edit().putString("session_open", s.encode()).apply();
        if (now - lastMeasure >= MEASURE_MILLIS) {
            lastMeasure = now;
            AppState.WORKER.execute(() -> measure(s));
        }
    }

    private static class Measure {
        long[] frames;
        String note;
        Map<String, Float> sensors;
        int apps = -1;
    }

    private Measure read(ShizukuDevice device, String game) {
        Measure m = new Measure();
        try {
            m.frames = FrameStats.parse(device.frames(game));
            m.note = m.frames == null ? "o Android não informou quadros deste jogo" : "poucos quadros";
        } catch (Exception e) {
            m.note = "leitura falhou: " + e.getMessage();
        }
        try {
            m.sensors = device.thermals();
            m.apps = device.appProcesses();
        } catch (Exception ignored) {
            // o relatorio mostra "nao informados"
        }
        return m;
    }

    private static void merge(Session s, Measure m) {
        s.setFrames(m.frames);
        if (s.frames == 0) s.frameNote = m.note;
        if (m.sensors != null) s.addSensors(m.sensors);
        s.addAppProcesses(m.apps);
    }

    /** Fora da thread do servico; devolve o resultado para ela. */
    private void measure(Session s) {
        ShizukuDevice device = new ShizukuDevice(context);
        Measure m = read(device, s.game);
        verify(device, s);
        handler.post(() -> {
            if (session == s) merge(s, m);
        });
    }

    /** Le de novo cada ajuste registrado e diz se o sistema ainda o mostra. */
    private void verify(ShizukuDevice device, Session s) {
        List<String> checks = new ArrayList<>();
        List<String> known = state.ops(s.start);
        for (Engine.Entry e : new Engine(device, state).active()) {
            String result;
            try {
                result = device.read(e.type, e.pkg).equals(e.applied) ? Ops.CONFIRMED : Ops.FAILED;
            } catch (Exception ex) {
                result = Ops.FAILED;
            }
            String line = Ops.line(Ops.CHECK, result, e.type.replace('_', ' ') + " " + e.pkg + " = " + e.applied);
            if (!known.contains(line)) checks.add(line);
        }
        state.addOps(s.start, checks);
    }

    /** stopping = o servico esta parando agora, entao os contadores ainda sao desta sessao. */
    private void finish(long end, boolean stopping) {
        Session s = session;
        // Recuperada do disco sem nova leitura: os contadores podem ser de outra coisa.
        if (loaded) s.interrupted = true;
        boolean read = !loaded && (stopping || !s.interrupted);
        session = null;
        leftAt = 0;
        lastRestore = 0;
        s.end = Math.max(s.start, Math.min(end, s.lastSample + SAMPLE_MILLIS));
        state.addSession(s);
        state.prefs.edit().remove("session_open").commit();
        AppState.WORKER.execute(() -> {
            ShizukuDevice device = new ShizukuDevice(context);
            if (read) {
                merge(s, read(device, s.game));
                verify(device, s);
            }
            try {
                device.stopFrames();
            } catch (Exception e) {
                state.history("medicao de quadros nao foi desligada: " + e.getMessage());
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
