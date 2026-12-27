package com.g34.optimizer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SessionTest {
    private static final String GAME = "com.roblox.client";

    /** Partida de 10 min com FPS dado. */
    private static Session match(int minutes, boolean optimized, int fps, int slow) {
        long start = 1_000_000;
        Session s = Session.begin(GAME, start, 900, 35f, 0);
        for (int t = 15; t <= minutes * 60; t += 15) s.sample(start + t * 1000L, 800, 38f, 1);
        s.condition(optimized ? Rules.BALANCED : Rules.NONE, optimized, optimized ? "a" : "");
        s.setFrames(new long[]{fps * 100L, 100_000, slow * (long) fps, 0});
        return s;
    }

    @Test
    public void conclusionOnlyCountsWhatWasConfirmed() {
        Session s = match(10, false, 55, 3);
        s.thermalWorst = 1;
        assertEquals("NENHUMA OTIMIZAÇÃO APLICADA", s.conclusion());
        s.applied.add("segundo_plano a.b ignore: conferido");
        assertEquals("OTIMIZAÇÕES APLICADAS E VERIFICADAS", s.conclusion());
        s.events.add("x faixa_de_espera a.b SKIPPED: faixa original ja mais restrita (45)");
        assertEquals("OTIMIZAÇÕES APLICADAS E VERIFICADAS", s.conclusion());
        s.events.add("x modo_de_jogo g.h SKIPPED: o jogo nao oferece o modo performance");
        assertEquals("OTIMIZAÇÕES PARCIALMENTE APLICADAS", s.conclusion());
        s.thermalWorst = 3;
        assertEquals("PROTEÇÃO TÉRMICA ATIVADA", s.conclusion());
        assertEquals("DADOS INSUFICIENTES", Session.begin(GAME, 1, 900, 30f, 0).conclusion());
    }

    @Test
    public void survivesStorageAndMarksGaps() {
        Session s = match(10, true, 55, 3);
        s.sample(s.lastSample + 120_000, 700, 40f, 3);
        Session copy = Session.decode(s.encode());
        assertEquals(1, copy.gaps);
        assertEquals(3, copy.thermalWorst);
        assertEquals(s.report(), copy.report());
        assertTrue(copy.report().contains("CONCLUSÃO: "));
        copy.condition(Rules.BALANCED, true, "a;b");
        assertTrue(copy.mixed);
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
