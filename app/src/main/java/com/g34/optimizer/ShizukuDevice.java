package com.g34.optimizer;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Ponte com o Shizuku. Usar somente fora da thread principal. */
public class ShizukuDevice extends ShellDevice {
    static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    static volatile String lastError = "";
    private static volatile IDiagnostics service;
    private static volatile CountDownLatch latch;

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IDiagnostics.Stub.asInterface(binder);
            CountDownLatch waiting = latch;
            if (waiting != null) waiting.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private final Context context;

    ShizukuDevice(Context context) {
        this.context = context.getApplicationContext();
    }

    static boolean installed(Context context) {
        try {
            context.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static boolean connected() {
        return Shizuku.pingBinder();
    }

    static boolean authorized() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException e) {
            lastError = e.toString();
            return false;
        }
    }

    @Override
    boolean ownsCustom(String pkg) {
        return context.getSharedPreferences("own_custom", Context.MODE_PRIVATE).getBoolean(pkg, false);
    }

    @Override
    void markCustom(String pkg) {
        context.getSharedPreferences("own_custom", Context.MODE_PRIVATE).edit().putBoolean(pkg, true).apply();
    }

    @Override
    IDiagnostics service() throws Exception {
        synchronized (ShizukuDevice.class) {
            return bind();
        }
    }

    private IDiagnostics bind() throws Exception {
        if (!authorized()) throw fail("Shizuku desconectado ou sem autorizacao");
        IDiagnostics current = service;
        if (current != null && current.asBinder().pingBinder()) return current;
        latch = new CountDownLatch(1);
        Shizuku.bindUserService(new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), DiagnosticsUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("diag")
                .version(11), CONNECTION);
        if (!latch.await(10, TimeUnit.SECONDS) || service == null) throw fail("Shizuku nao respondeu");
        return service;
    }

    @Override
    Exception fail(String message) {
        lastError = message;
        return new Exception(message);
    }
}
