package com.limelight.v2;

import java.util.ArrayList;
import java.util.List;

/**
 * Rules of the in-game menu that are not views (LavArtemis Dev): which tiles it shows and in what
 * order, what « Plus » lists, and when the « Menu » pill shows. The layout is the user's (workshop of
 * 2026-11-26, docs/superpowers/verif-2026-11-25/decisions-design.md « Menu en jeu »): the entries both
 * clients have, in the PC's order and with its labels. Pure logic, tested by StreamMenuTest; GameMenu
 * and Game apply it.
 */
public final class StreamMenu {
    private StreamMenu() {}

    /** The tiles, in the order shown (the PC's, without its « Libérer la souris et le clavier ») */
    public enum Tile {
        RESUME,
        DISCONNECT,
        /** Quitter {jeu}: only a game launched inside Playnite (closes the game, the stream goes back to Playnite) */
        QUIT_GAME,
        QUIT_SESSION,
        /** Passer en trackpad / multitouch: not on an external display (Trackpad is imposed there) */
        TOUCH_MODE,
        /** Ouvrir le clavier: the full virtual keyboard (user, 2026-11-28: not Android's keyboard) */
        KEYBOARD,
        /** Bouton vocal · Affiché / Masqué (user, 2026-11-28: a tile, no longer in « Plus ») */
        VOICE,
        /** Micro · Activé / Coupé, greyed « Micro non envoyé » when the microphone is not sent */
        MIC,
        STATS,
        MORE
    }

    /**
     * @param playniteGame a game runs inside Playnite: no Quitter {jeu} for the Bureau or Playnite
     *                     Fullscreen, where it would only repeat « Quitter la session »
     * @param touchSwitch  the touch mode can be switched (not on an external display)
     * @param micEnabled   « Envoyer mon micro au PC hôte » is on: without it, no Micro tile and no Bouton vocal
     *                     tile (the dictation listens to the micro sent; user, 2026-11-28)
     */
    public static List<Tile> tiles(boolean playniteGame, boolean touchSwitch, boolean micEnabled) {
        List<Tile> out = new ArrayList<>();
        out.add(Tile.RESUME);
        out.add(Tile.DISCONNECT);
        if (playniteGame) {
            out.add(Tile.QUIT_GAME);
        }
        out.add(Tile.QUIT_SESSION);
        if (touchSwitch) {
            out.add(Tile.TOUCH_MODE);
        }
        out.add(Tile.KEYBOARD);
        if (micEnabled) {
            out.add(Tile.VOICE);
            out.add(Tile.MIC);
        }
        out.add(Tile.STATS);
        out.add(Tile.MORE);
        return out;
    }

    /**
     * The entries of « Plus »: the common ones first (the PC's order), then what only Android has. Taken out
     * by the user on 2026-11-28: Afficher le bouton vocal (a tile now), Pivoter l’écran, le mode
     * Zoom/Panoramique, Basculer le contrôleur à l’écran, Basculer les touches spéciales, Basculer le clavier
     * virtuel complet (the « Ouvrir le clavier » tile opens it: one entry only).
     */
    public enum More {
        CLIPBOARD,
        SERVER_COMMANDS,
        /** Déplacer le bouton vocal: always (it shows the button first when it is hidden) */
        VOICE_MOVE,
        /** Changer la sensibilité tactile */
        TOUCH_SENSITIVITY,
        /** Afficher / Masquer la pastille « Menu »; the gamepad's own entries follow it */
        MENU_PILL
    }

    public static List<More> more() {
        List<More> out = new ArrayList<>();
        out.add(More.CLIPBOARD);
        out.add(More.SERVER_COMMANDS);
        out.add(More.VOICE_MOVE);
        out.add(More.TOUCH_SENSITIVITY);
        out.add(More.MENU_PILL);
        return out;
    }

    /**
     * Label of an entry of « Plus » with its value (prototype: « {label} · {value} »): « Micro · Coupé »
     */
    public static String withValue(String label, String value) {
        return value == null || value.isEmpty() ? label : label + " · " + value;
    }

    /**
     * The « Menu » pill over the stream (prototype: shown when the menu is closed and the input is
     * not the gamepad, which opens the menu with Start): the user did not hide it, no overlay hides
     * it (picture in picture), and the last input was not a gamepad.
     */
    public static boolean pillVisible(boolean userShown, boolean hidingOverlays, V2Input.Kind lastInput) {
        return userShown && !hidingOverlays && lastInput != V2Input.Kind.PAD;
    }

    /** Where the statistics sit (prototype statsTop): under the pill when it shows, else at the top */
    public static int statsTopPx(boolean pillShown) {
        return pillShown ? 68 : 16;
    }
}
