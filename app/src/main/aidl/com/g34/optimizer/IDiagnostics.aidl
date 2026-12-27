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
}
