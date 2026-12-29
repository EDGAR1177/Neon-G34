package com.g34.optimizer;

/** Separa jogos executados localmente de clientes de cloud gaming. */
final class ProfileRouter {
    enum Profile { NATIVE, CLOUD }

    private ProfileRouter() { }

    static Profile profile(String packageName) {
        return "com.opencloudgaming.opennow".equals(packageName) ? Profile.CLOUD : Profile.NATIVE;
    }

    static boolean isCloud(String packageName) { return profile(packageName) == Profile.CLOUD; }
}
