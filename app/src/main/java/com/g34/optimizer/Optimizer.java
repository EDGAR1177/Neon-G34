package com.g34.optimizer;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** O motor. Devolve cada operacao com o seu estado. Chamar somente em AppState.WORKER. */
final class Optimizer {
    private Optimizer() { }

    /** Executado com o jogo aberto. */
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
        ShizukuDevice device = new ShizukuDevice(context);
        Engine engine = new Engine(device, state);
        Set<String> apps = state.backgroundApps();
        // Revalida a selecao salva em cada sessao: remove pacotes desinstalados,
        // desativados, jogos e componentes essenciais antes de enviar qualquer AppOp.
        apps.removeIf(pkg -> !eligibleBackgroundApp(context, state, pkg, game));
        List<Engine.Change> changes = Rules.changes(game, apps, state.prefs.getBoolean("use_dnd", false), gameFps);
        List<Engine.Result> results = engine.apply(changes);
        state.evidence(results);
        for (Engine.Result r : results) ops.add(Ops.from(r));
        if (apps.isEmpty()) {
            ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, "nenhum app escolhido para limitar"));
        }
        // Nao encerra processos em cache nem compacta apps durante o jogo.
        // Essas tarefas consomem CPU e podem provocar recargas; a RAM fica sob gestao do Android.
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

    /** Um alvo so pode ser limitado se ainda existir, estiver habilitado e nao for essencial/jogo. */
    static boolean eligibleBackgroundApp(Context context, AppState state, String pkg, String currentGame) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(currentGame)
                || essential(context, pkg) || Games.isGame(context, state, pkg)) return false;
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(pkg, 0);
            return info.enabled;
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
