"""Testbench CLI:  python tools/testbench/testbench.py run [--suite desktop] [-k expr] | up [fixtures...] | down |
logs <pc> [input|commands|events] | client <cmd> [json] | shot <path> | shots <folder> | mark-client-built"""
import argparse
import json
import os
import pathlib
import subprocess
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import hosts  # noqa: E402


def _pytest(args, attempt):
    """pytest in a child process (a second session in the same process would keep the first one's modules)."""
    here = pathlib.Path(__file__).resolve().parent
    env = dict(os.environ, LAV_TESTBENCH_ATTEMPT=str(attempt))
    cmd = [sys.executable, "-m", "pytest", "-v", "-p", "no:cacheprovider", "-rxXs"] + args
    return subprocess.run(cmd, cwd=str(here), env=env).returncode


EXIT_OK, EXIT_FAILED, EXIT_FLAKY, EXIT_DISPLAY_OFF = 0, 1, 3, 4
SELFTEST_MODES = ("pass", "fail", "flaky")


def verdict(results, pytest_code):
    """(exit code, summary lines) of a run.  0: every scenario passed on its first attempt (xfail counts as
    expected); 1: a scenario still fails or was skipped (after its rerun, if any), or pytest ended with a code
    other than 0 / 1 or with 1 and no scenario result (collection error, interruption, usage error), or with a
    non-zero code while no scenario failed (nothing explains it); 3 (FLAKY): nothing fails any more but a scenario passed only on its rerun.
    A flake fails the release gate too: it must be looked at, never shipped over."""
    import report
    final = report.outcome(results)
    # a skipped scenario proved nothing: it fails the gate like a failed one
    failed = sorted(rid for rid, (status, _f) in final.items() if status in report.BAD + ("skipped",))
    flaky = sorted(rid for rid, (_s, flake) in final.items() if flake)
    lines = [f"FAIL: {rid}" for rid in failed] + [f"FLAKE: {rid}" for rid in flaky]
    if failed:
        return EXIT_FAILED, lines
    if pytest_code != 0:
        return EXIT_FAILED, lines + [f"FAIL: pytest exit code {pytest_code} without a failed scenario"]
    if flaky:
        return EXIT_FLAKY, lines
    return EXIT_OK, lines


def run_suite(keyword=None, report_dir=None, rerun_failed_once=False, extra=(), changed_since=None, only=None,
              skip_passed=False):
    """The desktop suite; with rerun_failed_once, the failed scenarios run once more into the same report (attempt
    2).  Exit code: see verdict() (0 all passed first time, 1 failure, 3 flaky), 4 = display off (nothing ran).  A summary block (FAIL / FLAKE
    lines) is printed at the end, besides report.md."""
    import datetime
    import report
    here = pathlib.Path(__file__).resolve().parent
    selftest = os.environ.get("LAV_TESTBENCH_SELFTEST")
    if selftest and selftest not in SELFTEST_MODES:
        print(f"testbench: LAV_TESTBENCH_SELFTEST must be one of {SELFTEST_MODES}, not {selftest!r}", file=sys.stderr)
        return EXIT_FAILED
    targets = None
    if only and not selftest:
        import selection
        known = selection.scenario_files()
        numbers = [n.strip() for n in only.split(",") if n.strip()]
        unknown = [n for n in numbers if n not in known]
        if unknown:
            print(f"testbench: no scenario {unknown} (known: {', '.join(known)})", file=sys.stderr, flush=True)
            return EXIT_FAILED
        targets = selection.targets(numbers)
        print(f"testbench: scenarios {', '.join(numbers)}", flush=True)
    elif changed_since and not selftest:
        targets = _changed_targets(changed_since)
        if targets is None:
            return EXIT_FAILED
        if not targets:
            print("testbench: no scenario concerns these changes: nothing to run (PASSED)", flush=True)
            return EXIT_OK
    if selftest:
        print(f"testbench: SELFTEST {selftest} (built-in scenario, no host, no client, no display check)", flush=True)
    else:
        import display
        state = display.display_state()
        if state is None:
            print("testbench: display state unknown (no answer from Windows): running anyway, "
                  "a display that is off would show as failures", file=sys.stderr, flush=True)
        if state == display.OFF:
            print("testbench: écran éteint : le banc de test a besoin de l'écran allumé "
                  "(Qt ne met plus les fenêtres en page écran éteint). Rallumer l'écran et relancer.",
                  file=sys.stderr, flush=True)
            return EXIT_DISPLAY_OFF
        # Authorised by the user (2026-11-27), for the bench only: keep Windows from putting the display to sleep
        # while scenarios run (never turns on a display that is already off: checked just above), given back at the end.
        with display.kept_awake():
            return _run_body(keyword, report_dir, rerun_failed_once, extra, selftest, targets, skip_passed)
    return _run_body(keyword, report_dir, rerun_failed_once, extra, selftest)


