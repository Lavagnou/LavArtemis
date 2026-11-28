package com.limelight.v2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.R;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.PairingManager;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The library at the gamepad (user, 2026-11-28: « ça remonte en haut tout seul, ça se déplace pas très bien »): a
 * refresh from the PC (every poll) keeps the focused game, and held moves go where they are asked, in every theme.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {33}, shadows = {com.limelight.shadows.ShadowMoonBridge.class, com.limelight.shadows.ShadowGameManager.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LibraryNavigationTest {
    private static final String[] THEMES = {"braise", "affiche", "ludique"};
    private static final int W = 960, H = 540, DENSITY = 2;

    @After
    public void tearDown() {
        V2Input.reset(null);
    }

    private static List<NvApp> apps(int games) {
        List<NvApp> out = new ArrayList<>();
        out.add(new NvApp("Desktop", "d", 1, false));
        NvApp playnite = new NvApp("Playnite", "p", 2, false);
        playnite.setPlayniteHost(true);
        out.add(playnite);
        for (int i = 0; i < games; i++) {
            NvApp g = new NvApp(String.format("Jeu %02d", i), "g" + i, 100 + i, false);
            g.setPlayniteGame(true);
            out.add(g);
        }
        return out;
    }

    private static ComputerDetails pc() {
        ComputerDetails d = new ComputerDetails();
        d.uuid = "uuid-ATLAS";
        d.name = "ATLAS-PC";
        d.state = ComputerDetails.State.ONLINE;
        d.pairState = PairingManager.PairState.PAIRED;
        return d;
    }

    private static final class Lib {
        final LibraryScreen screen;
        final View root;
        final List<NvApp> order;

        Lib(String theme, HomeModel m) {
            RuntimeEnvironment.setQualifiers("fr-w" + W + "dp-h" + H + "dp-land-xhdpi");
            V2Input.reset(V2Input.Kind.PAD);
            // In a real window: the library posts its refocus, and a detached view never runs its posts
            android.app.Activity activity = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup().get();
            Context ctx = new ContextThemeWrapper(activity, R.style.Theme_LavV2);
            screen = new LibraryScreen(ctx, V2Theme.of(theme, true), HomeLayout.forSize(W, H), new LibraryScreen.Actions() {
                @Override public void back() {}
                @Override public void launch(NvApp app) {}
                @Override public void options(NvApp app) {}
            }, null);
            screen.bind(pc(), m, ShotData.NOW);
            root = screen.getView();
            activity.setContentView(root, new ViewGroup.LayoutParams(W * DENSITY, H * DENSITY));
            order = LibraryModel.list(m, LibraryModel.filters(m).get(0));
            layout();
        }

        /** Laid out at the console's size; Robolectric keeps touch mode: the focusable views take the focus anyway */
        void layout() {
            for (int pass = 0; pass < 3; pass++) {
                root.measure(View.MeasureSpec.makeMeasureSpec(W * DENSITY, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(H * DENSITY, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, W * DENSITY, H * DENSITY);
                allowFocus(root);
                ShadowLooper.idleMainLooper();
            }
        }

        String where = "";

        int focused() {
            View f = root.findFocus();
            assertNotNull(where + ": nothing focused", f);
            NvApp g = screen.appFor(f);
            assertNotNull(where + ": the focus left the games: " + f + " « " + (f instanceof android.widget.TextView
                    ? ((android.widget.TextView) f).getText() : "") + " »", g);
            return order.indexOf(g);
        }
    }

    private static void allowFocus(View v) {
        if (v.isFocusable()) {
            v.setFocusableInTouchMode(true);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                allowFocus(g.getChildAt(i));
            }
        }
    }

    @Test
    public void aRefreshFromThePcKeepsTheFocusedGame() {
        List<NvApp> apps = apps(60);
        for (String t : THEMES) {
            HomeModel m = HomeModel.build(apps, 0, "", false, Collections.<Integer>emptySet(), false);
            Lib lib = new Lib(t, m);
            lib.screen.focusIndex(25);
            lib.layout();
            lib.screen.focusIndex(25);
            lib.layout();
            lib.where = t + " before the refresh";
            assertEquals(t + ": before the refresh", 25, lib.focused());
            for (int i = 0; i < 3; i++) {
                // what every poll of the PC does (V2HostActivity.refresh → LibraryActivity.refresh)
                lib.screen.bind(pc(), HomeModel.build(apps, 0, "", false, Collections.<Integer>emptySet(), false), ShotData.NOW);
                lib.layout();
                lib.where = t + " after refresh " + (i + 1);
                assertEquals(t + ": after refresh " + (i + 1), 25, lib.focused());
            }
        }
    }

    @Test
    public void heldDownGoesDownRowByRow() {
        List<NvApp> apps = apps(60);
        for (String t : THEMES) {
            HomeModel m = HomeModel.build(apps, 0, "", false, Collections.<Integer>emptySet(), false);
            Lib lib = new Lib(t, m);
            lib.screen.focusIndex(0);
            lib.layout();
            lib.screen.focusIndex(0);
            lib.layout();
            lib.where = t + " first game";
            int prev = lib.focused();
            int step = -1;
            for (int i = 0; i < 8; i++) {
                assertEquals(t, true, lib.screen.move(lib.root.findFocus(), 0, 1));
                lib.layout();
                lib.where = t + " after Down " + (i + 1) + " from " + prev;
                int now = lib.focused();
                if (step < 0) {
                    step = now - prev;
                    assertEquals(t + ": Down did not move", true, step > 0);
                }
                if (prev + step >= lib.order.size()) {
                    assertEquals(t + ": Down on the last row", prev, now);  // nothing below: it stays
                    break;
                }
                assertEquals(t + ": move " + (i + 1) + " from " + prev, prev + step, now);
                prev = now;
            }
        }
    }
}
