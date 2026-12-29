package com.g34.optimizer;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Camada AppOps: restringe apenas pacotes explicitamente permitidos e sempre usa o Engine reversível. */
final class AppOpsOptimizer {
    private static final Set<String> DEFAULT_TARGETS = new LinkedHashSet<>(Arrays.asList(
            "com.zhiliaoapp.musically", "com.twitter.android", "com.instagram.android", "com.shopee.br"));

    private final Context context;
    private final AppState state;
    private final Engine engine;

    AppOpsOptimizer(Context context, AppState state, Engine engine) {
        this.context = context.getApplicationContext();
        this.state = state;
        this.engine = engine;
    }

    List<Engine.Result> apply(String activeGame) {
        Set<String> targets = new LinkedHashSet<>(DEFAULT_TARGETS);
        targets.addAll(Optimizer.automaticBackgroundApps(context, state, activeGame));
        targets.remove(activeGame);
        targets.remove("br.com.intermedium"); // app bancário: manter notificações/autenticação
        targets.remove("com.vpn.lat");        // VPN: não interromper conectividade
        if (!"com.opencloudgaming.opennow".equals(activeGame)) targets.add("com.opencloudgaming.opennow");
        else targets.remove("com.opencloudgaming.opennow");

        List<Engine.Change> changes = new ArrayList<>();
        for (String pkg : targets) {
            if (Optimizer.eligibleBackgroundApp(context, state, pkg, activeGame)) {
                changes.add(new Engine.Change(Engine.BACKGROUND, pkg, "ignore"));
            }
        }
        return engine.apply(changes);
    }
}