def _changed_targets(since, out=lambda m: print(m, flush=True)):
    """The pytest paths of the scenarios that the changes since `since` concern (selection.py), [] for none, every
    scenario for the whole suite; None (after a message) when the changes cannot be listed.  `since`: a git ref of
    LavArtemis, or "last-release" (the last release tag of this channel)."""
    import selection
    repo = pathlib.Path(__file__).resolve().parents[2]
    qt_repo = repo.parent / "LavArtemis-Qt"
    try:
        tag = selection.last_release_tag(repo) if since == "last-release" else since
        qt, bench = selection.changed_files(repo, qt_repo, tag)
    except (subprocess.CalledProcessError, OSError, AttributeError) as e:
        out(f"testbench: cannot list the changes since {since!r}: {getattr(e, 'stderr', '') or e}")
        return None
    picked, reasons = selection.select(qt, bench)
    out(f"testbench: changes since {tag} ({len(qt)} file(s) in LavArtemis-Qt, {len(bench)} in the bench):")
    for path, what in reasons:
        out(f"  {path} -> {what}")
    if picked == selection.ALL:
        out("testbench: the whole suite")
        return [str(selection.SCENARIOS)]
    out(f"testbench: scenarios {', '.join(picked) or '(none)'}")
    return selection.targets(picked)


def _run_body(keyword, report_dir, rerun_failed_once, extra, selftest, targets=None, skip_passed=False):
    import datetime
    import report
    here = pathlib.Path(__file__).resolve().parent
    stamp = datetime.datetime.now().strftime("%Y-%m-%d_%H%M%S")
    report_dir = pathlib.Path(report_dir) if report_dir else here / "testbench-reports" / stamp
    paths = [str(here / "selftest")] if selftest else (targets or [str(here / "scenarios")])
    env = None
    if not selftest:
        import passcache
        # What the scenarios run on, fixed when the run begins: a pass is recorded against it (passcache)
        env = passcache.environment()
        if skip_passed:
            todo, done = passcache.split(passcache.collect(paths, keyword), env)
            if done:
                print(f"testbench: {len(done)} scenario(s) already passed on this exact code, not run again:",
                      *[f"  {d}" for d in done], sep="\n", flush=True)
            if not todo:
                print("", "=== testbench summary ===", "RESULT: PASSED (exit 0), every selected scenario had already "
                      "passed on this code", sep="\n", flush=True)
                return EXIT_OK
            paths = todo
    args = paths + ["--report-dir", str(report_dir)] + (["-k", keyword] if keyword else [])
    code = _pytest(args + list(extra), 1)
    results, _started = report.load(report_dir)

    def display_went_off():
        marker = report_dir / "display-off"
        if not marker.exists():
            return False
        print(f"testbench: l'écran s'est éteint pendant le banc (après {marker.read_text(encoding='utf-8')}) : "
              f"arrêt, rien n'est jugé. Garder l'écran allumé et relancer. Rapport partiel : {report_dir}",
              file=sys.stderr, flush=True)
        return True

    if display_went_off():
        return EXIT_DISPLAY_OFF
    if code != 0 and rerun_failed_once:
        failed = report.failed_ids(results)
        if failed:
            print(f"testbench: rerunning {len(failed)} failed scenario(s) once: {failed}", flush=True)
            code = _pytest(failed + ["--report-dir", str(report_dir)] + list(extra), 2)
            results, _started = report.load(report_dir)
            if display_went_off():
                return EXIT_DISPLAY_OFF
    if env is not None:
        import passcache
        passcache.record(results, env)
    exit_code, lines = verdict(results, code)
    name = {EXIT_OK: "PASSED", EXIT_FAILED: "FAILED", EXIT_FLAKY: "FLAKY"}[exit_code]
    print("", "=== testbench summary ===", *lines, f"RESULT: {name} (exit {exit_code}), report {report_dir}",
          sep="\n", flush=True)
    return exit_code


