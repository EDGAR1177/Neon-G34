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
    private static final long LEAVE_MILLIS = 15_000, SAMPLE_MILLIS = 30_000,
            RETRY_MILLIS = 60_000;

    private final Context context;
    private final AppState state;
    private final Handler handler;
    private String foreground = "";
    private long lastQuery = System.currentTimeMillis() - 3_600_000;
    private long leftAt, lastRestore;
    private volatile long lastApplyAttempt;
    private boolean loaded;
    private volatile boolean applied;
    private volatile boolean busy;
    private volatile Session session;
    private final ThermalGovernor governor = new ThermalGovernor();
    private String thermalFps = "60";
    private long thermalModeChangedAt;
    private long lastThermalAttempt;
    private long lastThermalDumpAt;
    private ThermalGuard.Reading thermalSnapshot;
    private long lastReconcile;
    private static final long RECONCILE_MILLIS = 180_000;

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
            else if (now - session.lastSample >= SAMPLE_MILLIS) touchSession(now);
            applyOnce();
            reconcileIfNeeded();
            thermalControl();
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
                if (state.prefs.getLong("memory_check_session", -1L) != s.start) {
                    try {
                        CommandResult memory = MemoryCheck.read(new ShizukuCommandRunner(new ShizukuDevice(context)));
                        state.history("MemoryCheck inicial: exitCode=" + memory.exitCode + ", PSI=" + memory.stdout.trim()
                                + (memory.stderr.isEmpty() ? "" : ", stderr=" + memory.stderr));
                    } catch (Exception memoryError) {
                        state.history("MemoryCheck inicial não suportado: " + memoryError);
                    }
                    state.prefs.edit().putLong("memory_check_session", s.start).apply();
                }
                state.dropPending(s.start);
                List<String> ops = Optimizer.apply(context, s.game);
                state.addOps(s.start, ops);
                String confirmedFps = "";
                for (Engine.Entry entry : new Engine(new ShizukuDevice(context), state).active()) {
                    if (Engine.GAME_MODE.equals(entry.type) && s.game.equals(entry.pkg)
                            && "APLICADO".equals(entry.state)) {
                        if ("custom|45".equals(entry.applied)) confirmedFps = "45";
                        else if ("custom|60".equals(entry.applied)) confirmedFps = "60";
                        break;
                    }
                }
                thermalFps = confirmedFps;
                state.prefs.edit().putString("thermal_fps", confirmedFps).apply();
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

    /**
     * Revalida periodicamente os ajustes durante a sessao.
     * Se o Android redefinir um valor para o original, o NEON pode reaplicar.
     * Se outra fonte mudar para um terceiro valor, Engine registra conflito e preserva.
     */
    private void reconcileIfNeeded() {
        Session s = session;
        long now = System.currentTimeMillis();
        if (s == null || !applied || busy || !state.enabled()
                || !ShizukuDevice.authorized() || now - lastReconcile < RECONCILE_MILLIS) return;
        lastReconcile = now;
        submit(() -> {
            if (!state.enabled() || session != s) return;
            state.prefs.edit().putBoolean("running_ops", true).apply();
            try {
                String keepFps = thermalFps.matches("45|60") ? thermalFps : "60";
                List<String> ops = Optimizer.apply(context, s.game, keepFps);
                boolean changedOrFailed = false;
                for (String op : ops) {
                    if (Ops.is(op, Ops.APPLY, Ops.CONFIRMED)
                            || Ops.is(op, Ops.APPLY, Ops.FAILED)
                            || Ops.is(op, Ops.APPLY, Ops.PENDING)) {
                        changedOrFailed = true;
                        break;
                    }
                }
                if (changedOrFailed) state.addOps(s.start, ops);
                if (Ops.needsRetry(ops)) {
                    applied = false;
                    lastApplyAttempt = System.currentTimeMillis();
                }
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", "revalidacao dos ajustes: " + e).apply();
                applied = false;
                lastApplyAttempt = System.currentTimeMillis();
            } finally {
                state.prefs.edit().putBoolean("running_ops", false).apply();
            }
        });
    }
    /** Protecao termica: reduz o limite do jogo gerenciado sem tocar na resolucao. */
    private void thermalControl() {
        Session s = session;
        if (s == null || !applied || busy
                || !ShizukuDevice.authorized()) return;
        // O modo fixo sai assim que o aparelho esquenta, mesmo em jogo sem Game Mode gerenciado.
        if (MonitorService.read(context).hot()) releaseFixedPerformance(s);
        if (busy) return;
        // So adapta se o proprio NEON ainda possui um registro aplicado e sem conflito.
        // Se o usuario ou outro app mudou o Game Mode, a protecao nao disputa o ajuste.
        boolean managed = false;
        for (Engine.Entry entry : new Engine(new ShizukuDevice(context), state).active()) {
            if (Engine.GAME_MODE.equals(entry.type) && s.game.equals(entry.pkg)
                    && "APLICADO".equals(entry.state)
                    && ("custom|60".equals(entry.applied) || "custom|45".equals(entry.applied))) {
                managed = true;
                break;
            }
        }
        if (!managed) {
            if (!thermalFps.isEmpty()) {
                thermalFps = "";
                state.prefs.edit().putString("thermal_fps", "").apply();
            }
            return;
        }
        MonitorService.Reading reading = MonitorService.read(context);
        long now = System.currentTimeMillis();
        ThermalGuard.Reading dump = thermalSnapshot(now);
        int thermalStatus = dump == null || dump.status < 0 ? reading.thermal
                : Math.max(reading.thermal, dump.status);
        String target = governor.read(thermalStatus, reading.batteryC, reading.headroom);
        if (dump != null && dump.severe()) target = "45";
        else if (dump != null && dump.skinC >= 42f && "45".equals(thermalFps)) target = null;
        if (target == null || target.equals(thermalFps)
                || !ThermalGovernor.mayChange(now, lastThermalAttempt, thermalModeChangedAt)) return;
        lastThermalAttempt = now;
        final String targetFps = target;
        submit(() -> {
            state.prefs.edit().putBoolean("running_ops", true).apply();
            try {
                Engine engine = new Engine(new ShizukuDevice(context), new AppState(context));
                if (targetFps.equals("45")) {
                    // Ao entrar em protecao termica, desativa o modo fixo e restaura o estado anterior.
                    Engine.Result fixed = engine.restore(Engine.FIXED_PERFORMANCE + "|sistema", false);
                    if (fixed.outcome != Engine.Outcome.SKIPPED) {
                        state.addOps(s.start, java.util.Collections.singletonList(Ops.from(fixed)));
                    }
                }
                Engine.Result result = engine.add(new Engine.Change(Engine.GAME_MODE, s.game,
                        "custom|" + targetFps));
                state.addOps(s.start, java.util.Collections.singletonList(Ops.from(result)));
                if (result.outcome == Engine.Outcome.APPLIED || result.outcome == Engine.Outcome.ALREADY) {
                    thermalFps = targetFps;
                    thermalModeChangedAt = System.currentTimeMillis();
                    governor.reset();
                    state.prefs.edit().putString("thermal_fps", targetFps).apply();
                    state.history("proteção térmica: limite de " + Games.label(context, s.game) + " ajustado para " + targetFps + " FPS; resolução preservada");
                }
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", "proteção térmica: " + e).apply();
            } finally {
                state.prefs.edit().putBoolean("running_ops", false).apply();
            }
        });
    }

    /** Lê os sensores battery/skin no máximo a cada 30 s; falhas ficam registradas. */
    private ThermalGuard.Reading thermalSnapshot(long now) {
        if (now - lastThermalDumpAt < 30_000) return thermalSnapshot;
        lastThermalDumpAt = now;
        try {
            CommandResult result = new ShizukuCommandRunner(new ShizukuDevice(context))
                    .execute("dumpsys", "thermalservice");
            if (!result.succeeded()) {
                state.history("ThermalGuard falhou: exitCode=" + result.exitCode + " " + result.detail());
                return thermalSnapshot;
            }
            thermalSnapshot = ThermalGuard.parse(result.stdout);
            return thermalSnapshot;
        } catch (Exception e) {
            state.history("ThermalGuard indisponível: " + e);
            return thermalSnapshot;
        }
    }

    private void releaseFixedPerformance(Session s) {
        String key = Engine.FIXED_PERFORMANCE + "|sistema";
        boolean active = false;
        for (Engine.Entry e : new Engine(new ShizukuDevice(context), state).active()) {
            if (e.key().equals(key) && "APLICADO".equals(e.state)) active = true;
        }
        if (!active) return;
        submit(() -> {
            Engine.Result result = new Engine(new ShizukuDevice(context), state).restore(key, false);
            state.addOps(s.start, java.util.Collections.singletonList(Ops.from(result)));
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
        Session s = Session.begin(foreground, now, 0, Float.NaN, -1, Float.NaN);
        s.info.add("Modo: " + Rules.MODE);
        s.info.add("Serviço: controlador automático ativo");
        s.info.add("Shizuku: " + (ShizukuDevice.authorized() ? "autorizado" : "indisponível ou sem autorização"));
        s.info.add("Apps bancários e VPN protegidos; AppOps limitado a alvos permitidos");
        s.frameNote = "telemetria contínua de FPS/RAM removida do produto";
        session = s;
        loaded = false;
        applied = false;
        governor.reset();
        thermalModeChangedAt = 0;
        thermalFps = "";
        state.prefs.edit().putString("thermal_fps", "").apply();
        lastThermalAttempt = 0;
        lastThermalDumpAt = 0;
        thermalSnapshot = null;
        lastReconcile = 0;
        lastApplyAttempt = 0;
        state.prefs.edit().putString("session_open", s.encode()).commit();
        if (!ShizukuDevice.authorized()) {
            state.addOps(s.start, java.util.Collections.singletonList(
                    Ops.line(Ops.APPLY, Ops.PENDING, "aguardando o Shizuku autorizado: nada foi enviado")));
        }
    }

    /** Mantém apenas o relógio da sessão; não coleta FPS, RAM ou linha do tempo. */
    private void touchSession(long now) {
        Session s = session;
        if (s == null) return;
        s.lastSample = now;
        state.prefs.edit().putString("session_open", s.encode()).apply();
    }

    /** stopping = o servico esta parando agora, entao os contadores ainda sao desta sessao. */
    private void finish(long end, boolean stopping) {
        Session s = session;
        // Recuperada do disco sem nova leitura: os contadores podem ser de outra coisa.
        if (loaded) s.interrupted = true;
        session = null;
        state.prefs.edit().putString("thermal_fps", "").apply();
        leftAt = 0;
        lastRestore = 0;
        s.end = Math.max(s.start, Math.min(end, s.lastSample + SAMPLE_MILLIS));
        state.addSession(s);
        state.prefs.edit().remove("session_open").commit();
        AppState.WORKER.execute(() -> {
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
