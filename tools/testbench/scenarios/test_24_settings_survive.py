"""Scenario 24: the settings files survive an update (user's report, 2026-11-28: the micro kept turning off).

The MSI of 0.7.0-dev.8 to dev.11 removed %LOCALAPPDATA%\\<org> at every upgrade (util:RemoveFolderEx without a
condition), and artemis-settings.ini, profiles.json and keyboard-macros.json lived there: the micro, the theme, the
profiles and the macros went back to their defaults at each update.  They now live in %APPDATA%\\<org>\\<app>
(SettingsPaths); the MSI only clears its folders on a real uninstall (checked by reading Product.wxs, not here: the
bench never runs an installer).

S1 « Envoyer mon micro au PC hôte » on: artemis-settings.ini is written in %APPDATA%, nothing in %LOCALAPPDATA%; the
   %LOCALAPPDATA% folder of the organisation removed as the old MSI does, the micro is still on after a restart.
S2 a settings file left in the old folder (an install from before the fix) is taken over at the next start: copied to
   %APPDATA%, its values kept."""
import os
import pathlib
import shutil

ORG = "LavArtemis Test"
APP = "LavArtemis"
ROAMING = pathlib.Path(os.environ["APPDATA"]) / ORG / APP
LOCAL = pathlib.Path(os.environ["LOCALAPPDATA"]) / ORG / APP


def mic(c):
    return c.call("setting", action="get", key="micPassthroughEnabled")["value"]


def test_s1_settings_out_of_localappdata(bench):
    c = bench.start_client()
    assert mic(c) is False
    c.call("setting", action="set", key="micPassthroughEnabled", value=True)
    assert (ROAMING / "artemis-settings.ini").is_file(), f"artemis-settings.ini not in {ROAMING}"
    assert not (LOCAL / "artemis-settings.ini").exists(), f"artemis-settings.ini still written in {LOCAL}"
    bench.client.stop()
    # What the MSI of dev.8 to dev.11 does at an upgrade
    shutil.rmtree(LOCAL.parent, ignore_errors=True)
    c = bench.restart_client()
    assert mic(c) is True, "the micro went back to off once %LOCALAPPDATA% was cleared"


def test_s2_old_settings_file_taken_over(bench):
    c = bench.start_client()
    c.call("setting", action="set", key="micPassthroughEnabled", value=True)
    bench.client.stop()
    # An install from before the fix: the file in %LOCALAPPDATA% only
    LOCAL.mkdir(parents=True, exist_ok=True)
    shutil.move(str(ROAMING / "artemis-settings.ini"), str(LOCAL / "artemis-settings.ini"))
    c = bench.restart_client()
    assert mic(c) is True, "the settings of the old folder were not taken over"
    assert (ROAMING / "artemis-settings.ini").is_file(), "the old file was not copied to %APPDATA%"
