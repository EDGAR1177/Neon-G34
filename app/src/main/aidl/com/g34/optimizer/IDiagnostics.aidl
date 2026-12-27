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
}
