package com.g34.optimizer;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Apps que costumam trabalhar muito em segundo plano. So pre-marcados: o usuario confirma.
 * Mensagens, e-mail, bancos e autenticadores ficam de fora de proposito.
 */
final class Suggest {
    private static final Set<String> HEAVY = new HashSet<>(Arrays.asList(
            "com.facebook.katana", "com.facebook.lite", "com.instagram.android",
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.kwai.video",
            "com.snapchat.android", "com.pinterest", "com.twitter.android", "com.netflix.mediaclient",
            "com.shopee.br", "com.mercadolibre", "com.alibaba.aliexpresshd", "com.einnovation.temu",
            "com.zzkko", "com.amazon.mShop.android.shopping"));

    private Suggest() { }

    static boolean heavy(String pkg) {
        return HEAVY.contains(pkg);
    }
}
