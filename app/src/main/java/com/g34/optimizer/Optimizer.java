package com.g34.optimizer;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.PowerManager;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Ativar e restaurar, usado pela tela e pelo servico. Chamar somente em AppState.WORKER. */
final class Optimizer {
    static class Run {
        final List<Engine.Result> results;
        final String note;

        Run(List<Engine.Result> results, String note) {
            this.results = results;
            this.note = note;
        }
    }

    private Optimizer() { }

    static boolean severe(Context context) {
        return context.getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE;
    }

    static Run activate(Context context, int profile) {
        AppState state = new AppState(context);
        if (!AppState.supportedModel()) return new Run(new ArrayList<>(), "Modelo nao suportado: nada alterado.");
        if (!ShizukuDevice.authorized()) return new Run(new ArrayList<>(), "Shizuku indisponivel: nada alterado.");
        ShizukuDevice device = new ShizukuDevice(context);
        Engine engine = new Engine(device, state);
        // A espera termica so vale enquanto o aparelho ainda estiver acima de "leve".
        int thermal = context.getSystemService(PowerManager.class).getCurrentThermalStatus();
        boolean hot = severe(context) || (state.prefs.getBoolean("thermal_hold", false)
                && thermal > PowerManager.THERMAL_STATUS_LIGHT);
        Set<String> apps = state.backgroundApps();
        apps.removeIf(pkg -> essential(context, pkg) || pkg.equals(state.game()));
        List<Engine.Result> results = engine.apply(Rules.changes(profile, state.game(), apps,
                state.prefs.getBoolean("use_game_mode", false), hot));
        state.evidence(results);
        state.prefs.edit().remove("heat_removed").apply();

        String note = "";
        if (profile == Rules.EXTREME && !apps.isEmpty()) {
            long before = MonitorService.read(context).freeMb;
            int accepted = 0;
            for (String pkg : apps) {
                try {
                    device.killCached(pkg);
                    accepted++;
                } catch (Exception e) {
                    state.history("encerrar_cache " + pkg + " falhou: " + e.getMessage());
                }
            }
            String kill = "Processos em cache: " + accepted + " de " + apps.size()
                    + " pedidos aceitos; RAM livre " + before + " -> " + MonitorService.read(context).freeMb + " MB";
            state.history(kill);
            state.prefs.edit().putString("last_kill", AppState.time(System.currentTimeMillis()) + " " + kill).apply();
            note = kill;
        }
        if (hot && profile == Rules.EXTREME) note += "\nAquecimento severo: modo performance nao solicitado.";

        int done = 0, problems = 0;
        for (Engine.Result r : results) {
            if (r.outcome == Engine.Outcome.APPLIED || r.outcome == Engine.Outcome.ALREADY
                    || r.outcome == Engine.Outcome.RESTORED) done++;
            else problems++;
        }
        String summary = done + problems == 0 ? "Sem ajustes: escolha apps a limitar."
                : problems == 0 ? "Ajustes confirmados: " + done
                : "Parcial: " + done + " confirmados, " + problems + " nao aplicados";
        int before = state.profile();
        state.prefs.edit().putInt("active_profile", profile)
                .putInt("previous_profile",
                        before == profile ? state.prefs.getInt("previous_profile", Rules.NONE) : before)
                .putString("profile_result", summary).commit();
        return new Run(results, note);
    }

    static Run restoreAll(Context context, boolean force) {
        AppState state = new AppState(context);
        Engine engine = new Engine(new ShizukuDevice(context), state);
        List<Engine.Result> results = engine.restoreAll(force);
        state.evidence(results);
        state.prefs.edit().remove("heat_removed").apply();
        if (engine.active().isEmpty()) {
            state.prefs.edit().putInt("active_profile", Rules.NONE).putBoolean("auto_applied", false).commit();
        } else {
            state.prefs.edit().putString("profile_result", "Restauracao incompleta").commit();
        }
        return new Run(results, "");
    }

    /** Teclado, telefone, SMS, tela inicial e relogio nunca sao limitados. */
    static boolean essential(Context context, String pkg) {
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
