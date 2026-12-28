package com.g34.optimizer;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** O motor. Devolve cada operacao com o seu estado. Chamar somente em AppState.WORKER. */
final class Optimizer {
    private Optimizer() { }

    /** Executado com o jogo aberto. */
    static List<String> apply(Context context, String game) {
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
        apps.removeIf(pkg -> essential(context, pkg) || Games.isGame(context, state, pkg) || pkg.equals(game));
        List<Engine.Result> results = engine.apply(
                Rules.changes(game, apps, state.prefs.getBoolean("use_dnd", false)));
        state.evidence(results);
        for (Engine.Result r : results) ops.add(Ops.from(r));
        if (apps.isEmpty()) {
            ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, "nenhum app escolhido para limitar"));
        } else {
            freeMemory(context, device, state, apps, ops);
        }
        return ops;
    }

    /**
     * So com pressao real de memoria: encerra o que esta em cache nos apps escolhidos e compacta o que o Android
     * mantiver. Conta antes e depois.
     */
    private static void freeMemory(Context context, ShizukuDevice device, AppState state, Set<String> apps,
            List<String> ops) {
        MonitorService.Reading r = MonitorService.read(context);
        double psi = device.memoryPressure();
        // So no emulador de teste (ANY_DEVICE): simula o PSI, que nao da para provocar de forma confiavel.
        if (BuildConfig.ANY_DEVICE) {
            String fake = Settings.Global.getString(context.getContentResolver(), "neonx_test_psi");
            if (fake != null) psi = Double.parseDouble(fake);
        }
        String signals = "aviso de pouca memória do Android: " + (r.lowMemory ? "sim" : "não") + "; PSI: "
                + (Double.isNaN(psi) ? "indisponível" : String.format(Locale.ROOT, "%.2f%%", psi));
        // Nao iniciar tarefas extras de memoria enquanto o aparelho ja esta aquecendo.
        // Encerrar processos e compactar RAM tambem consome CPU; o Android gerencia a memoria sob calor.
        boolean thermalGuard = r.thermal >= PowerManager.THERMAL_STATUS_MODERATE
                || (!Float.isNaN(r.batteryC) && r.batteryC >= 42f);
        if (thermalGuard) {
            ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED,
                    "limpeza de memoria suspensa por temperatura (" + MonitorService.thermalName(r.thermal)
                            + ", bateria " + (Float.isNaN(r.batteryC) ? "indisponivel"
                                    : String.format(Locale.ROOT, "%.1f C", r.batteryC))
                            + "): nenhum processo encerrado ou compactado"));
            return;
        }
        if (!Rules.memoryPressure(r.lowMemory, psi)) {
            ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, "sem pressão de memória (" + signals
                    + "): nada encerrado nem compactado"));
            return;
        }
        ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, "pressão de memória detectada (" + signals + ")"));
        boolean hot = r.thermal >= PowerManager.THERMAL_STATUS_SEVERE;
        Map<String, Integer> running = new LinkedHashMap<>();
        for (String pkg : apps) {
            try {
                int count = device.processes(pkg);
                if (count == 0) {
                    ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, pkg + " nao estava na memoria"));
                    continue;
                }
                device.killCached(pkg);
                running.put(pkg, count);
            } catch (Exception e) {
                ops.add(Ops.line(Ops.APPLY, Ops.FAILED, "encerrar cache " + pkg + ": " + e.getMessage()));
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
                    ops.add(Ops.line(Ops.APPLY, Ops.CONFIRMED, "encerrar cache " + pkg + ": "
                            + (app.getValue() - left) + " processo(s) encerrado(s)"));
                }
                if (left == 0) continue;
                if (hot) {
                    ops.add(Ops.line(Ops.NOTHING, Ops.CONFIRMED, pkg + " mantido: aquecimento severo, sem compactar"));
                    continue;
                }
                long[] result = device.compact(pkg);
                if (result[1] - result[2] >= 5 * 1024) { // menos de 5 MB e oscilacao normal
                    compacted++;
                    ops.add(Ops.line(Ops.APPLY, Ops.CONFIRMED, "compactar " + pkg + ": " + result[1] / 1024
                            + " -> " + result[2] / 1024 + " MB em RAM"));
                } else {
                    ops.add(Ops.line(Ops.APPLY, Ops.FAILED, "compactar " + pkg + ": sem reducao medida"));
                }
            } catch (Exception e) {
                ops.add(Ops.line(Ops.APPLY, Ops.FAILED, "liberar " + pkg + ": " + e.getMessage()));
            }
        }
        String when = AppState.time(System.currentTimeMillis());
        if (closed > 0) state.prefs.edit().putString("ok_kill", when).apply();
        if (compacted > 0) state.prefs.edit().putString("ok_compact", when).apply();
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
