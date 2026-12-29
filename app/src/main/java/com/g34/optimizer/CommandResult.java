package com.g34.optimizer;

import org.json.JSONException;
import org.json.JSONObject;

/** Resultado verificavel de um comando executado pelo processo shell do Shizuku. */
public final class CommandResult {
    public final int exitCode;
    public final String stdout;
    public final String stderr;

    public CommandResult(int exitCode, String stdout, String stderr) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? "" : stdout;
        this.stderr = stderr == null ? "" : stderr;
    }

    static CommandResult fromWire(String wire) throws JSONException {
        JSONObject json = new JSONObject(wire);
        return new CommandResult(json.getInt("exitCode"),
                json.optString("stdout", ""), json.optString("stderr", ""));
    }

    public boolean succeeded() { return exitCode == 0; }

    public String detail() {
        String out = stdout.trim();
        String err = stderr.trim();
        if (!out.isEmpty() && !err.isEmpty()) return out + "\nSTDERR: " + err;
        return out.isEmpty() ? err : out;
    }
}
