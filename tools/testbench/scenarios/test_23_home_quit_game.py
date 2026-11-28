"""Scenario 23: two fixes of the home (user's report, 2026-11-28).

S1 « Quitter » in the options of the game played inside Playnite closes that game only: the host gets playnite_stop
   (/playnite-quit-game) and Playnite Fullscreen still runs there (no /cancel, currentGameId kept), as « Quitter
   {jeu} » of the in-game menu.  The dialog says so (« Playnite Fullscreen reste ouvert »).  Before, it ended the
   session and closed both.
S2 the header's light / dark button (and Multi-écran) are in the focus grid: [nm, nx, nh, ns]; Left from Mes PC
   reaches them, Entrée on the light / dark button changes the mode."""
import time

import helpers
from test_06_playnite import game_id

GAME = "Tidewater Tactics"


def _click_in_options(c, text):
    """Click `text` inside the open options (the Scène behind has its own « Quitter »)."""
    items = c.tree()
    at = next(n for n, i in enumerate(items) if i["type"] == "PopupItem" and i.get("objectName") == "LavOptions")
    pop = items[at]
    hit = next(i for i in items[at + 1:] if i.get("text") == text and i["type"] == "Text"
               and pop["x"] <= i["x"] < pop["x"] + pop["w"] and pop["y"] <= i["y"] < pop["y"] + pop["h"])
    helpers.click_item(c, hit)


def _key(c, *keys):
    for k in keys:
        c.call("key", key=k, target="qt")
        time.sleep(0.25)


def test_s1_quitter_closes_the_game_only(bench):
    atlas, = bench.up("atlas-test")
    c = bench.start_client()
    helpers.add_and_pair(c, atlas)
    helpers.wait_apps(c, atlas.name)
    c.call("setting", action="set", key="fps", value=30)
    helpers.wait_text(c, "Playnite Fullscreen")

    # Playnite Fullscreen on the host, the game started inside it, then the client disconnects: both keep running
    helpers.launch(c, "Playnite Fullscreen")
    qm = helpers.open_quick_menu(c)
    helpers.quick_menu_click(c, "Déconnecter", qm)
    c.wait_for(lambda s: not s["session"]["active"] and s["page"] == "HomeView", 30)
    helpers.wait_computer(c, atlas.name, lambda x: x["online"] and x["currentGameId"] != 0, timeout=20)
    helpers.wait_text(c, helpers.HOME_LIBRARY_TITLE)
    time.sleep(1.0)
    helpers.click_item(c, helpers.tile_by_name(c, GAME))
    deadline = time.time() + 40
    while not c.state()["session"]["streaming"]:
        assert time.time() < deadline, f"the game did not stream; texts {helpers.texts(c)[:10]}"
        time.sleep(0.3)
    gid = game_id(atlas, GAME)
    deadline = time.time() + 10
    while not any(e.get("playnite_launch") == gid for e in helpers.host_events(atlas, "events")):
        assert time.time() < deadline, f"no playnite_launch for {gid}: {helpers.host_events(atlas, 'events')}"
        time.sleep(0.3)
    qm = helpers.open_quick_menu(c)
    helpers.quick_menu_click(c, "Déconnecter", qm)
    c.wait_for(lambda s: not s["session"]["active"] and s["page"] == "HomeView", 30)
    # the home knows the game from serverinfo's PlayniteGameName, at the next poll
    running = helpers.wait_computer(c, atlas.name, lambda x: x["online"] and x["currentGameId"] != 0
                                    and x.get("playniteGameName") == GAME, timeout=20)
    helpers.wait_text(c, helpers.HOME_LIBRARY_TITLE)
    time.sleep(1.0)

    # Its options: « Quitter », then the dialog that says Playnite stays open
    helpers.click_item(c, helpers.tile_by_name(c, GAME), button="right")
    deadline = time.time() + 5
    while "Quitter" not in helpers.popup_texts(c):
        assert time.time() < deadline, f"options of the running game: {helpers.popup_texts(c)}"
        time.sleep(0.2)
    bench.shot("01-options")
    _click_in_options(c, "Quitter")
    note = helpers.wait_text(c, "Playnite Fullscreen reste ouvert", contains=True)[0]["text"]
    assert GAME in note, note
    helpers.wait_text(c, f"Quitter {GAME} ?")
    bench.shot("02-quit-game-dialog")
    before_log = bench.client.log_text()
    _click_in_options(c, "Quitter")
    deadline = time.time() + 10
    while not any(e.get("playnite_stop") == gid for e in helpers.host_events(atlas, "events")):
        assert time.time() < deadline, f"no playnite_stop for {gid}: {helpers.host_events(atlas, 'events')}"
        time.sleep(0.3)
    helpers.wait_any_text(c, ["Fermeture du jeu, retour à Playnite"])
    time.sleep(3.0)  # a poll or two: a session ended by mistake would show by now
    log = bench.client.log_text()[len(before_log):]
    assert "/cancel" not in log, "quitting the game must not end the session (no /cancel)"
    comp = helpers.wait_computer(c, atlas.name, lambda x: x["online"])
    assert comp["currentGameId"] == running["currentGameId"], f"Playnite Fullscreen must keep running: {comp}"
    bench.note(f"events {helpers.host_events(atlas, 'events')[-3:]}")


def test_s2_light_dark_button_in_the_focus_grid(bench):
    atlas, = bench.up("atlas-test")
    c = bench.start_client()
    helpers.add_and_pair(c, atlas)
    helpers.wait_apps(c, atlas.name)
    helpers.go_home(c)
    helpers.wait_text(c, helpers.HOME_LIBRARY_TITLE)
    time.sleep(0.6)
    assert c.state()["pageState"]["grid"][0] == ["nm", "nx", "nh", "ns"], c.state()["pageState"]["grid"]

    _key(c, "Left")  # the first key after the mouse shows the ring without moving
    for _ in range(6):
        _key(c, "Up")
    for _ in range(4):
        _key(c, "Left")
    assert c.state()["pageState"]["focusId"] == "nm", c.state()["pageState"]
    bench.shot("01-light-dark-focused")
    _key(c, "Return")
    helpers.wait_any_text(c, ["Thème clair", "Thème sombre", "Clair ou sombre : suit le système"])
    _key(c, "Right")
    assert c.state()["pageState"]["focusId"] == "nx", c.state()["pageState"]
