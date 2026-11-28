"""Unit tests of passcache.py: a scenario that passed on this exact code is not run again."""
import pathlib
import sys

import pytest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
import passcache  # noqa: E402


@pytest.fixture(autouse=True)
def _cache(tmp_path, monkeypatch):
    monkeypatch.setattr(passcache, "CACHE", tmp_path / "passed.json")


def res(rid, status, attempt=1):
    return {"id": rid, "name": rid.split("::")[1], "attempt": attempt, "status": status}


A = "scenarios/test_22_native_display.py::test_s2_test_builds_screen_is_720p60"
B = "scenarios/test_22_native_display.py::test_s3_no_typed_bitrate_row"


def test_a_pass_is_skipped_on_the_same_code_only():
    passcache.record([res(A, "passed"), res(B, "failed")], "env1")
    assert passcache.split([A, B], "env1") == ([B], [A])
    # another client, fake PC or bench core: everything runs again
    assert passcache.split([A, B], "env2") == ([A, B], [])


def test_a_flake_is_never_recorded_and_a_failure_forgets_the_pass():
    passcache.record([res(A, "failed", 1), res(A, "passed", 2)], "env1")
    assert passcache.split([A], "env1") == ([A], [])
    passcache.record([res(B, "passed")], "env1")
    passcache.record([res(B, "failed")], "env1")
    assert passcache.split([B], "env1") == ([B], [])


def test_the_scenario_file_is_part_of_the_fingerprint(monkeypatch):
    seen = []
    monkeypatch.setattr(passcache, "_hash_path", lambda h, p: seen.append(pathlib.Path(p).name))
    passcache.fingerprint(A, "env1")
    assert seen == ["test_22_native_display.py"]


def test_runner_skips_what_passed(monkeypatch, tmp_path):
    import display
    import testbench
    monkeypatch.setattr(display, "display_state", lambda *a: display.ON)
    monkeypatch.setattr(display, "kept_awake", lambda: __import__("contextlib").nullcontext())
    monkeypatch.setattr(passcache, "environment", lambda: "env1")
    monkeypatch.setattr(passcache, "collect", lambda paths, keyword=None: [A, B])
    passcache.record([res(A, "passed")], "env1")
    ran = []
    monkeypatch.setattr(testbench, "_pytest", lambda args, attempt: ran.append(args) or 0)
    testbench.run_suite(report_dir=tmp_path, only="22", skip_passed=True)
    assert ran[0][0] == B and A not in ran[0]
    passcache.record([res(B, "passed")], "env1")
    ran.clear()
    assert testbench.run_suite(report_dir=tmp_path, only="22", skip_passed=True) == testbench.EXIT_OK
    assert not ran
