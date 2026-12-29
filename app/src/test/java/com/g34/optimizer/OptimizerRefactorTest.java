package com.g34.optimizer;

import org.junit.Test;
import static org.junit.Assert.*;

public class OptimizerRefactorTest {
    @Test public void parsesAppOpsGetOutput() {
        assertEquals("allow", Rules.parseBackground("RUN_ANY_IN_BACKGROUND: allow"));
        assertEquals("ignore", Rules.parseBackground("RUN_ANY_IN_BACKGROUND: ignore"));
        assertNull(Rules.parseBackground("Uid mode: ignore"));
    }

    @Test public void skipsRobloxWhenOemScalingExists() {
        String configs = "com.roblox.client interventions: [Name:com.roblox.client Modes: "
                + "{1=[Game Mode:1,Scaling:0.8,Use Angle:false,Fps:60], "
                + "2=[Game Mode:2,Scaling:0.9,Use Angle:false,Fps:120]}]";
        assertTrue(Rules.gameModeSkipReason(configs).contains("resolução reduzida"));
    }

    @Test public void powerHalExitCodeTwoIsUnsupportedAndNotRetried() {
        CommandResult result = new CommandResult(2, "", "estado do modo fixo nao exposto pelo Power HAL");
        assertTrue(ThermalGuard.powerHalStatus(result).startsWith("NAO_SUPORTADO"));
        assertFalse(result.succeeded());
    }

    @Test public void commandResultReadsSeparateStreams() throws Exception {
        CommandResult result = CommandResult.fromWire(
                "{\"exitCode\":0,\"stdout\":\"RUN_ANY_IN_BACKGROUND: allow\",\"stderr\":\"\"}");
        assertEquals(0, result.exitCode);
        assertEquals("RUN_ANY_IN_BACKGROUND: allow", result.stdout);
        assertTrue(result.stderr.isEmpty());
    }

    @Test public void cloudProfileDoesNotUseLocalGameMode() {
        assertTrue(ProfileRouter.isCloud("com.opencloudgaming.opennow"));
        assertFalse(ProfileRouter.isCloud("com.roblox.client"));
    }
}
