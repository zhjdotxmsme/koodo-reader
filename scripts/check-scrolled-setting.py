#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Check that the reader's scroll/paged setting reaches the Foliate engine.

The engine is asked for its own state, so the answer is the engine's and not a
guess: the reader's setting must arrive as the renderer's `flow` attribute, and
the engine's `scrolled` must follow it.

Usage: python scripts/check-scrolled-setting.py <serial>
Exit code: 0 = the setting reaches the engine in both directions.

Note on the edit: the preferences file belongs to the app, so only `run-as`
may touch it — and `run-as` rebuilds its argument list as a shell command
line, where a bare `>` would be read as a redirection. The sed expression
therefore avoids `>` entirely and matches the value with a wildcard.
"""
import os
import re
import subprocess
import sys
import time

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

ADB = os.environ.get(
    "ADB",
    r"C:\Users\54389\AppData\Local\Android\Sdk\platform-tools\adb.exe",
)
PREFS = "shared_prefs/reader.xml"
PACKAGE = "com.koodoreader.reader"


def sh(*args):
    result = subprocess.run(
        [ADB, "-s", SERIAL] + list(args),
        capture_output=True,
        text=True,
        errors="replace",
    )
    return result.stdout or ""


def set_scrolled(value):
    """Flip the reader's scroll setting in its own preferences file."""
    sh("shell", "am", "force-stop", PACKAGE)
    time.sleep(1.5)
    # No `>` in the expression: `run-as` would read it as a redirection.
    sh(
        "shell",
        "run-as",
        PACKAGE,
        "sed",
        "-i",
        "s/scrolled.\\{1\\}\\(true\\|false\\)/scrolled\\x3E%s/" % value,
        PREFS,
    )


def read_scrolled():
    prefs = sh("shell", "run-as", PACKAGE, "cat", PREFS)
    match = re.search(r'scrolled">(\w+)', prefs)
    return match.group(1) if match else None


def engine_state():
    """The engine's own flow state, from the host's log line."""
    log = sh("logcat", "-d")
    matches = re.findall(r"Foliate: renderer (.*)", log)
    return matches[-1] if matches else None


def open_a_book():
    """Open the first book on the shelf."""
    sh("shell", "monkey", "-p", PACKAGE, "-c",
       "android.intent.category.LAUNCHER", "1")
    time.sleep(12)
    sh("shell", "input", "tap", "366", "1026")
    time.sleep(26)


def main():
    global SERIAL
    SERIAL = sys.argv[1] if len(sys.argv) > 1 else "CYKRYX89XO6TAIGM"

    results = {}
    for setting in ("false", "true"):
        set_scrolled(setting)
        actual = read_scrolled()
        print("--- reader setting scrolled=%s (prefs now %s) ---" % (setting, actual))
        sh("logcat", "-c")
        open_a_book()
        state = engine_state()
        print("    engine: %s" % state)
        results[setting] = state or ""

    paginated = results.get("false", "")
    scrolled = results.get("true", "")
    print()
    ok_paged = "flow=paginated" in paginated and "scrolled=false" in paginated
    ok_scroll = "flow=scrolled" in scrolled and "scrolled=true" in scrolled
    if ok_paged and ok_scroll:
        print("VERDICT: the setting reaches the engine in both directions")
        return 0
    print("VERDICT: the setting did NOT reach the engine correctly")
    return 1


if __name__ == "__main__":
    sys.exit(main())
