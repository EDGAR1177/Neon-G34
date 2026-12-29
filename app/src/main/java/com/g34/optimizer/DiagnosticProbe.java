package com.g34.optimizer;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Auditoria baseada em comandos reais e releitura do estado do Android. */
final class DiagnosticProbe {
    static final class Row {
        final String layer, command, exitCode, before, after, status;
        Row(String layer, String command, int exitCode, String before, String after, String status) {
            this.layer=layer; this.command=command; this.exitCode=String.valueOf(exitCode);
            this.before=before; this.after=after; this.status=status;
        }
        @Override public String toString() {
            return layer + " | " + command + " | " + exitCode + " | " + before + " | " + after + " | " + status;
        }
    }

    private final Context context;
    private final AppState state;
    private final ShizukuCommandRunner runner;

    DiagnosticProbe(Context context) {
        this.context=context.getApplicationContext();
        this.state=new AppState(context);
        this.runner=new ShizukuCommandRunner(new ShizukuDevice(context));
    }

    List<Row> run(String game) throws Exception {
        List<Row> rows = new ArrayList<>();
        Engine engine = new Engine(new ShizukuDevice(context), state);
        java.util.Set<String> activeKeys = new java.util.HashSet<>();
        for (Engine.Entry entry : engine.active()) {
            activeKeys.add(entry.type + "|" + entry.pkg);
            rows.add(probeEntry(entry));
        }
        for (String pkg : AppOpsOptimizer.diagnosticTargets(game)) {
            if (activeKeys.contains(Engine.BACKGROUND + "|" + pkg)) continue;
            CommandResult op = runner.execute("cmd","appops","get",pkg,"RUN_ANY_IN_BACKGROUND");
            String value = Rules.parseBackground(op.stdout);
            String status = !op.succeeded() ? "FALHOU"
                    : value == null ? "NAO_SUPORTADO"
                    : "ignore".equals(value) ? "JA_ESTAVA" : "FALHOU";
            rows.add(new Row("AppOps " + pkg, "cmd appops get " + pkg + " RUN_ANY_IN_BACKGROUND",
                    op.exitCode, "sem snapshot", value == null ? op.detail() : value, status));
        }

        if (game != null && Rules.validPackage(game)) {
            CommandResult op = runner.execute("cmd","appops","get",game,"RUN_ANY_IN_BACKGROUND");
            String value = Rules.parseBackground(op.stdout);
            rows.add(new Row("AppOps do jogo", "cmd appops get " + game + " RUN_ANY_IN_BACKGROUND",
                    op.exitCode, "leitura", value == null ? op.detail() : value,
                    !op.succeeded() ? "FALHOU" : value == null ? "NAO_SUPORTADO" : "CONFIRMADO"));

            CommandResult modes = runner.execute("cmd","game","list-modes",game);
            CommandResult configs = runner.execute("cmd","game","list-configs",game);
            String reason = Rules.gameModeSkipReason(configs.stdout);
            String stateNow = Rules.gameModeState(modes.stdout, configs.stdout);
            String status = !modes.succeeded() || !configs.succeeded() ? "FALHOU"
                    : reason != null ? "NAO_SUPORTADO" : "CONFIRMADO";
            int exit = !modes.succeeded() ? modes.exitCode : configs.exitCode;
            rows.add(new Row("Compatibilidade Game Mode", "cmd game list-modes/list-configs " + game,
                    exit, "sem alteração", reason == null ? stateNow : reason, status));
        }

        if (ProfileRouter.isCloud(game)) {
            CommandResult network = NetworkCheck.read(runner);
            rows.add(new Row("Cloud Network/VPN", "dumpsys connectivity", network.exitCode,
                    "somente leitura", NetworkCheck.summarize(network),
                    network.succeeded() ? "CONFIRMADO" : "NAO_SUPORTADO"));
        }

        CommandResult thermal = runner.execute("dumpsys","thermalservice");
        ThermalGuard.Reading reading = ThermalGuard.parse(thermal.stdout);
        rows.add(new Row("ThermalGuard", "dumpsys thermalservice", thermal.exitCode,
                "leitura", "status=" + reading.status + ", battery=" + reading.batteryC
                + ", skin=" + reading.skinC, thermal.succeeded() ? "CONFIRMADO" : "FALHOU"));

        CommandResult memory = MemoryCheck.read(runner);
        rows.add(new Row("MemoryCheck", "cat /proc/pressure/memory", memory.exitCode,
                "leitura pontual", memory.stdout.trim(),
                memory.succeeded() ? "CONFIRMADO" : "NAO_SUPORTADO"));

        String power = new ShizukuDevice(context).service().getFixedPerformance();
        int split = power.indexOf('\n');
        int powerExit = split < 0 ? -1 : parseExit(power.substring(0, split));
        String powerText = split < 0 ? power : power.substring(split + 1).trim();
        CommandResult powerResult = new CommandResult(powerExit, powerText, "");
        rows.add(new Row("Power HAL", "dumpsys power (estado do modo fixo)", powerExit,
                "somente leitura", powerText, ThermalGuard.powerHalStatus(powerResult).split(":", 2)[0]));
        rows.add(new Row("SessionShield", "WRITE_SETTINGS / brilho automático", 126,
                "não alterado", SessionShield.brightnessSupport(), "NAO_SUPORTADO"));
        return rows;
    }

