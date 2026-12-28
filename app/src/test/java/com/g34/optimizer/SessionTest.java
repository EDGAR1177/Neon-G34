package com.g34.optimizer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SessionTest {
    private static final String GAME = "com.roblox.client";

    private static Session match(int minutes, int fps, int slow) {
        long start = 1_000_000;
        Session s = Session.begin(GAME, start, 900, 35f, 0);
        for (int t = 15; t <= minutes * 60; t += 15) s.sample(start + t * 1000L, 800, 38f, 1);
        s.setFrames(new long[]{fps * 100L, 100_000, slow * (long) fps, 0});
        return s;
    }

    private static String op(String kind, String state) {
        return Ops.line(kind, state, "item");
    }

    @Test
    public void readsLegacySessionsWithoutThermalHeadroomFields() {
        String legacy = "g=" + GAME + "\nn=old\nw=1000000,1000000,1000000,false,false,900,900,900,900,"
                + "35.0,35.0,35.0,0,0,1,0,0,0,0,0,0,-1,-1";
        Session copy = Session.decode(legacy);
        assertTrue(copy != null);
        assertTrue(Float.isNaN(copy.headroomStart));
        assertTrue(Float.isNaN(copy.headroomEnd));
    }

    @Test
    public void storesThermalHeadroomAcrossSessionEncoding() {
        Session s = Session.begin(GAME, 1_000_000, 900, 35f, 0, 0.35f);
        s.sample(1_015_000, 850, 37f, 1, 0.55f);
        s.sample(1_030_000, 800, 38f, 2, 0.25f);
        Session copy = Session.decode(s.encode());
        assertEquals(0.35f, copy.headroomStart, 0.001f);
        assertEquals(0.25f, copy.headroomEnd, 0.001f);
        assertEquals(0.55f, copy.headroomMax, 0.001f);
        assertTrue(copy.report(Collections.emptyList()).contains("Folga térmica prevista (10 s)"));
    }

    @Test
    public void conclusionOnlyCountsWhatWasConfirmed() {
        Session s = match(10, 55, 3);
        List<String> ops = new ArrayList<>();
        assertEquals("NENHUMA RESTRIÇÃO DE SEGUNDO PLANO APLICADA", s.conclusion(ops));
        ops.add(op(Ops.NOTHING, Ops.CONFIRMED));
        assertEquals("NENHUMA RESTRIÇÃO DE SEGUNDO PLANO APLICADA", s.conclusion(ops));
        ops.add(op(Ops.APPLY, Ops.CONFIRMED));
        ops.add(op(Ops.CHECK, Ops.CONFIRMED));
        assertEquals("RESTRIÇÃO DE SEGUNDO PLANO APLICADA E VERIFICADA; BENEFÍCIO NO JOGO NÃO COMPROVADO", s.conclusion(ops));
        for (String state : new String[]{Ops.FAILED, Ops.PENDING, Ops.UNSUPPORTED}) {
            List<String> partial = new ArrayList<>(ops);
            partial.add(op(Ops.APPLY, state));
            assertEquals("RESTRIÇÕES DE SEGUNDO PLANO PARCIALMENTE APLICADAS", s.conclusion(partial));
        }
        assertEquals("DADOS INSUFICIENTES", Session.begin(GAME, 1, 900, 30f, 0).conclusion(ops));
    }

    @Test
    public void survivesStorageAndMarksGaps() {
        Session s = match(10, 55, 3);
        s.addSensors(Collections.singletonMap("skin", 39.5f));
        s.addSensors(Collections.singletonMap("skin", 37f));
        s.addAppProcesses(40);
        s.addAppProcesses(33);
        s.sample(s.lastSample + 120_000, 700, 40f, 3);
        Session copy = Session.decode(s.encode());
        assertEquals(1, copy.gaps);
        assertEquals(3, copy.thermalWorst);
        List<String> ops = Arrays.asList(op(Ops.APPLY, Ops.CONFIRMED), op(Ops.RESTORE, Ops.CONFIRMED));
        assertEquals(s.report(ops), copy.report(ops));
        assertTrue(copy.report(ops).contains("skin: 39.5 C"));
        assertTrue(copy.report(ops).contains("Confirmadas: 1"));
        assertTrue(copy.report(ops).contains("primeira leitura 40, última 33"));
        assertNull(Session.decode("g=a.b\nm=formato antigo"));
    }

    /** Saida real do "dumpsys SurfaceFlinger --timestats" no Android 15. O Android informou 19.058 FPS. */
    @Test
    public void readsRealAndroid15Output() throws Exception {
        String dump = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/test/resources/timestats_android15.txt")), "UTF-8");
        long[] r = FrameStats.parse(FrameStats.filter(dump, "com.g34.optimizer"));
        assertTrue(Math.abs(1000.0 * r[0] / r[1] - 19.058) < 1.0);
    }

    @Test
    public void sumsTheSameLayerSplitInBlocks() {
        String block = "layerName = SurfaceView[" + GAME + "]#%d\npresent2present histogram is as below:\n40ms=10\n";
        long[] r = FrameStats.parse(FrameStats.filter(String.format(block, 1) + String.format(block, 2), GAME));
        assertEquals(20, r[0]);
        assertEquals(800, r[1]);
    }

    @Test
    public void readsOnlyTheGameLayerHistogram() {
        String dump = "layerName = StatusBar#1\ntotalFrames = 5\npresent2present histogram is as below:\n16ms=5000\n"
                + "layerName = SurfaceView[" + GAME + "/x](BLAST)#2\npost2present histogram is as below:\n5ms=9\n"
                + "present2present histogram is as below:\n16ms=90 33ms=8 150ms=2 1000ms=4\naverage = 20ms\n";
        long[] r = FrameStats.parse(FrameStats.filter(dump, GAME));
        assertEquals(100, r[0]);
        assertEquals(90 * 16 + 8 * 33 + 2 * 150 + 49, r[1]);
        assertEquals(10, r[2]);
        assertEquals(2, r[3]);
        assertEquals(null, FrameStats.parse("formato desconhecido"));
    }
}
