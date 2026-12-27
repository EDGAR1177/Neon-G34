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
public class ShizukuDevice implements Engine.Device {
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

    synchronized IDiagnostics service() throws Exception {
        if (!authorized()) throw fail("Shizuku desconectado ou sem autorizacao");
        IDiagnostics current = service;
        if (current != null && current.asBinder().pingBinder()) return current;
        latch = new CountDownLatch(1);
        Shizuku.bindUserService(new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), DiagnosticsUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("diag")
                .version(3), CONNECTION);
        if (!latch.await(10, TimeUnit.SECONDS) || service == null) throw fail("Shizuku nao respondeu");
        return service;
    }

    /** Devolve o texto se o comando saiu com 0; senao lanca excecao. */
    private String text(String response) throws Exception {
        int newline = response.indexOf('\n');
        String code = newline < 0 ? response : response.substring(0, newline);
        String text = newline < 0 ? "" : response.substring(newline + 1);
        if (!code.equals("0")) throw fail("comando falhou (" + code + "): " + shortText(text));
        return text;
    }

    @Override
    public String read(String type, String pkg) throws Exception {
        boolean background = type.equals(Engine.BACKGROUND);
        String output = text(background ? service().getBackground(pkg) : service().listModes(pkg));
        String value = background ? Rules.parseBackground(output) : Rules.parseCurrentMode(output);
        if (value == null) throw fail("resposta nao reconhecida: " + shortText(output));
        return value;
    }

    @Override
    public void write(String type, String pkg, String value) throws Exception {
        text(type.equals(Engine.BACKGROUND)
                ? service().setBackground(pkg, value) : service().setGameMode(pkg, value));
    }

    @Override
    public String unsupported(String type, String pkg, String value) throws Exception {
        if (!type.equals(Engine.GAME_MODE)) return null;
        // Protecao da tela: nao trocar o modo se houver reducao de resolucao configurada.
        String overlay = text(service().getOverlay(pkg));
        if (overlay.contains("downscaleFactor")) {
            return "o sistema tem reducao de resolucao configurada para este jogo";
        }
        String configs = text(service().listConfigs(pkg));
        if (configs.matches("(?is).*(downscal|scaling)\\w*\\s*[:=]\\s*0?\\.\\d.*")) {
            return "o jogo tem uma configuracao de resolucao reduzida";
        }
        String modes = text(service().listModes(pkg));
        if ("custom".equals(Rules.parseCurrentMode(modes))) {
            return "o jogo usa um modo personalizado, que pode mudar a resolucao";
        }
        return Rules.modeAvailable(modes, value) ? null : "o jogo nao oferece o modo " + value;
    }

    private static Exception fail(String message) {
        lastError = message;
        return new Exception(message);
    }

    private static String shortText(String text) {
        String flat = text.replace('\n', ' ').replace('\t', ' ');
        return flat.length() > 160 ? flat.substring(0, 160) : flat;
    }
}
