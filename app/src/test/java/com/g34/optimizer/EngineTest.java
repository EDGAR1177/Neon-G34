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
            return values.getOrDefault(type + pkg, type.equals(Engine.BUCKET) ? "20" : type.equals(Engine.GAME_MODE) ? "standard" : type.equals(Engine.DND) ? "0" : "allow");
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

    private void profile(int profile) {
        engine.apply(Rules.changes(profile, GAME, Arrays.asList(APP), true, false, false));
    }

    private String app() {
        return device.values.getOrDefault(Engine.BACKGROUND + APP, "allow");
    }

    private String mode() {
        return device.values.getOrDefault(Engine.GAME_MODE + GAME, "standard");
    }

    @Test
    public void switchingProfilesKeepsTheTrueOriginal() {
        device.values.put(Engine.GAME_MODE + GAME, "custom");
        profile(Rules.EXTREME);
        profile(Rules.ECONOMY);
        assertEquals("battery", mode());
        profile(Rules.BALANCED);
        assertEquals("custom", mode());
        assertEquals("ignore", app());
        engine.restoreAll(false);
        assertEquals("allow", app());
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void unreadableValueIsNeverChanged() {
        device.unreadable = true;
        profile(Rules.EXTREME);
        assertEquals(0, device.writes);
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void brokenStorageBlocksWrites() {
        store.broken = true;
        profile(Rules.EXTREME);
        assertEquals(0, device.writes);
    }

    @Test
    public void ignoredWriteIsNotRecordedAsApplied() {
        device.ignoreWrites = true;
        List<Engine.Result> results = engine.apply(Rules.changes(Rules.BALANCED, null, Arrays.asList(APP), true, false, false));
        assertEquals(Engine.Outcome.SKIPPED, results.get(0).outcome); // faixa: o sistema nao mudou
        assertEquals(Engine.Outcome.FAILED, results.get(1).outcome);
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void externalChangeIsNotOverwrittenUnlessForced() {
        profile(Rules.BALANCED);
        device.values.put(Engine.BACKGROUND + APP, "deny");
        assertEquals(Engine.Outcome.CONFLICT, engine.restore(APP_KEY, false).outcome);
        assertEquals("deny", app());
        assertEquals(Engine.Outcome.RESTORED, engine.restore(APP_KEY, true).outcome);
        assertEquals("allow", app());
    }

    @Test
    public void unsupportedModeUndoesThePreviousProfile() {
        profile(Rules.ECONOMY);
        device.noPerformance = true;
        profile(Rules.EXTREME);
        assertEquals("standard", mode());
    }

    @Test
    public void journalSurvivesANewEngine() {
        profile(Rules.EXTREME);
        new Engine(device, store).restoreAll(false);
        assertEquals("standard", mode());
        assertEquals("allow", app());
    }

    @Test
    public void userValueEqualToTargetIsLeftAlone() {
        device.values.put(Engine.BACKGROUND + APP, "ignore");
        profile(Rules.BALANCED);
        engine.restoreAll(false);
        assertEquals("ignore", app());
    }

    @Test
    public void discardForgetsWithoutWriting() {
        profile(Rules.BALANCED);
        int writes = device.writes;
        engine.discard(APP_KEY);
        engine.discard(Engine.BUCKET + "|" + APP);
        engine.discard(Engine.WAKE_LOCK + "|" + APP);
        engine.discard(Engine.RUN_IN_BACKGROUND + "|" + APP);
        assertEquals(writes, device.writes);
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void profilesAreDifferentAndRespectHeatAndConsent() {
        assertEquals(4, Rules.changes(Rules.ECONOMY, GAME, Arrays.asList(APP), true, false, false).size());
        assertEquals(2, Rules.changes(Rules.BALANCED, GAME, Arrays.asList(APP), true, false, false).size());
        assertEquals(5, Rules.changes(Rules.EXTREME, GAME, Arrays.asList(APP), true, false, false).size());
        assertEquals(4, Rules.changes(Rules.EXTREME, GAME, Arrays.asList(APP), true, false, true).size());
        assertEquals(4, Rules.changes(Rules.EXTREME, GAME, Arrays.asList(APP), false, false, false).size());
    }

    @Test
    public void bucketMovedByAndroidIsNotOverwritten() {
        profile(Rules.ECONOMY);
        device.values.put(Engine.BUCKET + APP, "10");
        engine.restoreAll(false);
        assertEquals("10", device.values.get(Engine.BUCKET + APP));
        assertTrue(engine.active().isEmpty());
    }

    @Test
    public void memoryActionsDifferByProfile() {
        assertTrue(!Rules.freesMemory(Rules.ECONOMY));
        assertTrue(Rules.freesMemory(Rules.BALANCED));
        assertTrue(Rules.freesAgain(Rules.EXTREME, 400, false, false, 300));
        assertTrue(!Rules.freesAgain(Rules.EXTREME, 400, false, true, 300));
        assertTrue(!Rules.freesAgain(Rules.EXTREME, 400, false, false, 60));
        assertTrue(!Rules.freesAgain(Rules.BALANCED, 400, false, false, 300));
    }

    @Test
    public void bucketIsNeverLoosened() {
        device.values.put(Engine.BUCKET + APP, "40");
        profile(Rules.BALANCED);
        assertEquals("40", device.values.get(Engine.BUCKET + APP));
    }

    @Test
    public void doNotDisturbOfTheUserIsKept() {
        device.values.put(Engine.DND + "sistema", "2");
        engine.apply(Rules.changes(Rules.BALANCED, GAME, Arrays.asList(APP), false, true, false));
        assertEquals("2", device.values.get(Engine.DND + "sistema"));
        device.values.put(Engine.DND + "sistema", "0");
        engine.apply(Rules.changes(Rules.BALANCED, GAME, Arrays.asList(APP), false, true, false));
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
        assertNull(Rules.parseCurrentMode("Game mode not supported"));
    }
}
