"""Legal checks of a built APK (VAL-LEGAL-005, 009, 011, 012, 013, 014) and its licence texts. Run via scripts/check-apk-legal.sh."""
from __future__ import annotations

import fnmatch
import hashlib
import re
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TRADEMARK = re.compile(r"diplomac|дипломати", re.I)
TRACKING = ("com/google/android/gms/", "com/google/firebase/", "com/google/android/play/core/",
            "com/google/android/play/integrity/", "com/crashlytics/", "io/sentry/", "com/flurry/",
            "com/appsflyer/", "com/facebook/", "com/amplitude/", "com/mixpanel/")
IMAGE = re.compile(r"\.(webp|png|jpe?g|gif|svg)$", re.I)
TILE = re.compile(r"^assets/composeResources/[^/]+/files/maps/[a-z0-9]+/tiles/[AB]/\d+/\d+_\d+\.webp$")
OFL_ENTRY = "files/licenses/ebgaramond-OFL.txt"
LICENCE_ENTRIES = (("files/licenses/gpl-3.0.txt", "LICENSE", "GPL-3.0"),
                   ("files/licenses/agpl-3.0.txt", "LICENSES/AGPL-3.0-or-later.txt", "AGPL-3.0"))
GO_ENTRY = "files/licenses/go-LICENSE.txt"

failures: list[str] = []


def check(ok: bool, name: str, detail: str = "") -> None:
    print(f"{'PASS' if ok else 'FAIL'}  {name}{': ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


def main(apk: Path, bt: Path) -> int:
    z = zipfile.ZipFile(apk)
    names = z.namelist()

    badging = subprocess.run([bt / "aapt2", "dump", "badging", apk], check=True, capture_output=True, text=True).stdout
    labels = [l for l in badging.splitlines() if l.startswith(("application-label", "application:", "launchable-activity"))]
    check(bool(labels) and not any(TRADEMARK.search(l) for l in labels), "labels without Diplomacy/Дипломатия",
          " | ".join(l for l in labels if l.startswith("application-label")))

    perms = subprocess.run([bt / "aapt2", "dump", "permissions", apk], check=True, capture_output=True, text=True).stdout
    used = re.findall(r"uses-permission: name='([^']+)'", perms)
    check("android.permission.INTERNET" not in used, "no INTERNET permission", ", ".join(used) or "none")

    gojni = [n for n in names if re.match(r"lib/[^/]+/libgojni\.so$", n)]
    hits = {n: {w: z.read(n).lower().count(w) for w in (b"dumbbot", b"dipbots", b"<svg")} for n in gojni}
    check(len(gojni) == 2 and all(sum(h.values()) == 0 for h in hits.values()),
          "libgojni.so (both ABIs): 0 hits for dumbbot, dipbots, <svg",
          "; ".join(f"{n}: {dict((k.decode(), v) for k, v in h.items())}" for n, h in hits.items()))

    dex = [n for n in names if re.match(r"classes\d*\.dex$", n)]
    blob = b"".join(z.read(n) for n in dex)
    found = {p: blob.count(b"L" + p.encode()) for p in TRACKING}
    check(bool(dex) and not any(found.values()), "dex: no Play Services/Firebase/analytics classes",
          f"{len(dex)} dex files, " + ", ".join(f"{p}={c}" for p, c in found.items() if c) if any(found.values()) else f"{len(dex)} dex files, 0 hits")
    check(blob.lower().count(b"dumbbot") == 0, "dex: 0 hits for dumbbot")

    # Image resources: every drawable/mipmap must be named in THIRD_PARTY.md (library drawables);
    # every other image entry must be a mapgen tile.
    tp = (ROOT / "THIRD_PARTY.md").read_text()
    listed = [p for row in tp.splitlines() if "drawables" in row for p in re.findall(r"`([a-z0-9_*]+)`", row)]
    res_dump = subprocess.run([bt / "aapt2", "dump", "resources", apk], check=True, capture_output=True, text=True).stdout
    drawables, res_files, current = {}, set(), None
    for line in res_dump.splitlines():
        m = re.match(r"\s+resource 0x[0-9a-f]+ (\w+)/(\S+)", line)
        if m:
            current = m.group(2) if m.group(1) in ("drawable", "mipmap") else None
            continue
        f = re.search(r"\(file\) (\S+)", line)
        if f and current:
            drawables.setdefault(current, []).append(f.group(1))
            res_files.add(f.group(1))
    unlisted = sorted(d for d in drawables if not any(fnmatch.fnmatchcase(d, p) for p in listed))
    check(not unlisted, "every drawable/mipmap resource is listed in THIRD_PARTY.md",
          f"unlisted: {unlisted}" if unlisted else f"{len(drawables)} listed drawables: {sorted(drawables)}")
    images = [n for n in names if IMAGE.search(n)]
    other = [n for n in images if not TILE.match(n) and n not in res_files]
    tiles = [n for n in images if TILE.match(n)]
    check(not other, "every other image entry is a mapgen tile", f"unexplained: {other}" if other else f"{len(tiles)} tiles, 0 other images")

    svg_files = [p for p in (ROOT / "godip/variants").glob("*/svg/**/*") if p.is_file()] if (ROOT / "godip").is_dir() else []
    godip_hashes = {hashlib.sha256(p.read_bytes()).hexdigest() for p in svg_files}
    apk_hashes = {hashlib.sha256(z.read(n)).hexdigest() for n in names if not n.endswith("/")}
    matches = apk_hashes & godip_hashes
    check(bool(svg_files) and not matches, "no APK entry equals a godip variant art file (sha256)",
          f"{len(svg_files)} godip art files, {len(apk_hashes)} APK entries, {len(matches)} matches")

    fonts = sorted({n.rsplit("/", 1)[-1] for n in names if n.lower().endswith((".ttf", ".otf"))})
    font_rows = [l for l in tp.splitlines() if "OFL-1.1" in l]
    missing = [f for f in fonts if not any(f in l for l in font_rows)]
    check(bool(fonts) and not missing, "every APK font has an OFL-1.1 row in THIRD_PARTY.md", ", ".join(missing) or ", ".join(fonts))
    ofl = [n for n in names if n.endswith(OFL_ENTRY)]
    upstream = (ROOT / "third_party/fonts/ebgaramond/OFL.txt").read_bytes()
    check(len(ofl) == 1 and z.read(ofl[0]) == upstream, "APK ships the unmodified EB Garamond OFL.txt", ofl[0] if ofl else "missing")

    # GPLv3 'Appropriate Legal Notices': the licence texts of the code inside the APK.
    for entry, source, name in LICENCE_ENTRIES:
        found = [n for n in names if n.endswith(entry)]
        check(len(found) == 1 and z.read(found[0]) == (ROOT / source).read_bytes(),
              f"APK ships the unmodified {name} text ({source})", found[0] if found else "missing")
    go = [n for n in names if n.endswith(GO_ENTRY)]
    go_text = z.read(go[0]).decode() if len(go) == 1 else ""
    check(go_text.startswith("Copyright 2009 The Go Authors.") and "Redistribution and use in source and binary forms" in go_text,
          "APK ships the Go licence (BSD-3-Clause, Go runtime and x/mobile)", go[0] if go else "missing")

    print(f"\n{len(failures)} failed" if failures else "\nall checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1]), Path(sys.argv[2])))