    private static int parseExit(String value) {
        try { return Integer.parseInt(value.trim()); }
        catch (NumberFormatException e) { return -1; }
    }

    private Row probeEntry(Engine.Entry entry) throws Exception {
        CommandResult result;
        String command;
        String after;
        if (Engine.BACKGROUND.equals(entry.type)) {
            command = "cmd appops get " + entry.pkg + " RUN_ANY_IN_BACKGROUND";
            result = runner.execute("cmd","appops","get",entry.pkg,"RUN_ANY_IN_BACKGROUND");
            after = Rules.parseBackground(result.stdout);
        } else if (Engine.RUN_IN_BACKGROUND.equals(entry.type)) {
            command = "cmd appops get " + entry.pkg + " RUN_IN_BACKGROUND";
            result = runner.execute("cmd","appops","get",entry.pkg,"RUN_IN_BACKGROUND");
            after = Rules.parseOp(result.stdout, "RUN_IN_BACKGROUND");
        } else if (Engine.GAME_MODE.equals(entry.type)) {
            command = "cmd game list-modes/list-configs " + entry.pkg;
            CommandResult modes = runner.execute("cmd","game","list-modes",entry.pkg);
            CommandResult configs = runner.execute("cmd","game","list-configs",entry.pkg);
            result = new CommandResult(!modes.succeeded() ? modes.exitCode : configs.exitCode,
                    modes.stdout + "\n" + configs.stdout, modes.stderr + "\n" + configs.stderr);
            after = Rules.gameModeState(modes.stdout, configs.stdout);
        } else if (Engine.DISPLAY_REFRESH.equals(entry.type)) {
            command = "settings get system peak_refresh_rate + min_refresh_rate";
            CommandResult peak = runner.execute("settings","get","system","peak_refresh_rate");
            CommandResult min = runner.execute("settings","get","system","min_refresh_rate");
            result = new CommandResult(!peak.succeeded() ? peak.exitCode : min.exitCode,
                    peak.stdout.trim() + "|" + min.stdout.trim(), peak.stderr + min.stderr);
            after = result.stdout.trim().replace("null", "unset");
        } else if (Engine.BUCKET.equals(entry.type)) {
            command = "am get-standby-bucket " + entry.pkg;
            result = runner.execute("am","get-standby-bucket",entry.pkg);
            after = Rules.parseBucket(result.stdout);
        } else if (Engine.DND.equals(entry.type)) {
            command = "settings get global zen_mode";
            result = runner.execute("settings","get","global","zen_mode");
            after = result.stdout.trim();
        } else {
            return new Row(entry.type, "não há verificador", 126, entry.original, "não verificado", "NAO_SUPORTADO");
        }
        String status = !result.succeeded() ? "FALHOU"
                : after == null ? "NAO_SUPORTADO"
                : after.equals(entry.applied) ? "CONFIRMADO" : "FALHOU";
        return new Row(entry.type + " " + entry.pkg, command, result.exitCode, entry.original,
                after == null ? result.detail() : after, status);
    }

    String export(String game) throws Exception {
        List<Row> rows = run(game);
        int confirmed=0, failed=0, unsupported=0, already=0;
        int effectiveInterventions=0;
        StringBuilder out = new StringBuilder("NEON G34 — AUDITORIA DE OTIMIZAÇÃO\n");
        out.append("Modelo: ").append(android.os.Build.MODEL).append("\nAndroid: ")
                .append(android.os.Build.VERSION.RELEASE).append("\nJogo: ").append(game).append("\n\n");
        out.append("CAMADA | COMANDO | EXIT CODE | ANTES | DEPOIS | STATUS\n");
        for (Row row : rows) {
            out.append(row).append('\n');
            if ("CONFIRMADO".equals(row.status)) {
                confirmed++;
                if (!row.layer.equals("ThermalGuard") && !row.layer.equals("MemoryCheck")
                        && !row.layer.equals("Power HAL") && !row.layer.equals("SessionShield")
                        && !row.layer.startsWith("Compatibilidade") && !row.layer.equals("AppOps do jogo")
                        && !row.layer.equals("Cloud Network/VPN")) {
                    effectiveInterventions++;
                }
            } else if ("JA_ESTAVA".equals(row.status)) already++;
            else if ("NAO_SUPORTADO".equals(row.status)) unsupported++;
            else failed++;
        }
        String verdict = effectiveInterventions == 0 ? "SEM EFEITO"
                : failed == 0 && unsupported == 0 ? "EFETIVO" : "PARCIAL";
        out.append("\nVEREDITO: ").append(verdict).append("\nIntervenções confirmadas: ")
                .append(effectiveInterventions).append("\nJá estavam aplicadas: ").append(already)
                .append("\nLeituras confirmadas: ").append(confirmed)
                .append("\nNão suportados: ").append(unsupported).append("\nFalhas: ").append(failed).append('\n');
        return out.toString();
    }

}
