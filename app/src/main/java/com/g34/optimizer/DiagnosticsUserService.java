package com.g34.optimizer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Roda no processo do Shizuku (UID shell). Somente comandos fixos de leitura. */
public class DiagnosticsUserService extends IDiagnostics.Stub {
    private static final int LIMIT = 6000;

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String diagnose(String gamePackage) {
        StringBuilder out = new StringBuilder();
        run(out, "getprop", "ro.product.model");
        run(out, "getprop", "ro.build.version.release");
        run(out, "cmd", "game"); // sem argumentos: mostra a ajuda
        run(out, "settings", "get", "system", "peak_refresh_rate");
        run(out, "settings", "get", "system", "min_refresh_rate");
        if (gamePackage != null && gamePackage.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) {
            run(out, "device_config", "get", "game_overlay", gamePackage);
            run(out, "cmd", "game", "list-modes", gamePackage);
            run(out, "cmd", "game", "list-configs", gamePackage);
        }
        run(out, "dumpsys", "thermalservice");
        return out.toString();
    }

    private void run(StringBuilder out, String... command) {
        out.append("\n$ ").append(String.join(" ", command)).append('\n');
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (bytes.size() < LIMIT) bytes.write(buffer, 0, Math.min(n, LIMIT - bytes.size()));
                }
            }
            out.append(bytes.toString("UTF-8").trim());
            out.append("\n[saida ").append(process.waitFor()).append("]\n");
        } catch (Exception e) {
            out.append("ERRO: ").append(e).append('\n');
        }
    }
}
