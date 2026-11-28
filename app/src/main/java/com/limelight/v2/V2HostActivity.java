package com.limelight.v2;

import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.os.IBinder;

import androidx.preference.PreferenceManager;

import com.limelight.LimeLog;
import com.limelight.R;
import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerManagerListener;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.wol.WakeOnLanSender;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.CacheHelper;
import com.limelight.utils.ServerHelper;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the home and the library share: the binding to ComputerManagerService (as PcView /
 * AppView), the shown PC and its app list, and the actions on an app (launch, quit, relaunch,
 * hide), with the same rules as the desktop home (HomeModel.decide()).
 */
public abstract class V2HostActivity extends V2Activity {
    public static final String PREF_LAST_HOST = "v2_last_host";
    public static final String EXTRA_PC_UUID = "v2PcUuid";

    protected ComputerManagerService.ComputerManagerBinder managerBinder;
    private boolean bound;
    private boolean inForeground;
    private boolean polling;
    private boolean freezeUpdates;

    /** Every PC the service reported, by uuid (the service's live objects) */
    protected final Map<String, ComputerDetails> computers = new LinkedHashMap<>();
    protected String currentUuid;
    private ComputerManagerService.ApplistPoller poller;
    private String pollerUuid;
    private String lastRawAppList;
    protected List<NvApp> apps;
    protected Set<Integer> hidden;
    protected boolean showHidden;
    protected CoverLoader covers;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder = (ComputerManagerService.ComputerManagerBinder) binder;
            if (localBinder == null) {
                return;
            }
            new Thread(() -> {
                localBinder.waitForReady();
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    managerBinder = localBinder;
                    startUpdates();
                });
            }).start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            managerBinder = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        inForeground = true;
        String fromIntent = getIntent().getStringExtra(EXTRA_PC_UUID);
        currentUuid = fromIntent != null ? fromIntent
                : PreferenceManager.getDefaultSharedPreferences(this).getString(PREF_LAST_HOST, null);
        hidden = HiddenApps.read(this, currentUuid);
        loadCachedAppList(currentUuid);
        bound = bindService(new Intent(this, ComputerManagerService.class), serviceConnection, Service.BIND_AUTO_CREATE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        hidden = HiddenApps.read(this, currentUuid);
        startUpdates();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        inForeground = false;
        stopUpdates();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (covers != null) {
            covers.close();
            covers = null;
        }
        if (bound) {
            unbindService(serviceConnection);
            bound = false;
        }
    }

    protected void startUpdates() {
        if (managerBinder == null || !inForeground) {
            return;
        }
        if (!polling) {
            freezeUpdates = false;
            managerBinder.startPolling(new ComputerManagerListener() {
                @Override
                public void notifyComputerUpdated(final ComputerDetails details) {
                    if (!freezeUpdates) {
                        runOnUiThread(() -> onComputerUpdated(details));
                    }
                }
            });
            polling = true;
        }
        ensurePoller();
    }

    protected void stopUpdates() {
        if (poller != null) {
            poller.stop();
            poller = null;
            pollerUuid = null;
        }
        if (managerBinder != null && polling) {
            freezeUpdates = true;
            managerBinder.stopPolling();
            polling = false;
        }
    }

    /** The app list poller follows the shown PC */
    private void ensurePoller() {
        if (managerBinder == null || !inForeground) {
            return;
        }
        ComputerDetails c = currentComputer();
        String uuid = c == null ? null : c.uuid;
        if (uuid != null && uuid.equals(pollerUuid)) {
            return;
        }
        if (poller != null) {
            poller.stop();
            poller = null;
            pollerUuid = null;
        }
        if (c != null) {
            poller = managerBinder.createAppListPoller(c);
            poller.start();
            pollerUuid = uuid;
        }
    }

    private void onComputerUpdated(ComputerDetails details) {
        if (details.uuid == null) {
            return;
        }
        computers.put(details.uuid, details);
        List<ComputerDetails> hosts = pairedHosts();
        if (currentComputer() == null) {
            // The remembered PC may simply not be reported yet: ask the service before giving up
            ComputerDetails known = currentUuid != null && managerBinder != null ? managerBinder.getComputer(currentUuid) : null;
            if (known != null && HostList.isPaired(known)) {
                computers.put(known.uuid, known);
            } else if (!hosts.isEmpty() && (currentUuid == null || !containsUuid(hosts, currentUuid))) {
                // Nothing chosen yet, or the remembered PC is gone: the first PC of the list
                selectHost(hosts.get(0).uuid, false);
            }
        }
        if (details.uuid.equalsIgnoreCase(currentUuid)) {
            if (details.rawAppList != null && !details.rawAppList.equals(lastRawAppList)) {
                parseAppList(details.rawAppList);
            }
            if (covers == null && managerBinder != null) {
                covers = new CoverLoader(this, details, managerBinder.getUniqueId());
                onCoversChanged();
            }
            ensurePoller();
        }
        onComputerSeen(details);
        refresh();
    }

    /** Every report of the service, paired or not, before refresh() (Mes PC: pairing links) */
    protected void onComputerSeen(ComputerDetails details) {
    }

    /** Forgets a PC the page still shows, before the next refresh */
    protected void dropComputer(String uuid) {
        computers.remove(uuid);
    }

    private static boolean containsUuid(List<ComputerDetails> hosts, String uuid) {
        for (ComputerDetails d : hosts) {
            if (uuid.equalsIgnoreCase(d.uuid)) {
                return true;
            }
        }
        return false;
    }

    private void parseAppList(String raw) {
        try {
            apps = new ArrayList<>(NvHTTP.getAppListByReader(new StringReader(raw)));
            lastRawAppList = raw;
        } catch (Exception e) {
            LimeLog.warning("v2: app list unreadable: " + e.getMessage());
        }
    }

    /** The app list cached by the legacy poller, shown at once while the PC answers */
    private void loadCachedAppList(String uuid) {
        apps = null;
        lastRawAppList = null;
        if (uuid == null) {
            return;
        }
        try {
            String raw = CacheHelper.readInputStreamToString(CacheHelper.openCacheFileForInput(getCacheDir(), "applist", uuid));
            parseAppList(raw);
        } catch (IOException ignored) {
        }
    }

    protected List<ComputerDetails> pairedHosts() {
        return HostList.paired(computers.values());
    }

    protected ComputerDetails currentComputer() {
        if (currentUuid == null) {
            return null;
        }
        for (ComputerDetails d : computers.values()) {
            if (currentUuid.equalsIgnoreCase(d.uuid) && HostList.isPaired(d)) {
                return d;
            }
        }
        return null;
    }

    protected void selectHost(String uuid, boolean refreshNow) {
        if (uuid == null || uuid.equalsIgnoreCase(currentUuid) && apps != null) {
            return;
        }
        currentUuid = uuid;
        PreferenceManager.getDefaultSharedPreferences(this).edit().putString(PREF_LAST_HOST, uuid).apply();
        hidden = HiddenApps.read(this, uuid);
        showHidden = false;
        if (covers != null) {
            covers.close();
            covers = null;
        }
        ComputerDetails c = currentComputer();
        if (c != null && managerBinder != null) {
            covers = new CoverLoader(this, c, managerBinder.getUniqueId());
        }
        onCoversChanged();
        loadCachedAppList(uuid);
        if (c != null && c.rawAppList != null) {
            parseAppList(c.rawAppList);
        }
        ensurePoller();
        if (refreshNow) {
            refresh();
        }
    }

    /** LB / RB: previous or next paired PC */
    protected void switchHost(int delta) {
        List<ComputerDetails> hosts = pairedHosts();
        if (hosts.size() < 2) {
            return;
        }
        int pos = HostList.indexOf(hosts, currentUuid);
        selectHost(hosts.get(HostList.step(pos, delta, hosts.size())).uuid, true);
    }

    protected HomeModel currentModel() {
        ComputerDetails c = currentComputer();
        if (c == null || apps == null) {
            return null;
        }
        return HomeModel.build(apps, c.runningGameId, c.playniteGameName, c.playniteHostRunning, hidden, showHidden);
    }

    /** Recompute what is shown */
    protected abstract void refresh();

    /** The cover source changed (new PC) */
    protected abstract void onCoversChanged();

    protected void pollNow() {
        if (poller != null) {
            poller.pollNow();
        }
    }

    // ---- actions ---------------------------------------------------------------------------

    /** Tap on an app: launch, join, start inside Playnite, or ask before quitting what runs */
    protected void launch(final NvApp app) {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (c == null || m == null || managerBinder == null) {
            return;
        }
        if (!HostSupport.isSupported(c)) {
            // As the desktop: a message instead of a launch that fails half-way
            V2Sheet.oops(this, theme, getString(R.string.v2_pick_pc_kind), c.name,
                    getString(R.string.v2_host_unsupported, c.name, c.serverAppVersion));
            return;
        }
        // Prototype quick(): what would close something opens the options with the warning
        if (SessionChoice.of(m, app).closes) {
            showOptions(app);
            return;
        }
        startNow(app);
    }

    /** Launch, join or start inside Playnite, without asking (the warning was shown, or nothing closes) */
    protected void startNow(final NvApp app) {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (c == null || m == null || managerBinder == null) {
            return;
        }
        final PreferenceConfiguration prefs = PreferenceConfiguration.readPreferences(this);
        SessionChoice sc = SessionChoice.of(m, app);
        if (sc.running) {
            NvApp running = m.runningApp();
            prepareSegue(app, c, m, PendingSegue.Mode.RESUME);
            ServerHelper.doStart(this, running != null ? running : app, c, managerBinder, prefs.useVirtualDisplay);
        } else if (sc.inPlaynite) {
            prepareSegue(app, c, m, PendingSegue.Mode.INSIDE);
            ServerHelper.doStart(this, app, c, managerBinder, prefs.useVirtualDisplay);
        } else {
            startWithDisplayGate(app, c, prefs, PendingSegue.Mode.START);
        }
    }

    /**
     * The segue Game shows while it connects (prototype goSegue): « Lancement sur {PC}… » with what
     * starts, or « Reprise sur {PC}… » / « Connexion à la session de {PC}… » with what runs, then the
     * prototype's toast once the stream shows.
     */
    private void prepareSegue(NvApp app, ComputerDetails c, HomeModel m, PendingSegue.Mode mode) {
        boolean other = otherDeviceConnected(c);
        NvApp shown = app;
        if (mode == PendingSegue.Mode.RESUME && m != null) {
            shown = m.backdropApp() != null ? m.backdropApp() : (m.runningApp() != null ? m.runningApp() : app);
        }
        PendingSegue s = new PendingSegue();
        V2Sheet.Spec head = m != null ? targetSpec(shown, m, c) : null;
        s.title = head != null ? head.title : labelOf(app);
        s.cover = head != null ? head.cover : null;
        s.background = shown != null && covers != null ? covers.peekBackground(shown) : null;
        s.blur = s.background == null;
        s.line = getString(PendingSegue.lineRes(mode, other), c.name);
        switch (mode) {
            case INSIDE:
                s.toast = getString(PendingSegue.toastRes(mode, other), labelOf(app));
                break;
            case RELAUNCH:
                s.toast = getString(PendingSegue.toastRes(mode, other), deviceScreen());
                break;
            case START:
                s.toast = getString(PendingSegue.toastRes(mode, other), c.name);
                break;
            default:
                s.toast = getString(PendingSegue.toastRes(mode, other));
                break;
        }
        s.tip = getString(R.string.v2_segue_tip);
        s.createdAt = android.os.SystemClock.elapsedRealtime();
        PendingSegue.set(s);
    }

    /** As AppView: a virtual display the PC cannot give yet is confirmed first */
    private void startWithDisplayGate(NvApp app, ComputerDetails c, PreferenceConfiguration prefs, PendingSegue.Mode mode) {
        if (managerBinder == null) {
            return;
        }
        if (prefs.useVirtualDisplay && !(c.vDisplaySupported && c.vDisplayDriverReady)) {
            // Prototype ctxKind 'vd' (V8-17): the app's header, the warning, « Lancer quand même » / Annuler
            HomeModel m = currentModel();
            V2Sheet.Spec spec = targetSpec(app, m, c);
            spec.warn = true;
            spec.note = getString(c.vDisplaySupported ? R.string.v2_vdisplay_not_ready : R.string.v2_vdisplay_not_supported);
            spec.option(getString(R.string.v2_launch_anyway), true, true, () -> {
                if (managerBinder != null) {
                    prepareSegue(app, c, currentModel(), mode);
                    ServerHelper.doStart(this, app, c, managerBinder, true);
                }
            });
            spec.option(getString(R.string.v2_cancel), false, false, null);
            V2Sheet.show(this, theme, spec);
        } else {
            prepareSegue(app, c, currentModel(), mode);
            ServerHelper.doStart(this, app, c, managerBinder, prefs.useVirtualDisplay);
        }
    }

    protected void resumeRunning() {
        HomeModel m = currentModel();
        if (m == null || !m.sessionRunning()) {
            return;
        }
        NvApp app = m.runningApp();
        launch(app != null ? app : new NvApp("app", null, m.runningId, false));
    }

    protected void quitRunning() {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (c == null || m == null || !m.sessionRunning()) {
            return;
        }
        NvApp shown = m.backdropApp();
        V2Sheet.Spec spec = targetSpec(shown != null ? shown : m.runningApp(), m, c);
        spec.title = getString(R.string.v2_quit_title, spec.title);
        spec.warn = true;
        boolean two = m.runningKind() == HomeModel.Kind.PLAYNITE && !m.playniteGame.isEmpty();
        spec.note = two ? getString(R.string.v2_quit_note_two, m.playniteGame, c.name)
                : getString(R.string.v2_quit_note_one, sessionName(m), c.name);
        spec.option(getString(R.string.v2_quit), true, false, () -> doQuit(c, m, null));
        spec.option(getString(R.string.v2_cancel), false, false, null);
        V2Sheet.show(this, theme, spec);
    }

    /**
     * The game played inside Playnite: « Quitter » closes that game only, Playnite Fullscreen stays
     * open (user, 2026-11-28: it closed both), as « Quitter {jeu} » of the in-game menu. The Scène's
     * « Quitter » still ends the whole session. Same rule as the desktop's quitsGameOnly().
     */
    static boolean quitsGameOnly(HomeModel m, NvApp app) {
        return m != null && app != null && m.sessionRunning() && HomeModel.kindOf(app) == HomeModel.Kind.GAME
                && m.runningKind() == HomeModel.Kind.PLAYNITE && !m.playniteGame.isEmpty()
                && m.playniteGame.equals(app.getAppName());
    }

    protected void quitPlayniteGame(final NvApp app) {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (c == null || m == null) {
            return;
        }
        V2Sheet.Spec spec = targetSpec(app, m, c);
        spec.title = getString(R.string.v2_quit_title, spec.title);
        spec.warn = true;
        spec.note = getString(R.string.v2_quit_note_game, labelOf(app), c.name);
        spec.option(getString(R.string.v2_quit), true, false, () -> new Thread(() -> {
            boolean ok;
            try {
                new NvHTTP(ServerHelper.getCurrentAddressFromComputer(c), c.httpsPort, managerBinder.getUniqueId(),
                        c.serverCert, PlatformBinding.getCryptoProvider(this)).quitPlayniteGame();
                ok = true;
            } catch (Exception e) {
                ok = false;
            }
            final boolean done = ok;
            pollNow();
            runOnUiThread(() -> toast(getString(done ? R.string.playnite_game_quitting : R.string.playnite_game_quit_failed)));
        }, "QuitPlayniteGame").start());
        spec.option(getString(R.string.v2_cancel), false, false, null);
        V2Sheet.show(this, theme, spec);
    }

    /** Quits then starts the same app again, so the host recreates its display for this device */
    protected void relaunch(final NvApp app) {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (c == null || m == null) {
            return;
        }
        V2Sheet.Spec spec = targetSpec(app, m, c);
        spec.warn = true;
        boolean two = m.runningKind() == HomeModel.Kind.PLAYNITE && !m.playniteGame.isEmpty();
        spec.note = two ? getString(R.string.v2_relaunch_note_two, m.playniteGame, c.name, deviceScreen())
                : getString(R.string.v2_relaunch_note_one, spec.title, c.name, deviceScreen());
        final NvApp toStart = m.runningApp() != null ? m.runningApp() : app;
        spec.option(getString(R.string.v2_relaunch_go), true, true, () -> doQuit(c, m, () -> runOnUiThread(() -> {
            if (!isFinishing()) {
                startWithDisplayGate(toStart, c, PreferenceConfiguration.readPreferences(this), PendingSegue.Mode.RELAUNCH);
            }
        })));
        spec.option(getString(R.string.v2_cancel), false, false, null);
        V2Sheet.show(this, theme, spec);
    }

    /** "2400 × 1080": the size of this device's screen, for the relaunch note */
    private String deviceScreen() {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        return Math.max(dm.widthPixels, dm.heightPixels) + " × " + Math.min(dm.widthPixels, dm.heightPixels);
    }

    /** Prototype sessionName(): what runs, as the warnings name it */
    protected String sessionName(HomeModel m) {
        HomeModel.Kind k = m.runningKind();
        if (k == HomeModel.Kind.DESKTOP) {
            return getString(R.string.v2_session_desktop);
        }
        if (k == HomeModel.Kind.PLAYNITE) {
            return getString(R.string.v2_playnite);
        }
        NvApp r = m.runningApp();
        return r != null ? r.getAppName() : getString(R.string.v2_live);
    }

    /** The header of a dialog about an app: cover, "Jeu Playnite · PC" or "Application · PC", title */
    protected V2Sheet.Spec targetSpec(NvApp app, HomeModel m, ComputerDetails c) {
        V2Sheet.Spec spec = new V2Sheet.Spec();
        if (app == null) {
            spec.title = sessionName(m);
            spec.kind = getString(R.string.v2_kind_app);
            spec.where = c.name;
            return spec;
        }
        boolean game = HomeModel.kindOf(app) == HomeModel.Kind.GAME;
        spec.kind = getString(game ? R.string.v2_kind_game : R.string.v2_kind_app);
        spec.where = c.name;
        spec.title = labelOf(app);
        spec.hasCover = true;
        spec.cover = covers != null ? covers.peek(app) : null;
        return spec;
    }

    private void doQuit(ComputerDetails c, HomeModel m, Runnable then) {
        if (managerBinder == null) {
            return;
        }
        NvApp running = m.runningApp();
        // Prototype goSegue('quit') (V8-25): « Fermeture sur ATLAS-PC… » over the screen while the
        // host closes it (at least 1.1 s, as the prototype), then « Session terminée »
        final View segue = showQuitSegue(c, m);
        final long shownAt = android.os.SystemClock.uptimeMillis();
        ServerHelper.doQuit(this, c, running != null ? running : new NvApp("app", null, m.runningId, false), managerBinder, () -> {
            pollNow();
            runOnUiThread(() -> {
                long wait = Math.max(0, QUIT_SEGUE_MS - (android.os.SystemClock.uptimeMillis() - shownAt));
                handler.postDelayed(() -> {
                    if (segue != null && segue.getParent() instanceof android.view.ViewGroup) {
                        ((android.view.ViewGroup) segue.getParent()).removeView(segue);
                    }
                    if (then == null && !isFinishing()) {
                        toast(getString(R.string.v2_session_ended));
                    }
                }, wait);
            });
            if (then != null) {
                then.run();
            }
        });
    }

    /** Prototype goSegue: 1100 ms for a quit */
    static final long QUIT_SEGUE_MS = 1100;

    private View showQuitSegue(ComputerDetails c, HomeModel m) {
        if (isFinishing()) {
            return null;
        }
        NvApp shown = m.backdropApp() != null ? m.backdropApp() : m.runningApp();
        V2Sheet.Spec head = targetSpec(shown, m, c);
        android.graphics.Bitmap bg = shown != null && covers != null ? covers.peekBackground(shown) : null;
        View segue = new com.limelight.v2.ui.SegueView(this, theme, getString(R.string.v2_segue_quit, c.name), head.title,
                head.cover, bg, bg == null, null);
        addContentView(segue, new android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        return segue;
    }

    protected void wake() {
        final ComputerDetails c = currentComputer();
        if (c == null) {
            return;
        }
        if (c.macAddress == null) {
            // The v2 messages of Mes PC, which are the desktop's
            toast(getString(R.string.v2_wake_no_mac, c.name));
            return;
        }
        new Thread(() -> {
            String message;
            try {
                WakeOnLanSender.sendWolPacket(c);
                message = getString(R.string.v2_wake_sent, c.name);
            } catch (IOException e) {
                message = getString(R.string.v2_wake_failed, c.name);
            }
            final String toast = message;
            runOnUiThread(() -> toast(toast));
        }).start();
    }

    protected void setHidden(NvApp app, boolean hide) {
        if (currentUuid == null) {
            return;
        }
        hidden = HiddenApps.setHidden(this, currentUuid, app.getAppId(), hide);
        refresh();
        // Prototype ctxAct(hide): where the game went
        toast(getString(hide ? R.string.v2_lib_hidden_toast : R.string.v2_lib_unhidden_toast, labelOf(app)));
    }

    /**
     * The options of an app or a game (prototype ctxOpts, "target"): what runs gives Reprendre (or
     * Rejoindre), Relancer la session, Quitter; anything else gives Jouer / Lancer, or "Fermer X et
     * lancer" with the warning when it would close the session; games add Masquer; Annuler last.
     */
    protected void showOptions(final NvApp app) {
        final ComputerDetails c = currentComputer();
        final HomeModel m = currentModel();
        if (app == null || m == null || c == null) {
            return;
        }
        SessionChoice sc = SessionChoice.of(m, app);
        V2Sheet.Spec spec = targetSpec(app, m, c);
        boolean game = HomeModel.kindOf(app) == HomeModel.Kind.GAME;
        if (sc.running) {
            spec.option(getString(otherDeviceConnected(c) ? R.string.v2_join : R.string.v2_resume), true, true, () -> startNow(app));
            spec.option(getString(R.string.v2_relaunch), false, false, () -> relaunch(app));
            if (quitsGameOnly(m, app)) {
                spec.option(getString(R.string.v2_quit), false, false, () -> quitPlayniteGame(app));
            } else {
                spec.option(getString(R.string.v2_quit), false, false, this::quitRunning);
            }
            spec.option(getString(R.string.v2_show_details), false, false, () -> DetailsActivity.open(this, currentUuid, app));
        } else {
            String first;
            if (sc.inPlaynite) {
                first = m.playniteGame.isEmpty() ? getString(R.string.v2_play_inside)
                        : getString(R.string.v2_close_and_play_inside, m.playniteGame);
            } else if (m.sessionRunning()) {
                first = getString(R.string.v2_close_and_launch,
                        m.runningKind() == HomeModel.Kind.DESKTOP ? getString(R.string.v2_the_desktop) : sessionName(m));
            } else {
                first = getString(game ? R.string.v2_play : R.string.v2_launch);
            }
            spec.option(first, true, true, () -> startNow(app));
            spec.option(getString(R.string.v2_show_details), false, false, () -> DetailsActivity.open(this, currentUuid, app));
            spec.warn = sc.closes;
            if (sc.inPlaynite) {
                spec.note = getString(R.string.v2_note_inside, m.playniteGame, labelOf(app));
            } else if (m.sessionRunning()) {
                spec.note = m.runningKind() == HomeModel.Kind.PLAYNITE && !m.playniteGame.isEmpty()
                        ? getString(R.string.v2_note_closes_two, m.playniteGame, c.name)
                        : getString(R.string.v2_note_closes_one, sessionName(m), c.name);
            }
        }
        if (game) {
            final boolean isHidden = m.isHidden(app);
            spec.option(getString(isHidden ? R.string.v2_unhide : R.string.v2_hide), false, false, () -> setHidden(app, !isHidden));
        }
        spec.option(getString(R.string.v2_cancel), false, false, null);
        V2Sheet.show(this, theme, spec);
    }

    /**
     * Choice 23: « Rejoindre » when another device is connected to the host, « Reprendre » otherwise
     * (LavApollo OtherClientsConnected; a host that does not send it: Reprendre).
     */
    protected static boolean otherDeviceConnected(ComputerDetails c) {
        return c != null && c.otherClientsConnected > 0;
    }

    /** "Desktop" is shown as Bureau, Playnite's own app as Playnite Fullscreen */
    protected String labelOf(NvApp app) {
        switch (HomeModel.kindOf(app)) {
            case DESKTOP:
                return getString(R.string.v2_desktop);
            case PLAYNITE:
                return getString(R.string.v2_playnite);
            default:
                return app.getAppName();
        }
    }

    protected List<ComputerDetails> safeHosts() {
        List<ComputerDetails> h = pairedHosts();
        return h == null ? Collections.<ComputerDetails>emptyList() : h;
    }
}
