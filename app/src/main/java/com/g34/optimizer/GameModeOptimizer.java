package com.g34.optimizer;

/** Gerencia Game Mode sem sobrescrever intervenções OEM ou reduzir resolução. */
final class GameModeOptimizer {
    private final Engine engine;

    GameModeOptimizer(Engine engine) { this.engine = engine; }

    Engine.Result apply(String gamePackage, String fps) {
        if (!"45".equals(fps) && !"60".equals(fps))
            throw new IllegalArgumentException("FPS precisa ser 45 ou 60");
        return engine.add(new Engine.Change(Engine.GAME_MODE, gamePackage, "custom|" + fps));
    }

    Engine.Result restore(String gamePackage) {
        return engine.restore(Engine.GAME_MODE + "|" + gamePackage, false);
    }
}
