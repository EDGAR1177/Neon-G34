package com.g34.optimizer;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Jogos populares que nem sempre se declaram como jogo ao Android. */
final class GameList {
    private static final Set<String> KNOWN = new HashSet<>(Arrays.asList(
            "com.roblox.client", "com.dts.freefireth", "com.dts.freefiremax", "com.tencent.ig",
            "com.activision.callofduty.shooter", "com.mobile.legends", "com.mojang.minecraftpe",
            "com.supercell.brawlstars", "com.supercell.clashroyale", "com.supercell.clashofclans",
            "com.kiloo.subwaysurf", "com.miHoYo.GenshinImpact", "com.innersloth.spacemafia",
            "com.epicgames.fortnite", "com.king.candycrushsaga"));

    private GameList() { }

    static boolean known(String pkg) {
        return KNOWN.contains(pkg);
    }
}
