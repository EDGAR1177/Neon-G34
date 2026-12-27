package com.g34.optimizer;

import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;

import androidx.core.app.NotificationManagerCompat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** gameInFront = disparado pelo jogo aberto; so entao o Nao perturbe e pedido. */
    static Run activate(Context context, int profile, boolean gameInFront) {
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
                state.prefs.getBoolean("use_game_mode", false), gameInFront && state.prefs.getBoolean("use_dnd", false), hot));
        state.evidence(results);
        state.prefs.edit().remove("heat_removed").apply();

        String note = "";
        if (apps.isEmpty()) state.history("sem ajustes em apps: nenhum app escolhido para limitar");
        if (Rules.freesMemory(profile) && !apps.isEmpty()) {
            boolean closeFully = profile == Rules.EXTREME && state.prefs.getBoolean("close_fully", false);
            note = freeMemory(context, device, state, apps, closeFully, hot);
        }
        if (hot && profile == Rules.EXTREME) {
            state.history("protecao termica: modo performance SUSPENSO na ativacao");
            note += "\nAquecimento severo: modo performance nao solicitado.";
        }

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

    /**
     * Encerra os processos em cache dos apps escolhidos (ou fecha totalmente, se autorizado) e compacta a
     * memoria dos que o Android mantiver. Tudo contado antes e depois.
     */
    static String freeMemory(Context context, ShizukuDevice device, AppState state, Set<String> apps,
            boolean closeFully, boolean hot) {
        long before = MonitorService.read(context).freeMb;
        Map<String, Integer> running = new LinkedHashMap<>();
        List<String> forced = new ArrayList<>();
        for (String pkg : apps) {
            try {
                int count = device.processes(pkg);
                if (count == 0) continue;
                boolean force = closeFully && !hasSystemRole(context, pkg);
                if (force) device.forceStop(pkg);
                else device.killCached(pkg);
                if (force) forced.add(pkg);
                running.put(pkg, count);
            } catch (Exception e) {
                state.history("encerrar " + pkg + " FAILED: " + e.getMessage());
            }
        }
        if (!running.isEmpty()) SystemClock.sleep(700);
        int closed = 0, compacted = 0;
        for (Map.Entry<String, Integer> app : running.entrySet()) {
            String pkg = app.getKey();
            try {
                int left = device.processes(pkg);
                if (app.getValue() > left) {
                    closed += app.getValue() - left;
                    state.history("encerrar " + pkg + " ENCERRADO: " + (app.getValue() - left) + " processo(s)"
                            + (forced.contains(pkg) ? " (fechado totalmente)" : ""));
                }
                // Compactar gasta CPU: nao com aquecimento severo.
                if (left > 0 && !hot) {
                    long[] r = device.compact(pkg);
                    if (r[1] - r[2] >= 5 * 1024) { // menos de 5 MB e oscilacao normal
                        compacted++;
                        state.history("compactar " + pkg + " COMPACTADO: " + r[1] / 1024 + " -> "
                                + r[2] / 1024 + " MB em RAM");
                    } else {
                        state.history("compactar " + pkg + " MANTIDO: sem reducao medida");
                    }
                }
            } catch (Exception e) {
                state.history("liberar " + pkg + " FAILED: " + e.getMessage());
            }
        }
        String note = "Memoria: " + closed + " processo(s) encerrado(s), " + compacted
                + " app(s) compactado(s); RAM livre " + before + " -> " + MonitorService.read(context).freeMb + " MB";
        state.history(note);
        String when = AppState.time(System.currentTimeMillis());
        state.prefs.edit().putString("last_kill", when + " " + note).apply();
        if (closed > 0) state.prefs.edit().putString("ok_kill", when).apply();
        if (compacted > 0) state.prefs.edit().putString("ok_compact", when).apply();
        return note;
    }

    /**
     * Acessibilidade, leitor de notificacoes, administrador, VPN ou papel de parede: "force-stop" desligaria
     * algo que a restauracao nao refaz.
     */
    private static boolean hasSystemRole(Context context, String pkg) {
        String accessibility = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (accessibility != null && accessibility.contains(pkg + "/")) return true;
        if (NotificationManagerCompat.getEnabledListenerPackages(context).contains(pkg)) return true;
        List<ComponentName> admins = context.getSystemService(DevicePolicyManager.class).getActiveAdmins();
        if (admins != null) {
            for (ComponentName admin : admins) if (admin.getPackageName().equals(pkg)) return true;
        }
        if (!context.getPackageManager().queryIntentServices(
                new Intent("android.net.VpnService").setPackage(pkg), 0).isEmpty()) return true;
        WallpaperInfo wallpaper = WallpaperManager.getInstance(context).getWallpaperInfo();
        return wallpaper != null && wallpaper.getPackageName().equals(pkg);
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
