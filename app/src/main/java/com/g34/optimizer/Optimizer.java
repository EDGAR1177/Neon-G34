package com.g34.optimizer;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.HashSet;

/** O motor. Devolve cada operacao com o seu estado. Chamar somente em AppState.WORKER. */
final class Optimizer {
    private static final Set<String> UNSUPPORTED_GAME_MODE = java.util.Collections.synchronizedSet(new HashSet<>());
    private Optimizer() { }

    /** Executa o conjunto de intervenções para a sessão ativa. */
    static List<String> apply(Context context, String game) {
        return apply(context, game, "60");
    }

    static List<String> apply(Context context, String game, String gameFps) {
        AppState state = new AppState(context);
        List<String> ops = new ArrayList<>();
        if (!AppState.supportedModel()) {
            ops.add(Ops.line(Ops.APPLY, Ops.UNSUPPORTED, "modelo diferente do Moto G34: nada alterado"));
            return ops;
        }
        if (!ShizukuDevice.authorized()) {
            ops.add(Ops.line(Ops.APPLY, Ops.PENDING, "aguardando o Shizuku autorizado: nada foi enviado"));
            return ops;
        }

        Engine engine = new Engine(new ShizukuDevice(context), state);
        List<Engine.Change> changes = new ArrayList<>();
        if (!ProfileRouter.isCloud(game)) {
            changes.add(new Engine.Change(Engine.DISPLAY_REFRESH, "sistema", "60.0|60.0"));
            MonitorService.Reading thermal = MonitorService.read(context);
            String safeFps = thermal.hot() ? "45" : gameFps;
            if (!UNSUPPORTED_GAME_MODE.contains(game)) {
                changes.add(GameModeOptimizer.change(game, safeFps));
            } else {
                ops.add(Ops.line(Ops.APPLY, Ops.UNSUPPORTED,
                        "Game Mode " + game + ": incompatibilidade já detectada; sem nova tentativa"));
            }
        }

        // AppOps é uma camada independente. Apps bancários e VPN ficam protegidos.
        changes.addAll(new AppOpsOptimizer(context, state).changes(game));
        changes.addAll(SessionShield.changes(state));

        List<Engine.Result> results = engine.apply(changes);
        state.evidence(results);
        for (Engine.Result result : results) {
            if (Engine.GAME_MODE.equals(result.type) && result.outcome == Engine.Outcome.SKIPPED
                    && !result.detail.startsWith("valor original ilegivel")) {
                UNSUPPORTED_GAME_MODE.add(game);
            }
            ops.add(Ops.from(result));
        }
        if (changes.size() <= 2) {
            ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED,
                    "nenhum aplicativo elegível para restrição AppOps nesta sessão"));
        }
        return ops;
    }

    /** Retira somente o modo Performance quando o aparelho entra em faixa térmica moderada ou pior. */
    static List<String> restoreGameMode(Context context, String game) {
        AppState state = new AppState(context);
        Engine engine = new Engine(new ShizukuDevice(context), state);
        Engine.Result result = engine.restore(Engine.GAME_MODE + "|" + game, false);
        List<String> ops = new ArrayList<>();
        if (result.outcome != Engine.Outcome.SKIPPED) {
            ops.add(Ops.line(Ops.RESTORE, result.outcome == Engine.Outcome.RESTORED
                    || result.outcome == Engine.Outcome.ALREADY ? Ops.CONFIRMED : Ops.FAILED,
                    "modo de jogo " + game + ": " + result.detail));
        }
        state.evidence(java.util.Collections.singletonList(result));
        return ops;
    }

    static List<String> restore(Context context, boolean force) {
        AppState state = new AppState(context);
        Engine engine = new Engine(new ShizukuDevice(context), state);
        List<Engine.Result> results = engine.restoreAll(force);
        state.evidence(results);
        List<String> ops = new ArrayList<>();
        for (Engine.Result r : results) {
            ops.add(r.outcome == Engine.Outcome.ALREADY
                    ? Ops.line(Ops.RESTORE, Ops.CONFIRMED, r.type.replace('_', ' ') + " " + r.pkg + ": " + r.detail)
                    : Ops.from(r));
        }
        return ops;
    }

    /** Ha ajuste registrado que ainda da para restaurar sem o usuario decidir? */
    static boolean pendingRestore(Context context) {
        for (Engine.Entry e : new Engine(new ShizukuDevice(context), new AppState(context)).active()) {
            if (!e.state.equals("CONFLITO")) return true;
        }
        return false;
    }

    /**
     * Descobre apps de usuario realmente usados recentemente. Nao inclui apps de sistema,
     * jogos, app atual, teclado, launcher, telefone, SMS ou componentes essenciais.
     * Sem Usage Access, retorna vazio: nunca restringe uma lista desconhecida.
     */
    static Set<String> automaticBackgroundApps(Context context, AppState state, String currentGame) {
        Set<String> candidates = new HashSet<>();
        UsageStatsManager usage = context.getSystemService(UsageStatsManager.class);
        if (usage == null) return candidates;
        long now = System.currentTimeMillis();
        try {
            List<UsageStats> stats = usage.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, now - 7L * 24 * 60 * 60 * 1000, now);
            if (stats == null) return candidates;
            for (UsageStats item : stats) {
                String pkg = item.getPackageName();
                if (item.getLastTimeUsed() > 0
                        && eligibleBackgroundApp(context, state, pkg, currentGame)) {
                    candidates.add(pkg);
                }
            }
        } catch (RuntimeException ignored) {
            // Acesso ao uso ausente ou bloqueado: comportamento seguro = nao alterar apps.
        }
        return candidates;
    }

    /** Um alvo so pode ser limitado se ainda existir, estiver habilitado e nao for essencial/jogo. */
    static boolean eligibleBackgroundApp(Context context, AppState state, String pkg, String currentGame) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(currentGame)
                || essential(context, pkg) || Games.isGame(context, state, pkg)) return false;
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(pkg, 0);
            return info.enabled && Rules.canLimit(pkg, (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0,
                    Suggest.heavy(pkg), state.protectedApps());
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Teclado, telefone, SMS, tela inicial, relogio e o Shizuku nunca sao limitados. */
    static boolean essential(Context context, String pkg) {
        if (pkg.equals(ShizukuDevice.SHIZUKU_PACKAGE) || pkg.equals(context.getPackageName())) return true;
        if (pkg.equals(Telephony.Sms.getDefaultSmsPackage(context))) return true;
        TelecomManager telecom = context.getSystemService(TelecomManager.class);
        if (telecom != null && pkg.equals(telecom.getDefaultDialerPackage())) return true;
        String keyboard = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        if (keyboard != null && keyboard.startsWith(pkg + "/")) return true;
        ResolveInfo home = context.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        if (home != null && home.activityInfo.packageName.equals(pkg)) return true;
        return pkg.contains("clock") || pkg.contains("alarm");
    }
}
