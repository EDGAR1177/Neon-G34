package com.g34.optimizer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class EngineTest {
    static class FakeDevice implements Engine.Device {
        final Map<String, String> values = new HashMap<>();
        boolean unreadable, ignoreWrites, noPerformance;
        int writes;

        @Override
        public String read(String type, String pkg) throws Exception {
            if (unreadable) throw new Exception("sem leitura");
            return values.getOrDefault(type + pkg, type.equals(Engine.BUCKET) ? "20" : type.equals(Engine.GAME_MODE) ? "standard|0" : type.equals(Engine.DND) ? "0" : "allow");
        }

        @Override
        public void write(String type, String pkg, String value) {
            writes++;
            if (!ignoreWrites) values.put(type + pkg, value);
        }

        @Override
        public String unsupported(String type, String pkg, String value) {
            return noPerformance && value.equals("performance") ? "sem modo performance" : null;
        }
    }

    static class MemoryStore implements Engine.Store {
        List<String> saved = new ArrayList<>();
        boolean broken;

        @Override
        public List<String> entries() {
            return saved;
        }

        @Override
        public boolean save(List<String> entries) {
            if (broken) return false;
            saved = new ArrayList<>(entries);
            return true;
        }

        @Override
        public void history(String line) { }
    }

    private final FakeDevice device = new FakeDevice();
    private final MemoryStore store = new MemoryStore();
    private final Engine engine = new Engine(device, store);
    private static final String GAME = "com.example.game", APP = "com.example.app";
    private static final String APP_KEY = Engine.BACKGROUND + "|" + APP;

    private List<Engine.Result> optimize() {
        return engine.apply(Rules.changes(GAME, Arrays.asList(APP), false));
    }

    private String app() {
        return device.values.getOrDefault(Engine.BACKGROUND + APP, "allow");
    }

    @Test
    public void retriesOnlyPendingOrFailedOperations() {
        assertTrue(Ops.needsRetry(Arrays.asList(
                Ops.line(Ops.APPLY, Ops.PENDING, "aguardando"),
                Ops.line(Ops.NOTHING, Ops.CONFIRMED, "ja estava aplicado"))));
        assertTrue(Ops.needsRetry(Arrays.asList(
                Ops.line(Ops.APPLY, Ops.FAILED, "falhou"))));
        assertTrue(Ops.needsRetry(Arrays.asList(
                Ops.line(Ops.RESTORE, Ops.FAILED, "restauracao falhou"))));
        assertTrue(!Ops.needsRetry(Arrays.asList(
                Ops.line(Ops.APPLY, Ops.UNSUPPORTED, "nao suportado"),
                Ops.line(Ops.NOTHING, Ops.CONFIRMED, "nenhum app escolhido"))));
        assertTrue(!Ops.needsRetry(Arrays.asList(
                Ops.line(Ops.RESTORE, Ops.FAILED, "alterado por fora para deny; mantido"))));
    }

    @Test
    public void activatingTwiceKeepsTheTrueOriginal() {
        optimize();
        optimize();
        assertEquals("ignore", app());
        assertNull(device.values.get(Engine.BUCKET + APP));
        engine.restoreAll(false);
        assertEquals("allow", app());
        assertNull(device.values.get(Engine.BUCKET + APP));
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void resetByAndroidDuringGameCanBeAppliedAgainWithoutLosingOriginal() {
        String refreshKey = Engine.DISPLAY_REFRESH + "sistema";
        String gameKey = Engine.GAME_MODE + GAME;
        device.values.put(refreshKey, "120.0|60.0");
        device.values.put(gameKey, "standard|0");
        optimize();
        assertEquals("60.0|60.0", device.values.get(refreshKey));
        assertEquals("custom|60", device.values.get(gameKey));

        // Simula o Android retornando os valores ao estado original durante o jogo.
        device.values.put(refreshKey, "120.0|60.0");
        device.values.put(gameKey, "standard|0");
        optimize();

        assertEquals("60.0|60.0", device.values.get(refreshKey));
        assertEquals("custom|60", device.values.get(gameKey));
        engine.restoreAll(false);
        assertEquals("120.0|60.0", device.values.get(refreshKey));
        assertEquals("standard|0", device.values.get(gameKey));
    }

    @Test
    public void displayRefreshIsLimitedToSixtyDuringGameAndRestored() {
        String key = Engine.DISPLAY_REFRESH + "sistema";
        device.values.put(key, "120.0|60.0");
        Engine.Result applied = engine.add(new Engine.Change(Engine.DISPLAY_REFRESH, "sistema", "60.0|60.0"));
        assertEquals(Engine.Outcome.APPLIED, applied.outcome);
        assertEquals("60.0|60.0", device.values.get(key));

        Engine.Result restored = engine.restore(Engine.DISPLAY_REFRESH + "|sistema", false);
        assertEquals(Engine.Outcome.RESTORED, restored.outcome);
        assertEquals("120.0|60.0", device.values.get(key));
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void displayRefreshExternalChangeIsNeverOverwritten() {
        String key = Engine.DISPLAY_REFRESH + "sistema";
        device.values.put(key, "120.0|60.0");
        assertEquals(Engine.Outcome.APPLIED, engine.add(
                new Engine.Change(Engine.DISPLAY_REFRESH, "sistema", "60.0|60.0")).outcome);
        device.values.put(key, "90.0|60.0");
        assertEquals(Engine.Outcome.CONFLICT,
                engine.restore(Engine.DISPLAY_REFRESH + "|sistema", false).outcome);
        assertEquals("90.0|60.0", device.values.get(key));
    }

    @Test
    public void displayRefreshUnsetOriginalCanBeRestored() {
        String key = Engine.DISPLAY_REFRESH + "sistema";
        device.values.put(key, "unset|unset");
        assertEquals(Engine.Outcome.APPLIED, engine.add(
                new Engine.Change(Engine.DISPLAY_REFRESH, "sistema", "60.0|60.0")).outcome);
        assertEquals(Engine.Outcome.RESTORED,
                engine.restore(Engine.DISPLAY_REFRESH + "|sistema", false).outcome);
        assertEquals("unset|unset", device.values.get(key));
    }

    @Test
    public void gamePerformanceModeIsAppliedAndRestored() {
        device.values.put(Engine.GAME_MODE + GAME, "standard|0");
        Engine.Result applied = engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|60"));
        assertEquals(Engine.Outcome.APPLIED, applied.outcome);
        assertEquals("custom|60", device.values.get(Engine.GAME_MODE + GAME));

        Engine.Result restored = engine.restore(Engine.GAME_MODE + "|" + GAME, false);
        assertEquals(Engine.Outcome.RESTORED, restored.outcome);
        assertEquals("standard|0", device.values.get(Engine.GAME_MODE + GAME));
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void thermalLimitCanMoveBetweenSixtyAndFortyFiveAndRestoreOriginal() {
        device.values.put(Engine.GAME_MODE + GAME, "standard|0");
        assertEquals(Engine.Outcome.APPLIED,
                engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|60")).outcome);
        assertEquals(Engine.Outcome.APPLIED,
                engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|45")).outcome);
        assertEquals("custom|45", device.values.get(Engine.GAME_MODE + GAME));
        assertEquals(Engine.Outcome.APPLIED,
                engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|60")).outcome);
        assertEquals("custom|60", device.values.get(Engine.GAME_MODE + GAME));
        assertEquals(Engine.Outcome.RESTORED,
                engine.restore(Engine.GAME_MODE + "|" + GAME, false).outcome);
        assertEquals("standard|0", device.values.get(Engine.GAME_MODE + GAME));
    }

    @Test
    public void thermalLimitDoesNotOverwriteExternalGameModeChange() {
        device.values.put(Engine.GAME_MODE + GAME, "standard|0");
        assertEquals(Engine.Outcome.APPLIED,
                engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|60")).outcome);
        device.values.put(Engine.GAME_MODE + GAME, "custom|30");
        assertEquals(Engine.Outcome.CONFLICT,
                engine.add(new Engine.Change(Engine.GAME_MODE, GAME, "custom|45")).outcome);
        assertEquals("custom|30", device.values.get(Engine.GAME_MODE + GAME));
    }

    @Test
    public void unreadableValueIsNeverChanged() {
        device.unreadable = true;
        optimize();
        assertEquals(0, device.writes);
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void brokenStorageBlocksWrites() {
        store.broken = true;
        optimize();
        assertEquals(0, device.writes);
    }

    @Test
    public void ignoredWriteIsNeverReportedAsConfirmed() {
        device.ignoreWrites = true;
        for (Engine.Result r : optimize()) {
            assertTrue(!Ops.is(Ops.from(r), Ops.APPLY, Ops.CONFIRMED));
        }
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void confirmedOperationsAndRestoreHaveTheRightState() {
        for (Engine.Result r : optimize()) assertTrue(Ops.is(Ops.from(r), Ops.APPLY, Ops.CONFIRMED));
        for (Engine.Result r : engine.restoreAll(false)) {
            assertTrue(Ops.is(Ops.from(r), Ops.RESTORE, Ops.CONFIRMED));
        }
    }

    @Test
    public void externalChangeIsNotOverwrittenUnlessForced() {
        optimize();
        device.values.put(Engine.BACKGROUND + APP, "deny");
        Engine.Result conflict = engine.restore(APP_KEY, false);
        assertEquals(Engine.Outcome.CONFLICT, conflict.outcome);
        assertTrue(!Ops.needsRetry(Arrays.asList(Ops.from(conflict))));
        assertEquals("deny", app());
        assertEquals(Engine.Outcome.RESTORED, engine.restore(APP_KEY, true).outcome);
        assertEquals("allow", app());
    }

    @Test
    public void leftoversOfOldProfilesAreRestored() {
        engine.apply(Arrays.asList(new Engine.Change(Engine.GAME_MODE, GAME, "custom|60"),
                new Engine.Change(Engine.WAKE_LOCK, APP, "ignore")));
        new Engine(device, store).restoreAll(false);
        assertEquals("standard|0", device.values.get(Engine.GAME_MODE + GAME));
        assertEquals("allow", device.values.get(Engine.WAKE_LOCK + APP));
    }

    @Test
    public void userValueEqualToTargetIsLeftAlone() {
        device.values.put(Engine.BACKGROUND + APP, "ignore");
        optimize();
        engine.restoreAll(false);
        assertEquals("ignore", app());
    }

    @Test
    public void discardForgetsWithoutWriting() {
        optimize();
        int writes = device.writes;
        engine.discard(APP_KEY);
        engine.discard(Engine.RUN_IN_BACKGROUND + "|" + APP);
        engine.discard(Engine.FIXED_PERFORMANCE + "|sistema");
        engine.discard(Engine.BUCKET + "|" + APP);
        engine.discard(Engine.GAME_MODE + "|" + GAME);
        engine.discard(Engine.DISPLAY_REFRESH + "|sistema");
        assertEquals(writes, device.writes);
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void protectedAndSystemAppsAreNeverLimited() {
        java.util.Set<String> safe = Rules.PROTECTED_DEFAULT;
        assertTrue(Rules.canLimit("com.exemplo.app", false, false, safe));
        assertTrue(!Rules.canLimit("com.discord", false, false, safe));
        assertTrue(!Rules.canLimit("com.whatsapp", false, true, safe));
        assertTrue(!Rules.canLimit("com.google.android.gms", true, false, safe));
        assertTrue(Rules.canLimit("com.fabrica.pesado", true, true, safe));
        assertTrue(!Rules.canLimit("x; rm -rf", false, false, safe));
    }

    @Test
    public void rulesKeepThermalFortyFiveFpsDuringRevalidation() {
        List<Engine.Change> changes = Rules.changes(GAME, Arrays.asList(APP), false, "45");
        boolean found = false;
        for (Engine.Change change : changes) {
            if (change.type.equals(Engine.GAME_MODE) && change.pkg.equals(GAME)
                    && change.value.equals("custom|45")) found = true;
        }
        assertTrue(found);
    }

    @Test
    public void singleModeOnlyTouchesValidAppsAndAllowedThings() {
        List<Engine.Change> normal = Rules.changes(GAME, Arrays.asList(APP, GAME, "x; rm -rf"), false);
        assertEquals(5, normal.size());
        boolean hasBackground = false, hasDisplayLimit = false, hasGameLimit = false;
        for (Engine.Change change : normal) {
            if (change.type.equals(Engine.BACKGROUND) && change.pkg.equals(APP)) hasBackground = true;
            if (change.type.equals(Engine.DISPLAY_REFRESH) && change.value.equals("60.0|60.0")) hasDisplayLimit = true;
            if (change.type.equals(Engine.GAME_MODE) && change.pkg.equals(GAME)
                    && change.value.equals("custom|60")) hasGameLimit = true;
        }
        assertTrue(hasBackground);
        assertTrue(hasDisplayLimit);
        assertTrue(hasGameLimit);
        assertEquals(6, Rules.changes(GAME, Arrays.asList(APP), true).size());
    }


    @Test
    public void bucketMovedByAndroidIsNotOverwritten() {
        optimize();
        device.values.put(Engine.BUCKET + APP, "10");
        engine.restoreAll(false);
        assertEquals("10", device.values.get(Engine.BUCKET + APP));
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void bucketIsNeverLoosened() {
        device.values.put(Engine.BUCKET + APP, "40");
        optimize();
        assertEquals("40", device.values.get(Engine.BUCKET + APP));
    }

    @Test
    public void doNotDisturbOfTheUserIsKept() {
        device.values.put(Engine.DND + "sistema", "2");
        engine.apply(Rules.changes(GAME, Arrays.asList(APP), true));
        assertEquals("2", device.values.get(Engine.DND + "sistema"));
        device.values.put(Engine.DND + "sistema", "0");
        engine.apply(Rules.changes(GAME, Arrays.asList(APP), true));
        assertEquals("1", device.values.get(Engine.DND + "sistema"));
        engine.restoreAll(false);
        assertEquals("0", device.values.get(Engine.DND + "sistema"));
    }

    @Test
    public void bucketTheSystemWillNotMoveIsNotAFailure() {
        device.ignoreWrites = true;
        for (Engine.Result r : engine.apply(Arrays.asList(new Engine.Change(Engine.BUCKET, APP, "40")))) {
            assertEquals(Engine.Outcome.SKIPPED, r.outcome);
        }
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void readsThermalSensors() {
        String dump = "Cached temperatures:\n\tTemperature{mValue=99.0, mType=3, mName=old, mStatus=0}\n"
                + "Current temperatures from HAL:\n\tTemperature{mValue=30.8, mType=3, mName=skin, mStatus=0}\n"
                + "\tTemperature{mValue=41.0, mType=0, mName=cpu0, mStatus=0}\nCurrent cooling devices from HAL:\n";
        assertEquals("{skin=30.8, cpu0=41.0}", Thermals.parse(dump).toString());
        assertTrue(Thermals.parse("sem dados").isEmpty());
    }


    @Test
    public void parsesCustomGameModeFpsWithoutAssumingOtherModes() {
        String configs = "com.roblox.client interventions: \n[Name:com.roblox.client Modes: {"
                + "2=[Game Mode:2,Scaling:0.8,Use Angle:false,Fps:30,Loading Boost Duration:-1], "
                + "4=[Game Mode:4,Scaling:-1.0,Use Angle:false,Fps:60,Loading Boost Duration:-1]}]";
        assertTrue(Rules.hasCustomConfig(configs));
        assertEquals("60", Rules.parseCustomFps(configs));
        assertEquals("0", Rules.parseCustomFps(configs.substring(0, configs.indexOf("4=["))));
    }

    @Test
    public void knowsPopularGames() {
        assertTrue(GameList.known("com.roblox.client"));
        assertTrue(!GameList.known("com.whatsapp"));
    }

    @Test
    public void parsesRealAppOpsLines() {
        assertEquals("ignore", Rules.parseOp("WAKE_LOCK: ignore; time=+6s952ms ago; duration=+466ms", "WAKE_LOCK"));
        assertEquals("allow", Rules.parseOp("No operations.\nDefault mode: allow", "RUN_IN_BACKGROUND"));
    }

    @Test
    public void parsesOnlyKnownAnswers() {
        assertEquals("allow", Rules.parseBackground("No operations.\nDefault mode: allow"));
        assertNull(Rules.parseBackground("No operations."));
        assertEquals("ignore", Rules.parseBackground("RUN_ANY_IN_BACKGROUND: ignore; time=+1m ago"));
        assertNull(Rules.parseBackground("Uid mode: RUN_ANY_IN_BACKGROUND: ignore"));
        assertNull(Rules.parseBackground("Error: unknown package"));
        String modes = "a.b current mode: standard, available game modes: [standard,performance]";
        assertEquals("standard", Rules.parseCurrentMode(modes));
        assertTrue(Rules.modeAvailable(modes, "performance"));
        assertTrue(!Rules.modeAvailable(modes, "battery"));
        String customModes = "a.b current mode: standard, available game modes: [standard,performance,battery,custom]";
        assertTrue(Rules.modeAvailable(customModes, "custom"));
        assertNull(Rules.parseCurrentMode("Game mode not supported"));
    }

    // Saidas copiadas do Android 15 (emulador API 35).
    private static final String NONE = "com.neonx.testgame interventions: \n"
            + " No intervention found for package com.neonx.testgame";
    private static final String CUSTOM = "com.neonx.testgame interventions: \n[Name:com.neonx.testgame Modes: "
            + "{4=[Game Mode:4,Scaling:-1.0,Use Angle:false,Fps:60,Loading Boost Duration:-1]}]";

    @Test
    public void readsRealAndroid15GameModeAnswers() {
        String standard = "com.neonx.testgame current mode: standard, available game modes: [standard,custom]";
        String custom = "com.neonx.testgame current mode: custom, available game modes: [standard,custom]";
        assertTrue(Rules.noInterventions(NONE));
        assertTrue(!Rules.noInterventions(CUSTOM));
        assertEquals("standard|0", Rules.gameModeState(standard, NONE));
        assertEquals("custom|60", Rules.gameModeState(custom, CUSTOM));
        assertEquals("custom|45", Rules.gameModeState(custom, CUSTOM.replace("Fps:60", "Fps:45")));
        assertTrue(Rules.hasCustomConfig(CUSTOM));
        assertTrue(!Rules.hasCustomConfig(NONE));
        assertTrue(Rules.modeAvailable(standard, "custom"));
    }

    @Test
    public void heatLowersToFortyFiveAndRecoversToSixty() {
        ThermalGovernor g = new ThermalGovernor();
        assertNull(g.read(0, 42f, Float.NaN));
        assertEquals("45", g.read(0, 42f, Float.NaN));
        g.reset();
        assertEquals("45", g.read(ThermalGovernor.SEVERE, 30f, Float.NaN));
        for (int i = 0; i < 4; i++) assertNull(g.read(0, 35f, 0.3f));
        assertEquals("60", g.read(0, 35f, 0.3f));
    }

    @Test
    public void middleTemperatureOrMissingSensorNeverRaisesTheLimit() {
        ThermalGovernor g = new ThermalGovernor();
        for (int i = 0; i < 4; i++) g.read(0, 35f, 0.3f);
        assertNull(g.read(0, 40f, 0.3f)); // zona intermediaria zera a contagem
        assertNull(g.read(0, 35f, 0.3f));
        for (int i = 0; i < 10; i++) assertNull(g.read(0, Float.NaN, Float.NaN));
    }

    @Test
    public void limitIsNotChangedTooOften() {
        assertTrue(ThermalGovernor.mayChange(1_000_000, 0, 0));
        assertTrue(!ThermalGovernor.mayChange(1_000_000, 999_000, 0));
        assertTrue(!ThermalGovernor.mayChange(1_000_000, 0, 900_000));
        assertTrue(ThermalGovernor.mayChange(1_100_000, 0, 900_000));
    }

    @Test
    public void shizukuFailureIsNeverConfirmed() {
        Engine broken = new Engine(new FakeDevice() {
            @Override
            public void write(String type, String pkg, String value) {
                throw new IllegalStateException("Shizuku nao respondeu");
            }
        }, store);
        for (Engine.Result r : broken.apply(Rules.changes(GAME, Arrays.asList(APP), false))) {
            assertTrue(!Ops.is(Ops.from(r), Ops.APPLY, Ops.CONFIRMED));
        }
    }

    @Test
    public void restartedServiceRestoresFromTheJournal() {
        optimize();
        // O processo morre: outro motor, so com o registro salvo e o aparelho como ficou.
        Engine restarted = new Engine(device, store);
        restarted.restoreAll(false);
        assertEquals("allow", app());
        assertTrue(restarted.active().isEmpty());
    }

    @Test
    public void savedCustomLimitHasNoEffectOutsideCustomMode() {
        String factory = "com.x interventions: [Name:com.x Modes: {1=[Game Mode:1,Scaling:0.8,Use Angle:false,Fps:60],"
                + " 4=[Game Mode:4,Scaling:-1.0,Use Angle:false,Fps:45]}]";
        assertEquals("standard|0", Rules.gameModeState("com.x current mode: standard, available game modes: [standard,custom]", factory));
        assertEquals("custom|45", Rules.gameModeState("com.x current mode: custom, available game modes: [standard,custom]", factory));
        assertTrue(Rules.hasOtherModes(factory));
        assertTrue(!Rules.hasOtherModes("{4=[Game Mode:4,Scaling:-1.0,Fps:60]}"));
    }

    @Test
    public void banksAndVpnAreNeverLimited() {
        java.util.Set<String> none = java.util.Collections.emptySet();
        for (String app : new String[]{"br.com.intermedium", "com.vpn.lat", "com.nu.production"}) {
            assertTrue(app, !Rules.canLimit(app, false, false, none));
        }
        assertTrue(Rules.canLimit("com.zhiliaoapp.musically", false, false, none));
    }
}
