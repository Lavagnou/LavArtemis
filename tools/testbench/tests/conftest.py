"""The runner's unit tests never touch the real list of passed scenarios (passcache.py): each gets its own."""
import pathlib
import sys

import pytest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))


@pytest.fixture(autouse=True)
def _own_pass_cache(tmp_path, monkeypatch):
    import passcache
    monkeypatch.setattr(passcache, "CACHE", tmp_path / "passed-cache.json")
