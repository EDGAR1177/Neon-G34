package com.g34.optimizer;

interface IDiagnostics {
    void destroy() = 16777114; // codigo reservado pelo Shizuku
    String diagnose(String gamePackage) = 1;
}
