package com.g34.optimizer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Roda no processo do Shizuku (UID shell). Somente comandos fixos, com argumentos validados. */
public class DiagnosticsUserService extends IDiagnostics.Stub {
    private static final int LIMIT = 6000;

    @Override
    public String execute(String[] command) {
        try {
            if (!allowedCommand(command)) {
                return new org.json.JSONObject().put("exitCode", 126)
                        .put("stdout", "").put("stderr", "comando fora da lista permitida").toString();
            }
            return runStructured(command);
        } catch (Exception e) {
            try {
                return new org.json.JSONObject().put("exitCode", -1)
                        .put("stdout", "").put("stderr", e.toString()).toString();
            } catch (org.json.JSONException impossible) {
                return "{\"exitCode\":-1,\"stdout\":\"\",\"stderr\":\"erro interno\"}";
            }
        }
    }

    private static boolean allowedCommand(String[] c) {
        if (c == null || c.length == 0) return false;
        if (c.length == 5 && c[0].equals("cmd") && c[1].equals("appops")
                && c[2].equals("get") && Rules.validPackage(c[3]))
            return c[4].matches("RUN_ANY_IN_BACKGROUND|RUN_IN_BACKGROUND");
        if (c.length == 6 && c[0].equals("cmd") && c[1].equals("appops")
                && c[2].equals("set") && Rules.validPackage(c[3]))
            return c[4].matches("RUN_ANY_IN_BACKGROUND|RUN_IN_BACKGROUND")
                    && c[5].matches("allow|ignore|deny|default|foreground");
        if (c.length == 4 && c[0].equals("cmd") && c[1].equals("game")
                && c[2].matches("list-modes|list-configs") && Rules.validPackage(c[3])) return true;
        if (c.length == 5 && c[0].equals("cmd") && c[1].equals("game")
                && c[2].equals("mode") && c[3].matches("standard|performance|battery|custom")
                && Rules.validPackage(c[4])) return true;
        if (c.length == 6 && c[0].equals("cmd") && c[1].equals("game") && c[2].equals("set")
                && c[3].equals("--fps") && c[4].matches("45|60") && Rules.validPackage(c[5])) return true;
        if (c.length == 2 && c[0].equals("dumpsys") && c[1].equals("thermalservice")) return true;
        if (c.length == 2 && c[0].equals("dumpsys") && c[1].equals("connectivity")) return true;
        if (c.length == 2 && c[0].equals("cat") && c[1].equals("/proc/pressure/memory")) return true;
        if (c.length == 3 && c[0].equals("am") && c[1].equals("get-standby-bucket") && Rules.validPackage(c[2])) return true;
        if (c.length == 4 && c[0].equals("settings") && c[1].equals("get")
                && c[2].equals("system") && c[3].matches("peak_refresh_rate|min_refresh_rate")) return true;
        if (c.length == 4 && c[0].equals("settings") && c[1].equals("get")
                && c[2].equals("global") && c[3].equals("zen_mode")) return true;
        if (c.length == 5 && c[0].equals("settings") && c[1].equals("put")
                && c[2].equals("system") && c[3].matches("peak_refresh_rate|min_refresh_rate")
                && validRefresh(c[4])) return true;
        return c.length == 4 && c[0].equals("settings") && c[1].equals("delete")
                && c[2].equals("system") && c[3].matches("peak_refresh_rate|min_refresh_rate");
    }

