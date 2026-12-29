package com.g34.optimizer;

import java.util.Collections;
import java.util.List;

/** Proteção de sessão explicitamente opt-in. Não altera brilho automaticamente. */
final class SessionShield {
    private SessionShield() { }

    static List<Engine.Change> changes(AppState state) {
        if (!state.prefs.getBoolean("use_dnd", false)) return Collections.emptyList();
        return Collections.singletonList(new Engine.Change(Engine.DND, "sistema", "1"));
    }

    static String brightnessSupport() {
        return "NAO_SUPORTADO: bloqueio de brilho automático não é aplicado sem permissão WRITE_SETTINGS e confirmação do usuário";
    }
}
