package com.g34.optimizer;

/** Leitura pontual de PSI; não encerra nem compacta processos. */
final class MemoryCheck {
    private MemoryCheck() { }
    static CommandResult read(ShizukuCommandRunner runner) throws Exception {
        return runner.execute("cat", "/proc/pressure/memory");
    }
}
