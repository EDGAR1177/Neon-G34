package com.g34.optimizer;

import java.util.Arrays;

/** Executor de comandos permitidos via serviço Shizuku. Argumentos são passados sem shell intermediário. */
public final class ShizukuCommandRunner {
    private final ShizukuDevice device;

    public ShizukuCommandRunner(ShizukuDevice device) {
        if (device == null) throw new IllegalArgumentException("device ausente");
        this.device = device;
    }

    public CommandResult execute(String... args) throws Exception {
        if (args == null || args.length == 0) throw new IllegalArgumentException("comando vazio");
        String response = device.service().execute(args);
        try {
            return CommandResult.fromWire(response);
        } catch (Exception e) {
            throw new Exception("Resposta inválida do serviço Shizuku para " + Arrays.toString(args) + ": " + response, e);
        }
    }
}
