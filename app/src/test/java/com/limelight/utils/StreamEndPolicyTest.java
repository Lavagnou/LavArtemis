package com.limelight.utils;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** « Quitter l'appli sur le PC distant à la fin »: the desktop's rule (Session, quitAppAfter) */
public class StreamEndPolicyTest {
    @Test
    public void quitSessionAlwaysQuits() {
        assertTrue(StreamEndPolicy.quitHostApp(true, false, false, false, false, false));
        assertTrue(StreamEndPolicy.quitHostApp(true, false, true, true, true, false));
        // « Quitter la session » quits the Bureau too: the user asked for it
        assertTrue(StreamEndPolicy.quitHostApp(true, false, false, false, false, true));
    }

    @Test
    public void settingOffLeavesTheGameRunning() {
        assertFalse(StreamEndPolicy.quitHostApp(false, false, false, false, false, false));
    }

    @Test
    public void settingOnQuitsAfterANormalEnd() {
        assertTrue(StreamEndPolicy.quitHostApp(false, true, false, false, false, false));
    }

    @Test
    public void anErrorLeavesTheGameRunning() {
        assertFalse(StreamEndPolicy.quitHostApp(false, true, true, false, false, false));
    }

    @Test
    public void neitherBenchmarkNorReconnection() {
        assertFalse(StreamEndPolicy.quitHostApp(false, true, false, true, false, false));
        assertFalse(StreamEndPolicy.quitHostApp(false, true, false, false, true, false));
    }

    /** User, 2026-12-05: « Déconnecter » on the Bureau quit the session, the setting being on */
    @Test
    public void theSettingNeverQuitsTheBureau() {
        assertFalse(StreamEndPolicy.quitHostApp(false, true, false, false, false, true));
    }

    @Test
    public void theBureauByItsName() {
        assertTrue(StreamEndPolicy.isDesktopApp("Desktop"));
        assertTrue(StreamEndPolicy.isDesktopApp("Bureau"));
        assertTrue(StreamEndPolicy.isDesktopApp("desktop (HDR)"));
        assertFalse(StreamEndPolicy.isDesktopApp("Playnite Fullscreen"));
        assertFalse(StreamEndPolicy.isDesktopApp("Red Dead Redemption 2"));
        assertFalse(StreamEndPolicy.isDesktopApp(null));
    }
}
