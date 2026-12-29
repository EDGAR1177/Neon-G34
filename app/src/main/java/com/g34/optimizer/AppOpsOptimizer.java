package com.g34.optimizer;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Camada AppOps com lista explícita; não restringe banco nem VPN para preservar autenticação e rede. */
final class AppOpsOptimizer {
    private static final Set<String> DEFAULT_TARGETS = new LinkedHashSet<>(Arrays.asList(
            "com.zhiliaoapp.musically", "com.twitter.android", "com.instagram.android", "com.shopee.br"));

    private final Context context;
    private final AppState state;

    AppOpsOptimizer(Context context, AppState state) {
        this.context = context.getApplicationContext();
        this.state = state;
    }

    static List<String> diagnosticTargets(String activeGame) {
        Set<String> targets = new LinkedHashSet<>(DEFAULT_TARGETS);
        if (BuildConfig.ANY_DEVICE) targets.add("com.neonx.testbg");
        targets.remove(activeGame);
        if ("com.opencloudgaming.opennow".equals(activeGame)) targets.remove("com.opencloudgaming.opennow");
        else targets.add("com.opencloudgaming.opennow");
        return new ArrayList<>(targets);
    }

    List<Engine.Change> changes(String activeGame) {
        Set<String> targets = new LinkedHashSet<>(DEFAULT_TARGETS);
        if (BuildConfig.ANY_DEVICE) targets.add("com.neonx.testbg");
        targets.remove(activeGame);
        targets.remove("br.com.intermedium");
        targets.remove("com.vpn.lat");
        if ("com.opencloudgaming.opennow".equals(activeGame)) {
            targets.remove("com.opencloudgaming.opennow");
        } else {
            targets.add("com.opencloudgaming.opennow");
        }
        List<Engine.Change> changes = new ArrayList<>();
        for (String pkg : targets) {
            if (Optimizer.eligibleBackgroundApp(context, state, pkg, activeGame)) {
                changes.add(new Engine.Change(Engine.BACKGROUND, pkg, "ignore"));
                changes.add(new Engine.Change(Engine.BUCKET, pkg, "30"));
            }
        }
        return changes;
    }
}
