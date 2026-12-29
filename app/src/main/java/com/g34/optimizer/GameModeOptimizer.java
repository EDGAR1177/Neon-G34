package com.g34.optimizer;

/** Gerencia Game Mode sem sobrescrever intervenções OEM ou reduzir resolução. */
final class GameModeOptimizer {
    private GameModeOptimizer() { }

    static Engine.Change change(String gamePackage, String fps) {
        if (!"45".equals(fps) && !"60".equals(fps))
            throw new IllegalArgumentException("FPS precisa ser 45 ou 60");
        return new Engine.Change(Engine.GAME_MODE, gamePackage, "custom|" + fps);
    }
}
