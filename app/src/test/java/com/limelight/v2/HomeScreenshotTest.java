package com.limelight.v2;

import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.ContextThemeWrapper;
import android.view.View;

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

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders the v2 home (and the library) from fake data at the validated densities (phone
 * 915x412 dp, console 960x540 dp), in several themes, with and without a running session, and
 * writes PNGs to app/build/v2-shots (or $V2_SHOTS_DIR) to be looked at before a delivery.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {33}, shadows = {com.limelight.shadows.ShadowMoonBridge.class, com.limelight.shadows.ShadowGameManager.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeScreenshotTest {
    /** Games, hours and covers: made up, or the prototype's own with $V2_SHOT_COVERS (ShotData) */
    private static final ShotData DATA = ShotData.get();
    private static final String[] GAMES = DATA.games.toArray(new String[0]);

    @After
    public void tearDown() {
        V2Input.reset(null);
    }

    private static List<NvApp> apps() {
        return DATA.apps();
    }

    private static ComputerDetails pc(String name, boolean online) {
        ComputerDetails d = new ComputerDetails();
        d.uuid = "uuid-" + name;
        d.name = name;
        d.state = online ? ComputerDetails.State.ONLINE : ComputerDetails.State.OFFLINE;
        d.pairState = PairingManager.PairState.PAIRED;
        d.macAddress = "00:11:22:33:44:55";
        return d;
    }

    private static CoverSource covers(List<NvApp> apps) {
        return DATA.covers(apps);
    }

    private static File outDir() {
        String env = System.getenv("V2_SHOTS_DIR");
        File dir = env != null && !env.isEmpty() ? new File(env) : new File("build/v2-shots");
        dir.mkdirs();
        return dir;
    }

    private static Bitmap draw(View view, int widthPx, int heightPx) {
        view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, widthPx, heightPx);
        ShadowLooper.idleMainLooper();
        // Second pass: RecyclerView children and posted span changes
        view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, widthPx, heightPx);
        Bitmap bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bmp));
        return bmp;
    }

    private static void save(Bitmap bmp, String name) throws Exception {
        File f = new File(outDir(), name + ".png");
        try (FileOutputStream out = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        // Not blank: the page has more than one colour
        int first = bmp.getPixel(0, 0);
        boolean varied = false;
        for (int y = 0; y < bmp.getHeight() && !varied; y += 7) {
            for (int x = 0; x < bmp.getWidth(); x += 7) {
                if (bmp.getPixel(x, y) != first) {
                    varied = true;
                    break;
                }
            }
        }
        assertTrue(name + " is blank", varied);
    }

    private enum Scene { IDLE, PLAYNITE_GAME, DESKTOP }

    private void home(String file, String themeId, boolean dark, int wDp, int hDp, Scene scene, V2Input.Kind input) throws Exception {
        RuntimeEnvironment.setQualifiers("w" + wDp + "dp-h" + hDp + "dp-" + (wDp > hDp ? "land" : "port") + (wDp >= 1100 ? "-mdpi" : "-xhdpi"));
        V2Input.reset(input);
        Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
        V2Theme theme = V2Theme.of(themeId, dark);
        List<NvApp> apps = apps();
        CoverSource covers = covers(apps);

        HomeScreen.State s = new HomeScreen.State();
        ComputerDetails atlas = pc("ATLAS-PC", true);
        s.hosts = Arrays.asList(atlas, pc("SALON-HTPC", true), pc("PORTABLE", false));
        s.updateAvailable = true;
        s.hostIndex = 0;
        int running = scene == Scene.PLAYNITE_GAME ? 2 : (scene == Scene.DESKTOP ? 1 : 0);
        String game = scene == Scene.PLAYNITE_GAME ? GAMES[0] : "";
        s.model = HomeModel.build(apps, running, game, scene == Scene.PLAYNITE_GAME, DATA.hidden(apps), false);
        s.sessionMinutes = running != 0 ? 42 : -1;

        HomeScreen screen = new HomeScreen(ctx, theme, HomeLayout.forSize(wDp, hDp), new NoActions(), covers);
        screen.bind(s);
        int density = wDp >= 1100 ? 1 : 2;
        View root = screen.getView();
        Bitmap bmp = draw(root, wDp * density, hDp * density);
        if (input != V2Input.Kind.TOUCH) {
            // Gamepad: the focus starts on Reprendre (or the first card) and its ring shows
            screen.requestInitialFocus();
            bmp = draw(root, wDp * density, hDp * density);
        }
        save(bmp, file);
    }

    private static final String[] THEMES = {"braise", "affiche", "ludique"};

    /**
     * Touch, then the gamepad (the first key): the cards stay where they are (user, 2026-11-28: on an AYN
     * Odin 2 Portal they moved down when the gamepad took over). A phone-sized console and the console size.
     */
    @Test
    public void switchingToTheGamepadKeepsTheCardsInPlace() throws Exception {
        java.util.List<String> moved = new java.util.ArrayList<>();
        for (int[] size : new int[][]{{731, 411}, {915, 412}, {960, 540}}) {
            for (String t : THEMES) {
                RuntimeEnvironment.setQualifiers("w" + size[0] + "dp-h" + size[1] + "dp-land-xhdpi");
                V2Input.reset(V2Input.Kind.TOUCH);
                Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                List<NvApp> apps = apps();
                HomeScreen.State s = new HomeScreen.State();
                s.hosts = Arrays.asList(pc("ATLAS-PC", true), pc("SALON-HTPC", true));
                s.hostIndex = 0;
                s.model = HomeModel.build(apps, 2, GAMES[0], true, DATA.hidden(apps), false);
                s.sessionMinutes = 42;
                HomeScreen screen = new HomeScreen(ctx, V2Theme.of(t, true), HomeLayout.forSize(size[0], size[1]), new NoActions(), covers(apps));
                screen.bind(s);
                View root = screen.getView();
                int w = size[0] * 2, h = size[1] * 2;
                draw(root, w, h);
                View card = cardOf(screen);
                int before = yIn(card, root);
                V2Input.reset(V2Input.Kind.PAD);
                screen.refreshInput();
                draw(root, w, h);
                screen.requestInitialFocus();
                draw(root, w, h);
                int after = yIn(card, root);
                if (Math.abs(after - before) > 1) {
                    moved.add(t + " " + size[0] + "x" + size[1] + ": " + before + " -> " + after);
                }
            }
        }
        assertTrue("the cards moved when the gamepad took over: " + moved, moved.isEmpty());
    }

    /** The first app card of the home (the row after the header and the Scène) */
    private static View cardOf(HomeScreen screen) {
        for (List<View> row : screen.focusRows()) {
            for (View v : row) {
                if (v instanceof HomeParts.AppCard) {
                    return v;
                }
            }
        }
        throw new AssertionError("no card");
    }

    /** Top of a view in its root, scrolls and translations included */
    private static int yIn(View v, View root) {
        float y = 0;
        for (View c = v; c != root && c != null; c = c.getParent() instanceof View ? (View) c.getParent() : null) {
            y += c.getTop() + c.getTranslationY();
            if (c.getParent() instanceof View) {
                y -= ((View) c.getParent()).getScrollY();
            }
        }
        return Math.round(y);
    }

    /** Prototype stage (1280 x 720 dp, V8-05 / V8-06), every theme, light and dark, touch and gamepad */
    @Test
    public void prototypeSize() throws Exception {
        sizes("proto", 1280, 720);
    }

    /** Densite-Tablette (1280 x 800 dp) */
    @Test
    public void tablet() throws Exception {
        sizes("tablet", 1280, 800);
    }

    /** Densite-Telephone (915 x 412 dp) */
    @Test
    public void phone() throws Exception {
        sizes("phone", 915, 412);
    }

    /** Densite-Console (960 x 540 dp) */
    @Test
    public void console() throws Exception {
        sizes("console", 960, 540);
    }

    private void sizes(String prefix, int w, int h) throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                String mode = dark ? "sombre" : "clair";
                home(prefix + "-" + t + "-" + mode + "-tactile", t, dark, w, h, Scene.PLAYNITE_GAME, V2Input.Kind.TOUCH);
                home(prefix + "-" + t + "-" + mode + "-manette", t, dark, w, h, Scene.PLAYNITE_GAME, V2Input.Kind.PAD);
            }
            home(prefix + "-" + t + "-idle-manette", t, !"affiche".equals(t) && !"ludique".equals(t), w, h, Scene.IDLE, V2Input.Kind.PAD);
        }
    }

    /** The options of a game while another one runs inside Playnite (prototype: home, pad, Y on the 2nd cover) */
    @Test
    public void optionsDialog() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                V2Input.reset(V2Input.Kind.PAD);
                Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                V2Theme theme = V2Theme.of(t, dark);
                List<NvApp> apps = apps();
                CoverSource covers = covers(apps);
                HomeScreen.State s = new HomeScreen.State();
                s.hosts = Arrays.asList(pc("ATLAS-PC", true), pc("SALON-HTPC", true), pc("PORTABLE", false));
                s.updateAvailable = true;
                s.model = HomeModel.build(apps, 2, GAMES[0], true, DATA.hidden(apps), false);
                s.sessionMinutes = 42;
                HomeLayout l = HomeLayout.forSize(1280, 720);
                HomeScreen screen = new HomeScreen(ctx, theme, l, new NoActions(), covers);
                screen.bind(s);
                screen.setDialogOpen(true);
                Bitmap bmp = draw(screen.getView(), 1280, 720);

                NvApp game = apps.get(4);
                V2Sheet.Spec spec = new V2Sheet.Spec();
                spec.kind = ctx.getString(R.string.v2_kind_game);
                spec.where = "ATLAS-PC";
                spec.title = game.getAppName();
                spec.hasCover = true;
                spec.cover = covers.peek(game);
                spec.warn = true;
                spec.note = ctx.getString(R.string.v2_note_inside, GAMES[0], game.getAppName());
                spec.option(ctx.getString(R.string.v2_close_and_play_inside, GAMES[0]), true, true, null);
                spec.option(ctx.getString(R.string.v2_show_details), false, false, null);
                spec.option(ctx.getString(R.string.v2_hide), false, false, null);
                spec.option(ctx.getString(R.string.v2_cancel), false, false, null);
                View sheet = V2Sheet.build(ctx, theme, l, spec, null);
                draw(sheet, 1280, 720);
                View first = firstFocusable(sheet);
                if (first != null) {
                    first.requestFocus();
                }
                Bitmap over = draw(sheet, 1280, 720);
                new Canvas(bmp).drawBitmap(over, 0, 0, null);
                save(bmp, "options-" + t + "-" + (dark ? "sombre" : "clair") + "-manette");
            }
        }
    }

    /**
     * The tiles of the in-game menu as GameMenu builds them (StreamMenu.tiles + V2GameMenu.tile): a game
     * inside Playnite (Quitter {jeu}, micro sent and muted) or the Bureau (no Quitter tile, micro not sent)
     */
    static List<V2GameMenu.Tile> menuTiles(Context ctx, boolean playnite, String title) {
        V2GameMenu.State st = new V2GameMenu.State();
        st.title = title;
        st.playniteGame = playnite;
        st.toTrackpad = true;
        st.micSent = playnite;
        st.micMuted = true;
        st.hudShown = false;
        List<V2GameMenu.Tile> tiles = new java.util.ArrayList<>();
        for (StreamMenu.Tile k : StreamMenu.tiles(playnite, true, true)) {
            tiles.add(V2GameMenu.tile(ctx, k, st, null));
        }
        return tiles;
    }

    /**
     * The in-game tile menu over a stream (menu workshop of 2026-11-26), focus on the 3rd tile: a game
     * inside Playnite (-playnite) and the Bureau (-bureau), in the three themes, light and dark
     */
    @Test
    public void gameMenu() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                for (boolean playnite : new boolean[]{true, false}) {
                    RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                    V2Input.reset(V2Input.Kind.PAD);
                    Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                    V2Theme theme = V2Theme.of(t, dark);
                    List<NvApp> apps = apps();
                    CoverSource covers = covers(apps);
                    Bitmap bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(bmp);
                    if (playnite) {
                        // The stream: the running game's background (prototype), else a cover
                        Bitmap stream = covers.peekBackground(apps.get(3));
                        if (stream == null) {
                            stream = covers.peek(apps.get(4));
                        }
                        if (stream != null) {
                            c.drawBitmap(stream, null, new android.graphics.Rect(0, 0, 1280, 720), new Paint(Paint.FILTER_BITMAP_FLAG));
                        }
                    } else {
                        // The Bureau (workshop): a blue desktop and a taskbar
                        Paint p = new Paint();
                        p.setShader(new android.graphics.LinearGradient(0, 0, 1280, 720, 0xFF1E4E8C, 0xFF081B38, android.graphics.Shader.TileMode.CLAMP));
                        c.drawRect(0, 0, 1280, 720, p);
                        p.setShader(null);
                        p.setColor(0xE0141418);
                        c.drawRect(0, 676, 1280, 720, p);
                    }
                    String title = playnite ? GAMES[0] : ctx.getString(R.string.v2_desktop);
                    String via = ctx.getString(playnite ? R.string.v2_via_inside : R.string.v2_via_desktop);
                    View menu = V2GameMenu.build(ctx, theme, HomeLayout.forSize(1280, 720), title, "ATLAS-PC", via,
                            menuTiles(ctx, playnite, title), null);
                    draw(menu, 1280, 720);
                    View third = nthButton(menu, 2);
                    if (third != null) {
                        third.requestFocus();
                    }
                    c.drawBitmap(draw(menu, 1280, 720), 0, 0, null);
                    save(bmp, "menu-" + t + "-" + (dark ? "sombre" : "clair") + "-" + (playnite ? "playnite" : "bureau") + "-manette");
                }
            }
        }
    }

    /**
     * The sub-dialogs of the in-game menu over it (Plus of the menu workshop, with its icons; V8-64
     * commands, V8-31 no command), focus on the first option at the gamepad. Labels as GameMenu builds them.
     */
    @Test
    public void streamSheets() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                String mode = dark ? "sombre" : "clair";
                RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                V2Input.reset(V2Input.Kind.PAD);
                Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                V2Theme theme = V2Theme.of(t, dark);
                HomeLayout l = HomeLayout.forSize(1280, 720);

                V2Sheet.Spec plus = streamSpec(ctx, R.string.v2_menu_more);
                plus.note = theme.isAffiche() ? GAMES[0] + " — " + ctx.getString(R.string.v2_via_inside).toUpperCase(java.util.Locale.FRENCH)
                        : GAMES[0] + " · " + ctx.getString(R.string.v2_via_inside);
                for (StreamMenu.More m : StreamMenu.more()) {
                    plus.option(plusLabel(ctx, m), V2GameMenu.icon(m), null);
                }
                plus.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetShot(ctx, theme, l, plus, "plus-" + t + "-" + mode + "-manette");

                V2Sheet.Spec cmds = streamSpec(ctx, R.string.v2_menu_server_cmd);
                cmds.note = ctx.getString(R.string.v2_cmds_note);
                cmds.option("Verrouiller la session Windows", false, false, null);
                cmds.option("Redémarrer Playnite", false, false, null);
                cmds.option("Éteindre l’écran du PC", false, false, null);
                cmds.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetShot(ctx, theme, l, cmds, "cmds-" + t + "-" + mode + "-manette");

                V2Sheet.Spec none = streamSpec(ctx, R.string.v2_cmds_none_title);
                none.note = ctx.getString(R.string.v2_cmds_none_note);
                none.option(ctx.getString(R.string.v2_ok), true, false, null);
                sheetShot(ctx, theme, l, none, "nocmds-" + t + "-" + mode + "-manette");
            }
        }
    }

    /** The label GameMenu.showMoreSheet gives an entry of « Plus » (voice button shown, zoom off) */
    private static String plusLabel(Context ctx, StreamMenu.More m) {
        switch (m) {
            case CLIPBOARD: return ctx.getString(R.string.v2_menu_clipboard);
            case SERVER_COMMANDS: return ctx.getString(R.string.v2_menu_server_cmd);
            case VOICE_MOVE: return ctx.getString(R.string.v2_more_voice_move);
            case TOUCH_SENSITIVITY: return ctx.getString(R.string.v2_more_sensitivity);
            case MENU_PILL: return ctx.getString(R.string.v2_more_pill_hide);
            default: return m.name();
        }
    }

    private static V2Sheet.Spec streamSpec(Context ctx, int title) {
        V2Sheet.Spec spec = new V2Sheet.Spec();
        spec.kind = ctx.getString(R.string.v2_menu_kind);
        spec.where = "ATLAS-PC";
        spec.title = ctx.getString(title);
        spec.info = true;
        return spec;
    }

    /** The stream (the running game's background), the tile menu, then the sheet over them */
    private void sheetShot(Context ctx, V2Theme theme, HomeLayout l, V2Sheet.Spec spec, String name) throws Exception {
        List<NvApp> apps = apps();
        CoverSource covers = covers(apps);
        Bitmap bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Bitmap stream = covers.peekBackground(apps.get(3));
        if (stream == null) {
            stream = covers.peek(apps.get(4));
        }
        if (stream != null) {
            c.drawBitmap(stream, null, new android.graphics.Rect(0, 0, 1280, 720), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        List<V2GameMenu.Tile> tiles = menuTiles(ctx, true, GAMES[0]);
        // The menu under the sheet without its own hints (in the app it closes when a sub-dialog opens)
        V2Input.reset(V2Input.Kind.TOUCH);
        View menu = V2GameMenu.build(ctx, theme, l, GAMES[0], "ATLAS-PC", ctx.getString(R.string.v2_via_inside), tiles, null);
        c.drawBitmap(draw(menu, 1280, 720), 0, 0, null);
        V2Input.reset(V2Input.Kind.PAD);
        View sheet = V2Sheet.build(ctx, theme, l, spec, null);
        draw(sheet, 1280, 720);
        View first = firstFocusable(sheet);
        if (first != null) {
            first.setFocusableInTouchMode(true);
            first.requestFocus();
        }
        c.drawBitmap(draw(sheet, 1280, 720), 0, 0, null);
        save(bmp, name);
    }

    private static View nthButton(View root, int n) {
        java.util.List<View> found = new java.util.ArrayList<>();
        collectButtons(root, found);
        return n < found.size() ? found.get(n) : null;
    }

    private static void collectButtons(View v, java.util.List<View> out) {
        if (v.getClass().getSimpleName().equals("Button")) {
            out.add(v);
            return;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectButtons(g.getChildAt(i), out);
            }
        }
    }

    private static View firstFocusable(View v) {
        if (v.isFocusable() && !(v instanceof android.view.ViewGroup && ((android.view.ViewGroup) v).getChildCount() == 0 && false)) {
            if (v.getClass().getSimpleName().equals("Button")) {
                return v;
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstFocusable(g.getChildAt(i));
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    /**
     * The details screen (prototype V8-68): Split Fiction picked while Red Dead Redemption 2 runs
     * inside Playnite (warning note), focus on the launch button at the gamepad. The profile and the
     * bitrate show the prototype's values (Wi-Fi maison, 50 Mbit/s) so the captures line up.
     */
    @Test
    public void details() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                for (V2Input.Kind input : new V2Input.Kind[]{V2Input.Kind.PAD, V2Input.Kind.TOUCH}) {
                    RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                    V2Input.reset(input);
                    Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                    V2Theme theme = V2Theme.of(t, dark);
                    List<NvApp> apps = apps();
                    CoverSource covers = covers(apps);
                    HomeModel m = HomeModel.build(apps, 2, GAMES[0], true, DATA.hidden(apps), false);
                    NvApp split = apps.get(3 + 4);
                    DetailsScreen.State st = DetailsActivity.state(ctx, split, pc("ATLAS-PC", true), m, theme.isAffiche(),
                            new com.limelight.v2.settings.SettingsStore(ctx));
                    st.values[0] = "Wi-Fi maison";
                    st.values[3] = "50 Mbit/s";
                    st.cover = covers.peek(split);
                    st.background = covers.peekBackground(split);
                    st.blurBackground = st.background == null;
                    DetailsScreen screen = new DetailsScreen(ctx, theme, HomeLayout.forSize(1280, 720), new DetailsScreen.Actions() {
                        @Override public void back() {}
                        @Override public void change(int row, int d) {}
                        @Override public void go() {}
                    });
                    screen.bind(st);
                    View root = screen.getView();
                    draw(root, 1280, 720);
                    if (input != V2Input.Kind.TOUCH) {
                        for (List<View> fr : screen.focusRows()) { for (View fv : fr) { fv.setFocusableInTouchMode(true); } }
                        screen.requestInitialFocus();
                        screen.onFocusMoved();
                    }
                    save(draw(root, 1280, 720), "details-" + t + "-" + (dark ? "sombre" : "clair") + "-"
                            + (input == V2Input.Kind.TOUCH ? "tactile" : "manette"));
                }
            }
        }
    }

    @Test
    public void portraitPhone() throws Exception {
        home("portrait-braise-dark-session", "braise", true, 412, 915, Scene.PLAYNITE_GAME, V2Input.Kind.TOUCH);
        // Ludique's session bar takes two rows in portrait (Reprendre / Quitter went off the screen)
        home("portrait-ludique-dark-session", "ludique", true, 412, 915, Scene.PLAYNITE_GAME, V2Input.Kind.PAD);
    }

    @Test
    public void emptyStates() throws Exception {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xhdpi");
        V2Input.reset(V2Input.Kind.TOUCH);
        Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
        HomeScreen none = new HomeScreen(ctx, V2Theme.of("braise", true), HomeLayout.forSize(915, 412), new NoActions(), null);
        none.bind(new HomeScreen.State());
        save(draw(none.getView(), 1830, 824), "phone-braise-dark-no-pc");

        HomeScreen.State off = new HomeScreen.State();
        off.hosts = Arrays.asList(pc("ATLAS-PC", false));
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                V2Input.reset(V2Input.Kind.PAD);
                Context c2 = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                HomeScreen.State o = new HomeScreen.State();
                ComputerDetails portable = pc("PORTABLE", false);
                portable.macAddress = null;
                o.hosts = Arrays.asList(pc("ATLAS-PC", true), portable);
                o.hostIndex = 1;
                o.updateAvailable = true;
                HomeScreen offline = new HomeScreen(c2, V2Theme.of(t, dark), HomeLayout.forSize(1280, 720), new NoActions(), null);
                offline.bind(o);
                draw(offline.getView(), 1280, 720);
                offline.requestInitialFocus();
                save(draw(offline.getView(), 1280, 720), "proto-offline-" + t + "-" + (dark ? "sombre" : "clair") + "-manette");
            }
        }
    }

    /**
     * The library page (prototype V8-22): every theme, light and dark, at the gamepad (focus on the
     * 2nd game, Uncrashed) and at touch; then the Installés and Masqués filters (V8-60 / V8-72) and an
     * empty library (V8-23), Braise dark at the gamepad.
     */
    @Test
    public void library() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                for (V2Input.Kind input : new V2Input.Kind[]{V2Input.Kind.PAD, V2Input.Kind.TOUCH}) {
                    libraryShot("library-" + t + "-" + (dark ? "sombre" : "clair") + "-" + (input == V2Input.Kind.TOUCH ? "tactile" : "manette"),
                            t, dark, input, 0, true);
                }
            }
        }
        libraryShot("library-installes-braise-sombre-manette", "braise", true, V2Input.Kind.PAD, 2, true);
        libraryShot("library-masques-braise-sombre-manette", "braise", true, V2Input.Kind.PAD, 3, true);
        libraryShot("library-masques-affiche-clair-manette", "affiche", false, V2Input.Kind.PAD, 3, true);
        libraryShot("library-vide-braise-sombre-manette", "braise", true, V2Input.Kind.PAD, 0, false);
        libraryShot("library-vide-ludique-clair-manette", "ludique", false, V2Input.Kind.PAD, 0, false);
    }

    private void libraryShot(String file, String t, boolean dark, V2Input.Kind input, int filter, boolean games) throws Exception {
        RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
        V2Input.reset(input);
        Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
        V2Theme theme = V2Theme.of(t, dark);
        List<NvApp> apps = games ? apps() : new ArrayList<>(apps().subList(0, 3));
        CoverSource covers = covers(apps);
        java.util.Set<Integer> hidden = DATA.real ? DATA.hidden(apps) : new java.util.HashSet<>(Arrays.asList(105));
        HomeModel m = HomeModel.build(apps, 2, GAMES[0], true, hidden, false);
        LibraryScreen lib = new LibraryScreen(ctx, theme, HomeLayout.forSize(1280, 720), new LibraryScreen.Actions() {
            @Override public void back() {}
            @Override public void launch(NvApp app) {}
            @Override public void options(NvApp app) {}
        }, covers);
        lib.bind(pc("ATLAS-PC", true), m, ShotData.NOW);
        if (filter != 0) {
            lib.setFilter(filter);
        }
        View root = lib.getView();
        draw(root, 1280, 720);
        if (input != V2Input.Kind.TOUCH) {
            allowFocus(root);
            if (games) {
                lib.focusIndex(filter == 0 ? 1 : 0);
            } else {
                lib.requestInitialFocus();
            }
            draw(root, 1280, 720);
            allowFocus(root);
            if (games) {
                lib.focusIndex(filter == 0 ? 1 : 0);
            }
        }
        save(draw(root, 1280, 720), file);
    }

    /** Robolectric keeps the window in touch mode: the focusable views take the focus anyway */
    private static void allowFocus(View v) {
        if (v.isFocusable()) {
            v.setFocusableInTouchMode(true);
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                allowFocus(g.getChildAt(i));
            }
        }
    }

    /** The home of the prototype under a dialog (session inside Playnite, or nothing running) */
    private Bitmap homeUnder(Context ctx, V2Theme theme, boolean session) throws Exception {
        List<NvApp> apps = apps();
        HomeScreen.State s = new HomeScreen.State();
        s.hosts = Arrays.asList(pc("ATLAS-PC", true), pc("SALON-HTPC", true), pc("PORTABLE", false));
        s.updateAvailable = true;
        s.model = HomeModel.build(apps, session ? 2 : 0, session ? GAMES[0] : "", session, DATA.hidden(apps), false);
        s.sessionMinutes = session ? 42 : -1;
        HomeScreen screen = new HomeScreen(ctx, theme, HomeLayout.forSize(1280, 720), new NoActions(), covers(apps));
        screen.bind(s);
        screen.setDialogOpen(true);
        return draw(screen.getView(), 1280, 720);
    }

    private void sheetOver(Bitmap under, Context ctx, V2Theme theme, V2Sheet.Spec spec, String file) throws Exception {
        View sheet = V2Sheet.build(ctx, theme, HomeLayout.forSize(1280, 720), spec, null);
        draw(sheet, 1280, 720);
        allowFocus(sheet);
        View first = firstFocusable(sheet);
        if (first != null && V2Input.get(ctx) != V2Input.Kind.TOUCH) {
            first.requestFocus();
        }
        Bitmap over = draw(sheet, 1280, 720);
        Bitmap out = under.copy(Bitmap.Config.ARGB_8888, true);
        new Canvas(out).drawBitmap(over, 0, 0, null);
        save(out, file);
    }

    /**
     * The rest of step 9: theme and PC pickers (V8-58 / 59), « Oups » (V8-15), the virtual display
     * question (V8-17), the update download (V8-14), « Quitter la session » (V8-32), the quit segue (V8-25).
     */
    @Test
    public void restDialogs() throws Exception {
        for (String t : THEMES) {
            for (boolean dark : new boolean[]{false, true}) {
                RuntimeEnvironment.setQualifiers("w1280dp-h720dp-land-mdpi");
                V2Input.reset(V2Input.Kind.PAD);
                Context ctx = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_LavV2);
                V2Theme theme = V2Theme.of(t, dark);
                String suffix = "-" + t + "-" + (dark ? "sombre" : "clair") + "-manette";
                Bitmap home = homeUnder(ctx, theme, true);
                List<NvApp> apps = apps();
                CoverSource covers = covers(apps);

                V2Sheet.Spec themes = new V2Sheet.Spec();
                themes.title = ctx.getString(R.string.v2_theme);
                themes.kind = ctx.getString(R.string.v2_pick_theme_kind);
                themes.info = true;
                themes.note = ctx.getString(R.string.v2_pick_theme_note);
                String[] ids = {V2Theme.BRAISE, V2Theme.AFFICHE, V2Theme.LUDIQUE};
                int[] names = {R.string.v2_theme_braise, R.string.v2_theme_affiche, R.string.v2_theme_ludique};
                for (int i = 0; i < ids.length; i++) {
                    themes.option(Pickers.checked(ctx.getString(names[i]), ids[i].equals(t)), false, false, null);
                }
                themes.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetOver(home, ctx, theme, themes, "themepick" + suffix);

                V2Sheet.Spec hosts = new V2Sheet.Spec();
                hosts.title = ctx.getString(R.string.v2_pick_pc_title);
                hosts.kind = ctx.getString(R.string.v2_pick_pc_kind);
                hosts.info = true;
                hosts.note = ctx.getString(R.string.v2_pick_pc_note);
                hosts.option(Pickers.checked("ATLAS-PC · " + ctx.getString(R.string.v2_status_session), true), false, false, null);
                hosts.option("SALON-HTPC · " + ctx.getString(R.string.v2_status_online), false, false, null);
                hosts.option("PORTABLE · " + ctx.getString(R.string.v2_status_offline), false, false, null);
                hosts.option(ctx.getString(R.string.v2_pick_pc_hosts), false, false, null);
                hosts.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetOver(home, ctx, theme, hosts, "hostpick" + suffix);

                V2Sheet.Spec oops = new V2Sheet.Spec();
                oops.kind = ctx.getString(R.string.v2_pick_pc_kind);
                oops.where = "ATLAS-PC";
                oops.title = ctx.getString(R.string.v2_oops);
                oops.info = true;
                oops.note = ctx.getString(R.string.v2_host_unsupported, "ATLAS-PC", "7.1.431.-1");
                oops.option(ctx.getString(R.string.v2_ok), true, false, null);
                sheetOver(home, ctx, theme, oops, "oups" + suffix);

                V2Sheet.Spec down = new V2Sheet.Spec();
                down.kind = ctx.getString(R.string.v2_update_kind);
                down.where = ctx.getString(R.string.v2_brand);
                down.title = ctx.getString(R.string.v2_update_downloading_title, "0.7.0-dev.8");
                down.progressLabel = ctx.getString(R.string.v2_update_downloading);
                down.progress = 42;
                down.option(ctx.getString(R.string.v2_update_cancel), true, false, null);
                sheetOver(home, ctx, theme, down, "download" + suffix);

                Bitmap idle = homeUnder(ctx, theme, false);
                V2Sheet.Spec vd = new V2Sheet.Spec();
                vd.kind = ctx.getString(R.string.v2_kind_app);
                vd.where = "ATLAS-PC";
                vd.title = ctx.getString(R.string.v2_desktop);
                vd.hasCover = true;
                vd.cover = covers.peek(apps.get(0));
                vd.warn = true;
                vd.note = ctx.getString(R.string.v2_vdisplay_not_ready);
                vd.option(ctx.getString(R.string.v2_launch_anyway), true, true, null);
                vd.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetOver(idle, ctx, theme, vd, "vd" + suffix);

                Bitmap stream = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
                Bitmap desk = covers.peek(apps.get(0));
                if (desk != null) {
                    new Canvas(stream).drawBitmap(desk, null, new android.graphics.Rect(0, 0, 1280, 720), new Paint(Paint.FILTER_BITMAP_FLAG));
                }
                V2Sheet.Spec quit = new V2Sheet.Spec();
                quit.kind = ctx.getString(R.string.v2_menu_kind);
                quit.where = "ATLAS-PC";
                quit.title = ctx.getString(R.string.v2_quit_session_title, ctx.getString(R.string.v2_desktop));
                quit.hasCover = true;
                quit.cover = desk;
                quit.warn = true;
                quit.note = ctx.getString(R.string.v2_quit_session_note);
                quit.option(ctx.getString(R.string.v2_quit_session_go), true, false, null);
                quit.option(ctx.getString(R.string.v2_cancel), false, false, null);
                sheetOver(stream, ctx, theme, quit, "quitsession" + suffix);

                NvApp rdr = apps.get(3);
                View segue = new com.limelight.v2.ui.SegueView(ctx, theme, ctx.getString(R.string.v2_segue_quit, "ATLAS-PC"),
                        GAMES[0], covers.peek(rdr), covers.peekBackground(rdr), covers.peekBackground(rdr) == null, null);
                save(draw(segue, 1280, 720), "segue" + suffix);

                // Before the stream (V8-24 launch, V8-71 resume), with the Android tip
                NvApp split = apps.get(3 + 4);
                View launch = new com.limelight.v2.ui.SegueView(ctx, theme,
                        ctx.getString(PendingSegue.lineRes(PendingSegue.Mode.START, false), "ATLAS-PC"), split.getAppName(),
                        covers.peek(split), covers.peekBackground(split), covers.peekBackground(split) == null,
                        ctx.getString(R.string.v2_segue_tip));
                save(draw(launch, 1280, 720), "seguelaunch" + suffix);
                View resume = new com.limelight.v2.ui.SegueView(ctx, theme,
                        ctx.getString(PendingSegue.lineRes(PendingSegue.Mode.RESUME, false), "ATLAS-PC"), GAMES[0],
                        covers.peek(rdr), covers.peekBackground(rdr), covers.peekBackground(rdr) == null,
                        ctx.getString(R.string.v2_segue_tip));
                save(draw(resume, 1280, 720), "segueresume" + suffix);
            }
        }
    }

    private static final class NoActions implements HomeScreen.Actions {
        @Override public void switchHost(int delta) {}
        @Override public void pickHost() {}
        @Override public void openHosts() {}
        @Override public void openSettings() {}
        @Override public void cycleMode() {}
        @Override public void pickTheme() {}
        @Override public void launch(NvApp app) {}
        @Override public void options(NvApp app) {}
        @Override public void resumeRunning() {}
        @Override public void quitRunning() {}
        @Override public void openLibrary() {}
        @Override public void wake() {}
    }
}