def main(argv=None):
    ap = argparse.ArgumentParser(prog="testbench")
    ap.add_argument("--workdir", type=pathlib.Path, default=hosts.default_workdir())
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("up")
    s.add_argument("fixtures", nargs="*")
    sub.add_parser("down")
    s = sub.add_parser("logs")
    s.add_argument("pc", help="fixture name (atlas-test) or displayed name (Test-Atlas)")
    s.add_argument("stream", nargs="?", default="events", choices=["input", "commands", "events"])
    s = sub.add_parser("client", help="one-shot: send one command to a running test client, print the reply")
    s.add_argument("command")
    s.add_argument("args", nargs="?", default="{}", help="JSON object of arguments")
    s = sub.add_parser("shot", help="screenshot of the running test client's main window (absolute PNG path)")
    s.add_argument("path", type=pathlib.Path)
    s.add_argument("--window", default="0", help="Qt window index, or 'stream'")
    s = sub.add_parser("run", help="run the scenario suite (pytest), report in testbench-reports/<date>_<time>/")
    s.add_argument("--suite", default="desktop", choices=["desktop"])
    s.add_argument("-k", dest="keyword", default=None, help="pytest -k expression (a scenario's name)")
    s.add_argument("--report-dir", default=None)
    s.add_argument("--rerun-failed-once", action="store_true",
                   help="rerun each failed scenario once (the release gate uses it); both results stay in the "
                        "report, a pass on the rerun is shown as a FLAKE")
    s.add_argument("--skip-passed", action="store_true",
                   help="leave out the scenarios that already passed on this exact code (passcache.py)")
    s.add_argument("--only", default=None, metavar="N,N",
                   help="only these scenarios, by number (16,20,23): the useful ones for a change (user's rule: never "
                        "the whole bench by habit; `select` lists those the changes since a release concern)")
    s.add_argument("--changed-since", default=None, metavar="REF",
                   help="only the scenarios that the changes since REF concern (selection.py); REF = a tag of "
                        "LavArtemis, or last-release (the last release tag of this channel)")
    s.add_argument("pytest_args", nargs="*", help="extra pytest arguments (after --)")
    s = sub.add_parser("shots", help="offscreen captures of the interface (no display needed), to compare with "
                                     "the prototype; never a release gate (see shots.py)")
    s.add_argument("out", type=pathlib.Path)
    s.add_argument("--screens", default=None, help="comma-separated screens (default: all)")
    s.add_argument("--themes", default="braise,affiche,ludique")
    s.add_argument("--inputs", default="mouse", help="comma-separated inputs: mouse, keys, pad")
    s.add_argument("--keep", action="store_true", help="leave the client and the fake PCs running")
    s.add_argument("--no-build", action="store_true", help="use the test client as it is, never rebuild it")
    s.add_argument("--covers", type=pathlib.Path, default=None,
                   help="folder of images + shots-data.json: the fake PCs take the prototype's data (kept out of "
                        "git, see shots.py)")
    s = sub.add_parser("select", help="print the scenarios that the changes since a release concern, run nothing")
    s.add_argument("since", nargs="?", default="last-release")
    sub.add_parser("mark-client-built", help="record the current sources as the ones the client exe was built "
                                             "from (after checking the newer mtimes are comment-only edits)")
    a = ap.parse_args(argv)
    if a.cmd == "run":
        sys.exit(run_suite(a.keyword, a.report_dir, a.rerun_failed_once, a.pytest_args, a.changed_since, a.only,
                           a.skip_passed))
    if a.cmd == "select":
        sys.exit(0 if _changed_targets(a.since) is not None else 1)
    if a.cmd == "shots":
        import shots
        sys.exit(shots.run(a.out, a.screens.split(",") if a.screens else None, a.themes.split(","),
                           a.inputs.split(","), keep=a.keep, build=not a.no_build, covers=a.covers))
    if a.cmd == "mark-client-built":
        import client
        client.mark_built()
        return
    if a.cmd in ("client", "shot"):
        import client
        c = client.Client(client.Channel(client.PipeTransport()))
        if a.cmd == "client":
            print(json.dumps(c.cmd(a.command, **json.loads(a.args))))
        else:
            w = a.window if a.window == "stream" else int(a.window)
            print(json.dumps(c.screenshot(a.path, w)))
        c.channel.t.close()
        return
    if a.cmd == "up":
        bad = [f for f in a.fixtures if f not in hosts.available_fixtures()]
        if bad:
            ap.error(f"unknown fixture(s) {bad}; available: {hosts.available_fixtures()}")
        for h in hosts.up(a.fixtures, a.workdir):
            print(f"{h.name}\tport {h.port}\tpid {h.pid if h.pid else '-'}\t{h.dir}")
    elif a.cmd == "down":
        hosts.down(a.workdir)
    else:
        pc = next((f for f in hosts.available_fixtures()
                   if a.pc in (f, hosts.load_fixture(f)["name"])), None)
        if pc is None:
            ap.error(f"unknown PC {a.pc!r}; available: {hosts.available_fixtures()}")
        f = a.workdir / pc / "testhost" / f"{a.stream}.jsonl"
        print(f.read_text(encoding="utf-8") if f.exists() else "", end="")


if __name__ == "__main__":
    main()