    private String runStructured(String[] command) throws Exception {
        Process process = new ProcessBuilder(command).start();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        Thread outReader = new Thread(() -> copy(process.getInputStream(), stdout));
        Thread errReader = new Thread(() -> copy(process.getErrorStream(), stderr));
        outReader.start();
        errReader.start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            outReader.join(1000);
            errReader.join(1000);
            return new org.json.JSONObject().put("exitCode", -1).put("stdout", "")
                    .put("stderr", "tempo esgotado").toString();
        }
        outReader.join(2000);
        errReader.join(2000);
        return new org.json.JSONObject()
                .put("exitCode", process.exitValue())
                .put("stdout", stdout.toString("UTF-8").trim())
                .put("stderr", stderr.toString("UTF-8").trim()).toString();
    }

    private static void copy(InputStream input, ByteArrayOutputStream output) {
        try (InputStream in = input) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) {
                synchronized (output) {
                    if (output.size() < LIMIT) output.write(buffer, 0, Math.min(n, LIMIT - output.size()));
                }
            }
        } catch (Exception e) {
            try { output.write(("\\n[falha ao ler saída: " + e + "]").getBytes("UTF-8")); }
            catch (Exception secondary) { throw new IllegalStateException("falha registrando erro de leitura", secondary); }
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String diagnose(String game) {
        StringBuilder out = new StringBuilder();
        append(out, "getprop", "ro.product.model");
        append(out, "getprop", "ro.build.version.release");
        if (Rules.validPackage(game)) {
            append(out, "cmd", "appops", "get", game, "RUN_ANY_IN_BACKGROUND");
            // Descobre o que o fabricante realmente oferece para este jogo.
            // Apenas consulta; nenhum Game Mode e ativado ou alterado.
            append(out, "cmd", "game", "list-modes", game);
            append(out, "cmd", "game", "list-configs", game);
            append(out, "device_config", "get", "game_overlay", game);
        }
        // Auditoria somente de leitura: nao desativa protecoes nem altera limites.
        append(out, "device_config", "get", "activity_manager", "max_phantom_processes");
        append(out, "settings", "get", "global", "settings_enable_monitor_phantom_procs");
        append(out, "logcat", "-g");
        append(out, "dumpsys", "thermalservice");
        return out.toString();
    }

    @Override
    public String getDisplayRefresh() {
        String peak = run("settings", "get", "system", "peak_refresh_rate");
        String min = run("settings", "get", "system", "min_refresh_rate");
        if (!peak.startsWith("0\n") || !min.startsWith("0\n")) return "-1\nnao foi possivel ler a taxa de atualizacao";
        return "0\n" + normalizeSetting(peak.substring(2)) + "|" + normalizeSetting(min.substring(2));
    }

    @Override
    public String setDisplayRefresh(String value) {
        String[] parts = value.split("\\|", -1);
        if (parts.length != 2 || !validRefresh(parts[0]) || !validRefresh(parts[1]))
            throw new IllegalArgumentException("taxa de atualizacao invalida");
        String peak = putOrDeleteSetting("peak_refresh_rate", parts[0]);
        if (!peak.startsWith("0\n")) return peak;
        return putOrDeleteSetting("min_refresh_rate", parts[1]);
    }

    private static String normalizeSetting(String value) {
        String v = value.trim();
        return v.isEmpty() || v.equals("null") ? "unset" : v;
    }

    private static boolean validRefresh(String value) {
        return value.equals("unset") || value.matches("0(?:\\.0+)?|(?:[3-9][0-9]|1[0-9]{2}|2[0-4][0-9])(?:\\.[0-9]+)?");
    }

    private String putOrDeleteSetting(String key, String value) {
        return value.equals("unset") ? run("settings", "delete", "system", key)
                : run("settings", "put", "system", key, value);
    }

    /** Le o estado reportado pelo Power HAL; se o campo nao existir, nao presume suporte. */
    @Override
    public String getFixedPerformance() {
        String dump = run(60_000, "dumpsys", "power");
        if (!dump.startsWith("0\n")) return dump;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)(?:mFixedPerformanceModeEnabled|fixedPerformanceModeEnabled)\\s*[=:]\\s*(true|false)\\b").matcher(dump);
        return m.find() ? "0\n" + m.group(1).toLowerCase(java.util.Locale.ROOT)
                : "2\nestado do modo fixo nao exposto pelo Power HAL";
    }

    @Override
    public String setFixedPerformance(String value) {
        if (!value.matches("true|false")) throw new IllegalArgumentException("valor");
        return run("cmd", "power", "set-fixed-performance-mode-enabled", value);
    }

    /** Manutencao manual: nao roda durante sessao de jogo. */
    @Override
    public String runStorageMaintenance(String gamePackage) {
        check(gamePackage);
        StringBuilder out = new StringBuilder();
        String dexopt = run(6000, 120_000, "cmd", "package", "bg-dexopt-job");
        out.append("OTIMIZACAO DEX NATIVA\n").append(dexopt).append("\n");
        String compile = run(6000, 180_000, "cmd", "package", "compile", "-m", "speed", gamePackage);
        out.append("COMPILACAO DO JOGO ").append(gamePackage).append("\n").append(compile);
        return out.toString();
    }
    @Override
    public String getBackground(String pkg) {
        check(pkg);
        return run("cmd", "appops", "get", pkg, "RUN_ANY_IN_BACKGROUND");
    }

    @Override
    public String setBackground(String pkg, String mode) {
        check(pkg);
        if (!mode.matches("allow|ignore|deny|default|foreground")) throw new IllegalArgumentException("modo");
        return run("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", mode);
    }

    @Override
    public String listModes(String pkg) {
        check(pkg);
        return run("cmd", "game", "list-modes", pkg);
    }

    @Override
    public String setGameMode(String pkg, String mode) {
        check(pkg);
        if (!mode.matches("standard|performance|battery|custom")) throw new IllegalArgumentException("modo");
        return run("cmd", "game", "mode", mode, pkg);
    }

    @Override
    public String setGameModeFps(String pkg, String fps) {
        check(pkg);
        if (!fps.matches("45|60")) throw new IllegalArgumentException("FPS");
        return run("cmd", "game", "set", "--fps", fps, pkg);
    }

    @Override
    public String resetGameModeConfig(String pkg) {
        check(pkg);
        return run("cmd", "game", "reset", pkg);
    }

    @Override
    public String getOverlay(String pkg) {
        check(pkg);
        return run("device_config", "get", "game_overlay", pkg);
    }

    @Override
    public String listConfigs(String pkg) {
        check(pkg);
        return run("cmd", "game", "list-configs", pkg);
    }

    @Override
    public String getBucket(String pkg) {
        check(pkg);
        return run("am", "get-standby-bucket", pkg);
    }

    @Override
    public String setBucket(String pkg, String bucket) {
        check(pkg);
        if (!bucket.matches("10|20|30|40|45")) throw new IllegalArgumentException("faixa");
        return run("am", "set-standby-bucket", pkg, bucket);
    }

    /** "am kill" so encerra processos em cache; nao e force-stop. */
    @Override
    public String killCached(String pkg) {
        check(pkg);
        return run("am", "kill", pkg);
    }

    /** Contadores de quadros do SurfaceFlinger: so em memoria, nada e gravado no aparelho. */
    @Override
    public String startFrames() {
        run("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
        return run("dumpsys", "SurfaceFlinger", "--timestats", "-enable");
    }

    @Override
    public String readFrames(String pkg) {
        check(pkg);
        String all = run(2_000_000, "dumpsys", "SurfaceFlinger", "--timestats", "-dump");
        int newline = all.indexOf('\n');
        if (newline < 0) return all;
        String found = FrameStats.filter(all.substring(newline + 1), pkg);
        return all.substring(0, newline + 1) + (found.length() > 100_000 ? found.substring(0, 100_000) : found);
    }

    @Override
    public String stopFrames() {
        return run("dumpsys", "SurfaceFlinger", "--timestats", "-disable");
    }

    /** Quantos processos do pacote existem agora (para conferir o que foi encerrado). */
    @Override
    public String countProcesses(String pkg) {
        check(pkg);
        List<String[]> found = processes(pkg);
        return found == null ? "1\nnao foi possivel listar os processos" : "0\n" + found.size();
    }

    @Override
    public String getOp(String pkg, String op) {
        check(pkg);
        checkOp(op);
        return run("cmd", "appops", "get", pkg, op);
    }

    @Override
    public String setOp(String pkg, String op, String mode) {
        check(pkg);
        checkOp(op);
        if (!mode.matches("allow|ignore|deny|default|foreground")) throw new IllegalArgumentException("modo");
        return run("cmd", "appops", "set", pkg, op, mode);
    }

    @Override
    public String getDnd() {
        return run("settings", "get", "global", "zen_mode");
    }

    @Override
    public String setDnd(String value) {
        String[] names = {"off", "priority", "none", "alarms"};
        if (!value.matches("[0-3]")) throw new IllegalArgumentException("modo");
        return run("cmd", "notification", "set_dnd", names[Integer.parseInt(value)]);
    }

    /** Compacta a memoria dos processos do app sem fecha-los. Retorna "quantos antesKB depoisKB". */
    @Override
    public String compact(String pkg) {
        check(pkg);
        List<String[]> before = processes(pkg);
        if (before == null) return "1\nnao foi possivel listar os processos";
        int done = 0;
        String error = "";
        for (String[] process : before) {
            String out = run("am", "compact", "full", process[0]);
            if (out.startsWith("0\n") && !out.contains("Error")) done++;
            else error = out.replace('\n', ' ');
        }
        if (done == 0 && !before.isEmpty()) return "1\n" + error;
        try {
            Thread.sleep(1500); // a compactacao e assincrona
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        List<String[]> after = processes(pkg);
        if (after == null) return "1\nnao foi possivel conferir";
        // So os processos que existem antes e depois: um que saiu nao conta como compactado.
        long was = 0, now = 0;
        for (String[] a : before) {
            for (String[] b : after) {
                if (a[0].equals(b[0]) && a[1].matches("\\d+") && b[1].matches("\\d+")) {
                    was += Long.parseLong(a[1]);
                    now += Long.parseLong(b[1]);
                    break;
                }
            }
        }
        return "0\n" + done + " " + was + " " + now;
    }

    @Override
    public String thermals() {
        return run(60_000, "dumpsys", "thermalservice");
    }

    @Override
    public String memoryPressure() {
        return run("cat", "/proc/pressure/memory");
    }

    /** Quantos processos pertencem a apps (usuario u0_a...). */
    @Override
    public String countAppProcesses() {
        String all = run(500_000, "ps", "-A", "-o", "USER,NAME");
        if (!all.startsWith("0\n")) return all;
        int count = 0;
        for (String line : all.split("\n")) {
            if (line.matches("\\s*u\\d+_a\\d+\\s+.*")) count++;
        }
        return "0\n" + count;
    }

    /** {nome, RSS em KB} dos processos do pacote, ou null se o "ps" falhar. */
    private List<String[]> processes(String pkg) {
        String all = run(500_000, "ps", "-A", "-o", "NAME,RSS");
        if (!all.startsWith("0\n")) return null;
        List<String[]> found = new ArrayList<>();
        for (String line : all.split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2 && (p[0].equals(pkg) || p[0].startsWith(pkg + ":"))) found.add(p);
        }
        return found;
    }

    private static void checkOp(String op) {
        if (!op.matches("RUN_IN_BACKGROUND|WAKE_LOCK")) throw new IllegalArgumentException("operacao");
    }

    private static void check(String pkg) {
        if (!Rules.validPackage(pkg)) throw new IllegalArgumentException("pacote invalido");
    }

    private void append(StringBuilder out, String... command) {
        out.append("\n$ ").append(String.join(" ", command)).append('\n').append(run(command)).append('\n');
    }

    private String run(String... command) {
        return run(LIMIT, 10_000, command);
    }

    private String run(int limit, String... command) {
        return run(limit, 10_000, command);
    }

    private String run(int limit, long timeoutMs, String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        synchronized (bytes) {
                            if (bytes.size() < limit) bytes.write(buffer, 0, Math.min(n, limit - bytes.size()));
                        }
                    }
        } catch (Exception e) {
                    // processo encerrado
                }
            });
            reader.start();
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return "-1\ntempo esgotado";
            }
            reader.join(2000);
            synchronized (bytes) {
                return process.exitValue() + "\n" + bytes.toString("UTF-8").trim();
            }
        } catch (Exception e) {
            return "-1\n" + e;
        }
    }
}
