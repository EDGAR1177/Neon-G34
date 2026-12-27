package com.g34.optimizer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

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

    private static String verdict(Session... sessions) {
        List<Session> list = new ArrayList<>();
        for (Session s : sessions) list.add(s);
        return Session.compare(list).split("\n")[0];
    }

    @Test
    public void verdictNeedsTwoSimilarMatchesOfEachKind() {
        assertEquals("DADOS INSUFICIENTES", verdict(match(10, true, 58, 1), match(10, false, 45, 9)));
        assertEquals("DADOS INSUFICIENTES", verdict(match(10, true, 58, 1), match(10, true, 57, 1),
                match(30, false, 45, 9), match(30, false, 44, 9)));
    }

    @Test
    public void verdictFollowsMeasuredFrames() {
        assertEquals("MELHORA DETECTADA", verdict(match(10, false, 45, 9), match(10, false, 46, 9),
                match(10, true, 58, 2), match(10, true, 57, 2)));
        assertEquals("PIORA DETECTADA", verdict(match(10, false, 58, 2), match(10, false, 57, 2),
                match(10, true, 45, 9), match(10, true, 46, 9)));
        assertEquals("SEM DIFERENÇA SIGNIFICATIVA", verdict(match(10, false, 50, 5), match(10, false, 59, 5),
                match(10, true, 55, 5), match(10, true, 58, 5)));
    }

    @Test
    public void survivesStorageAndMarksGaps() {
        Session s = match(10, true, 55, 3);
        s.sample(s.lastSample + 120_000, 700, 40f, 3);
        Session copy = Session.decode(s.encode());
        assertEquals(1, copy.gaps);
        assertEquals(3, copy.thermalWorst);
        assertEquals(s.report(), copy.report());
        copy.condition(Rules.BALANCED, true, "a;b");
        assertTrue(copy.mixed);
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
