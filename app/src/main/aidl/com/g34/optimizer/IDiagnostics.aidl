package com.g34.optimizer;

// Lista fechada de operacoes. Cada resposta: "codigo_de_saida\ntexto".
interface IDiagnostics {
    void destroy() = 16777114; // codigo reservado pelo Shizuku
    String diagnose(String gamePackage) = 1;
    String getBackground(String pkg) = 2;
    String setBackground(String pkg, String mode) = 3;
    String listModes(String pkg) = 4;
    String setGameMode(String pkg, String mode) = 5;
    String getOverlay(String pkg) = 6;
    String listConfigs(String pkg) = 7;
    String getBucket(String pkg) = 8;
    String setBucket(String pkg, String bucket) = 9;
    String killCached(String pkg) = 10;
    String startFrames() = 11;
    String readFrames(String pkg) = 12;
    String stopFrames() = 13;
    String countProcesses(String pkg) = 14;
    String getOp(String pkg, String op) = 15;
    String setOp(String pkg, String op, String mode) = 16;
    String getDnd() = 17;
    String setDnd(String value) = 18;
    String compact(String pkg) = 19;
    String thermals() = 20;
    String countAppProcesses() = 21;
    String memoryPressure() = 22;
    String setGameModeFps(String pkg, String fps) = 23;
    String resetGameModeConfig(String pkg) = 24;
    String getDisplayRefresh() = 25;
    String setDisplayRefresh(String value) = 26;
    String getFixedPerformance() = 27;
    String setFixedPerformance(String value) = 28;
    String runStorageMaintenance(String gamePackage) = 29;
    String execute(String[] command) = 30;
}
