package com.g34.optimizer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Roda no processo do Shizuku (UID shell). Somente comandos fixos, com argumentos validados. */
public class DiagnosticsUserService extends IDiagnostics.Stub {
    private static final int LIMIT = 6000;

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String diagnose(String game) {
        StringBuilder out = new StringBuilder();
        append(out, "getprop", "ro.product.model");
        append(out, "getprop", "ro.build.version.release");
        append(out, "cmd", "game"); // sem argumentos: mostra a ajuda
        if (Rules.validPackage(game)) {
            append(out, "cmd", "game", "list-modes", game);
            append(out, "cmd", "game", "list-configs", game);
            append(out, "device_config", "get", "game_overlay", game);
            append(out, "cmd", "appops", "get", game, "RUN_ANY_IN_BACKGROUND");
        }
        append(out, "dumpsys", "thermalservice");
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

    /** Quantos processos do pacote existem agora (para conferir o "am kill"). */
    @Override
    public String countProcesses(String pkg) {
        check(pkg);
        String all = run(500_000, "ps", "-A", "-o", "NAME");
        if (!all.startsWith("0\n")) return all;
        int count = 0;
        for (String line : all.split("\n")) {
            String name = line.trim();
            if (name.equals(pkg) || name.startsWith(pkg + ":")) count++;
        }
        return "0\n" + count;
    }

    private static void check(String pkg) {
        if (!Rules.validPackage(pkg)) throw new IllegalArgumentException("pacote invalido");
    }

    private void append(StringBuilder out, String... command) {
        out.append("\n$ ").append(String.join(" ", command)).append('\n').append(run(command)).append('\n');
    }

    private String run(String... command) {
        return run(LIMIT, command);
    }

    private String run(int limit, String... command) {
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
                } catch (Exception ignored) {
                    // processo encerrado
                }
            });
            reader.start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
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
