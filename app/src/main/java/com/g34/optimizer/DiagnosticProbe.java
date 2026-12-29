package com.g34.optimizer;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Auditoria baseada em comandos reais e releitura do estado do Android. */
final class DiagnosticProbe {
    static final class Row {
        final String layer, command, exitCode, before, after, status;
        Row(String layer, String command, String exitCode, String before, String after, String status) {
            this.layer=layer; this.command=command; this.exitCode=exitCode;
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
        for (Engine.Entry entry : engine.active()) {
            String command = commandFor(entry);
            if (command.isEmpty()) continue;
            String[] args = command.split(" ");
            CommandResult result = runner.execute(args);
            String after = result.stdout.trim();
            String status = !result.succeeded() ? "FALHOU"
                    : after.equals(entry.applied) || after.contains(entry.applied) ? "CONFIRMADO" : "FALHOU";
            rows.add(new Row(entry.type, command, String.valueOf(result.exitCode),
                    entry.original, after, status));
        }

        if (game != null && Rules.validPackage(game)) {
            String appops = "cmd appops get " + game + " RUN_ANY_IN_BACKGROUND";
            CommandResult op = runner.execute("cmd","appops","get",game,"RUN_ANY_IN_BACKGROUND");
            rows.add(new Row("AppOps do jogo", appops, String.valueOf(op.exitCode), "leitura", op.stdout.trim(),
                    !op.succeeded() ? "FALHOU" : "CONFIRMADO"));

            String modesCommand = "cmd game list-modes " + game;
            CommandResult modes = runner.execute("cmd","game","list-modes",game);
            CommandResult configs = runner.execute("cmd","game","list-configs",game);
            String reason = Rules.gameModeSkipReason(configs.stdout);
            String modeStatus = !modes.succeeded() || !configs.succeeded() ? "FALHOU"
                    : reason != null ? "NAO_SUPORTADO" : "CONFIRMADO";
            rows.add(new Row("Game Mode", modesCommand + " + list-configs", String.valueOf(
                    modes.succeeded() && configs.succeeded() ? 0 : modes.exitCode != 0 ? modes.exitCode : configs.exitCode),
                    "sem alteração", modes.stdout.trim() + " / " + configs.stdout.trim(), modeStatus));
        }

        CommandResult thermal = runner.execute("dumpsys","thermalservice");
        ThermalGuard.Reading reading = ThermalGuard.parse(thermal.stdout);
        rows.add(new Row("ThermalGuard", "dumpsys thermalservice", String.valueOf(thermal.exitCode),
                "status/battery/skin", "status=" + reading.status + ", battery=" + reading.batteryC
                + ", skin=" + reading.skinC, thermal.succeeded() ? "CONFIRMADO" : "FALHOU"));

        CommandResult memory = MemoryCheck.read(runner);
        rows.add(new Row("MemoryCheck", "cat /proc/pressure/memory", String.valueOf(memory.exitCode),
                "leitura pontual", memory.stdout.trim(), memory.succeeded() ? "CONFIRMADO" : "NAO_SUPORTADO"));
        return rows;
    }

    String export(String game) throws Exception {
        List<Row> rows = run(game);
        int confirmed=0, failed=0, unsupported=0;
        StringBuilder out = new StringBuilder("NEON G34 — AUDITORIA DE OTIMIZAÇÃO\n");
        out.append("Modelo: ").append(android.os.Build.MODEL).append("\nAndroid: ")
                .append(android.os.Build.VERSION.RELEASE).append("\nJogo: ").append(game).append("\n\n");
        out.append("CAMADA | COMANDO | EXIT CODE | ANTES | DEPOIS | STATUS\n");
        for (Row row : rows) {
            out.append(row).append('\n');
            if ("CONFIRMADO".equals(row.status)) confirmed++;
            else if ("NAO_SUPORTADO".equals(row.status)) unsupported++;
            else failed++;
        }
        String verdict = confirmed == 0 ? "SEM EFEITO" : failed == 0 && unsupported == 0 ? "EFETIVO" : "PARCIAL";
        out.append("\nVEREDITO: ").append(verdict).append("\nConfirmados: ").append(confirmed)
                .append("\nNão suportados: ").append(unsupported).append("\nFalhas: ").append(failed).append('\n');
        return out.toString();
    }

    private static String commandFor(Engine.Entry entry) {
        if (Engine.BACKGROUND.equals(entry.type))
            return "cmd appops get " + entry.pkg + " RUN_ANY_IN_BACKGROUND";
        if (Engine.RUN_IN_BACKGROUND.equals(entry.type))
            return "cmd appops get " + entry.pkg + " RUN_IN_BACKGROUND";
        if (Engine.GAME_MODE.equals(entry.type))
            return "cmd game list-modes " + entry.pkg;
        if (Engine.DISPLAY_REFRESH.equals(entry.type))
            return "settings get system peak_refresh_rate";
        if (Engine.DND.equals(entry.type))
            return "settings get global zen_mode";
        return "";
    }
}
