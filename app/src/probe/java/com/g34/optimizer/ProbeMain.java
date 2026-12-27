package com.g34.optimizer;

import android.os.Looper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Roda o motor real como usuario shell: CLASSPATH=apk app_process / com.g34.optimizer.ProbeMain app jogo */
public class ProbeMain {
    public static void main(String[] args) throws Exception {
        Looper.prepare();
        String app = args[0], game = args[1];
        IDiagnostics shell = new DiagnosticsUserService();
        ShellDevice device = new ShellDevice() {
            @Override
            IDiagnostics service() {
                return shell;
            }
        };
        List<String> journal = new ArrayList<>();
        Engine engine = new Engine(device, new Engine.Store() {
            @Override
            public List<String> entries() {
                return new ArrayList<>(journal);
            }

            @Override
            public boolean save(List<String> lines) {
                journal.clear();
                journal.addAll(lines);
                return true;
            }

            @Override
            public void history(String line) {
                System.out.println("  " + line);
            }
        });
        String[] types = {Engine.BUCKET, Engine.BACKGROUND, Engine.WAKE_LOCK, Engine.RUN_IN_BACKGROUND, Engine.DND};
        String[] original = new String[types.length];
        for (int i = 0; i < types.length; i++) original[i] = device.read(types[i], app);
        System.out.println("ORIGINAL " + Arrays.toString(original));
        for (int p : new int[]{Rules.ECONOMY, Rules.BALANCED, Rules.EXTREME}) {
            System.out.println("PERFIL " + Rules.name(p));
            engine.apply(Rules.changes(p, game, Arrays.asList(app), true, true, false));
            for (Engine.Entry e : engine.active()) {
                String now = device.read(e.type, e.pkg);
                System.out.println("VERIFICA " + e.type + " aplicado=" + e.applied + " lido=" + now
                        + (now.equals(e.applied) ? " OK" : " DIFERENTE"));
            }
        }
        System.out.println("PROCESSOS antes " + device.processes(app));
        try {
            System.out.println("COMPACTAR " + Arrays.toString(device.compact(app)));
        } catch (Exception e) {
            System.out.println("COMPACTAR falhou " + e.getMessage());
        }
        device.killCached(app);
        Thread.sleep(1000);
        System.out.println("PROCESSOS depois do kill " + device.processes(app));
        device.forceStop(app);
        Thread.sleep(1000);
        System.out.println("PROCESSOS depois do force-stop " + device.processes(app));
        System.out.println("RESTAURAR");
        engine.restoreAll(false);
        String[] end = new String[types.length];
        for (int i = 0; i < types.length; i++) end[i] = device.read(types[i], app);
        System.out.println("FINAL " + Arrays.toString(end));
        System.out.println("REGISTRO restante " + engine.active().size());
        System.out.println(Arrays.equals(original, end) ? "RESTAURACAO OK" : "RESTAURACAO DIFERENTE");
        device.startFrames();
        Thread.sleep(60000);
        System.out.println("QUADROS " + Arrays.toString(FrameStats.parse(device.frames(game))));
        device.stopFrames();
        System.exit(0);
    }
}
