"""What already passed on this exact code is not run again (user's rule, 2026-11-28: « Tous les scénarios et les tests
passés ne les refait pas une deuxième fois »).

A scenario that passes is recorded in testbench-reports/passed.json (out of git, this PC only) with its fingerprint:
the test client's sources (client.source_fingerprint(), what decides a rebuild), the fake PC (LavApollo's test build
of sunshine.exe), the bench's core (client, hosts, conftest, helpers, fixtures...) and the scenario's own file. `run
--skip-passed` leaves out every selected scenario whose recorded fingerprint is the current one; anything that changes
one of those gives it a new fingerprint, and it runs again.  A flake (passed only on its rerun) is never recorded: it
must be looked at.  `-FullTests` of the release, or `run` without --skip-passed, runs everything as before."""
import hashlib
import json
import os
import pathlib
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
CACHE = HERE / "testbench-reports" / "passed.json"
CORE = ("conftest.py", "client.py", "hosts.py", "frames.py", "covers.py", "gen_fixtures.py", "pytest.ini",
        "scenarios/conftest.py", "scenarios/helpers.py", "fixtures")


def _hash_path(h, p):
    p = pathlib.Path(p)
    if p.is_dir():
        for sub in sorted(p.rglob("*")):
            if sub.is_file() and "__pycache__" not in sub.parts:
                h.update(str(sub.relative_to(HERE)).encode() + b"\0" + sub.read_bytes() + b"\0")
    elif p.is_file():
        h.update(str(p.relative_to(HERE)).encode() + b"\0" + p.read_bytes() + b"\0")


def environment():
    """The fingerprint of everything a scenario runs on, but its own file."""
    import client
    import hosts
    h = hashlib.sha256()
    h.update(client.source_fingerprint().encode() + b"\0")
    exe = hosts.sunshine_exe()
    if exe.exists():
        st = exe.stat()
        h.update(f"{exe}|{st.st_size}|{st.st_mtime_ns}\0".encode())
    for name in CORE:
        _hash_path(h, HERE / name)
    return h.hexdigest()


def fingerprint(nodeid, env):
    h = hashlib.sha256(env.encode())
    _hash_path(h, HERE / nodeid.split("::", 1)[0])
    return h.hexdigest()


def load():
    try:
        return json.loads(CACHE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def save(cache):
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    CACHE.write_text(json.dumps(cache, indent=1, sort_keys=True), encoding="utf-8")


def record(results, env):
    """The scenarios of a run that passed (not flakes) on `env`, the environment computed when the run began."""
    import report
    cache = load()
    for rid, (status, flake) in report.outcome(results).items():
        if status == "passed" and not flake:
            cache[rid] = fingerprint(rid, env)
        else:
            cache.pop(rid, None)
    save(cache)


def collect(paths, keyword=None):
    """The scenario ids pytest would run for these paths (and -k)."""
    cmd = [sys.executable, "-m", "pytest", "--collect-only", "-q", "-p", "no:cacheprovider"] + list(paths)
    if keyword:
        cmd += ["-k", keyword]
    out = subprocess.run(cmd, cwd=str(HERE), capture_output=True, text=True, env=dict(os.environ)).stdout
    ids = []
    for line in out.splitlines():
        line = line.strip()
        if "::" in line and not line.startswith(("=", "<")):
            ids.append(line.replace("\\", "/"))
    return ids


def split(ids, env):
    """(to run, already passed on this exact code)"""
    cache = load()
    done = [i for i in ids if cache.get(i) == fingerprint(i, env)]
    return [i for i in ids if i not in done], done
