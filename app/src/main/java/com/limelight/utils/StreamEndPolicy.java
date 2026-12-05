package com.limelight.utils;

import java.util.Locale;

/**
 * Whether the app running on the host is quit when a stream ends.
 *
 * <p>« Quitter la session » always quits it. Otherwise « Quitter l'appli sur le PC distant à la
 * fin » decides, as on the desktop (Session's DeferredSessionCleanupTask: {@code quitAppAfter}
 * and not an unexpected termination): a stream that ended on an error leaves the game running,
 * so the user can come back to it. Never for a benchmark run (the desktop's runner turns it off)
 * nor for the reconnection that follows a change of the host's display mode (Game.restartStream),
 * which must find the session still there.
 *
 * <p>Never for the Bureau either (user, 2026-12-05: « Déconnecter » on the Bureau quit the session):
 * the setting closes a game (« Ferme le jeu quand tu arrêtes le stream »), and the Bureau is none.
 * Quitting it only tore the session down on the PC, its virtual display with it. Same rule on the
 * desktop (Session::isDesktopApp).
 */
public final class StreamEndPolicy {
    private StreamEndPolicy() {}

    public static boolean quitHostApp(boolean askedToQuit, boolean quitAppAfter, boolean unexpectedTermination,
                                      boolean benchmarkRun, boolean reconnecting, boolean desktopApp) {
        if (askedToQuit) {
            return true;
        }
        return quitAppAfter && !desktopApp && !unexpectedTermination && !benchmarkRun && !reconnecting;
    }

    /** The host's Bureau, by its name: the rule of HomeModel.kindOf (and AppModel::kindOf on the desktop) */
    public static boolean isDesktopApp(String appName) {
        if (appName == null) {
            return false;
        }
        String name = appName.toLowerCase(Locale.ROOT);
        return !name.contains("playnite") && (name.startsWith("desktop") || name.startsWith("bureau"));
    }
}
