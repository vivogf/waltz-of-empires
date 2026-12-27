"""Legal checks of a built APK (VAL-LEGAL-005, 009, 011, 012, 013, 014) and its licence texts. Run via scripts/check-apk-legal.sh."""
from __future__ import annotations

import argparse
import fnmatch
import hashlib
import re
import subprocess
import sys
import zipfile
from dataclasses import dataclass, field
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
SOUNDTRACK_NOTICE_DIR = ROOT / "android/shared/src/commonMain/composeResources/files/licenses"
SOUNDTRACK_NOTICES = ("AUDIO-NOTICE.txt", "AUDIO-NOTICE-SCOPE.txt")
PLAY_PACKAGE = "com.waltzofempires"
PLAY_LABEL = "Waltz of Empires"
PLAY_RECEIVER_PERMISSION = PLAY_PACKAGE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
ANDROID_NS = "http://schemas.android.com/apk/res/android:"

failures: list[str] = []


def check(ok: bool, name: str, detail: str = "") -> None:
    print(f"{'PASS' if ok else 'FAIL'}  {name}{': ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


@dataclass
class Element:
    tag: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list[Element] = field(default_factory=list)


def dump_xmltree(aapt: Path, apk: Path, name: str) -> Element:
    data = subprocess.run([aapt, "dump", "xmltree", apk, "--file", name],
                          check=True, capture_output=True, text=True).stdout
    root = Element("")
    levels = [(-1, root)]
    for line in data.splitlines():
        value = line.lstrip()
        if value.startswith("E: "):
            indent = len(line) - len(value)
            while levels[-1][0] >= indent:
                levels.pop()
            child = Element(value.split()[1])
            levels[-1][1].children.append(child)
            levels.append((indent, child))
        elif value.startswith("A: "):
            match = re.fullmatch(r"A: ([^=()\s]+)(?:\(0x[0-9a-f]+\))?=(.+)", value)
            if not match or len(levels) == 1:
                raise ValueError(f"invalid attribute in {name}")
            key, raw = match.groups()
            if key.startswith(ANDROID_NS):
                key = "android:" + key.removeprefix(ANDROID_NS)
            quoted = re.fullmatch(r'"([^"\\]*)"(?: \(Raw: ".*"\))?', raw)
            attrs = levels[-1][1].attrs
            if key in attrs:
                raise ValueError(f"duplicate attribute in {name}")
            attrs[key] = quoted.group(1) if quoted else raw
        elif value.startswith("C: "):
            levels[-1][1].children.append(Element(value))
    if len(root.children) != 1:
        raise ValueError(f"expected one root element in {name}")
    return root.children[0]


def network_xml_files(resources: str, ref: str) -> set[str]:
    if not re.fullmatch(r"@0x[0-9a-f]{8}", ref):
        return set()
    paths = set()
    active = False
    for line in resources.splitlines():
        entry = re.match(r"\s+resource (0x[0-9a-f]+) (\S+)", line)
        if entry:
            if active:
                break
            active = entry.group(1) == ref[1:] and entry.group(2).startswith("xml/")
        elif active and line.strip():
            match = re.fullmatch(r"\s+\([^)]*\) \(file\) (res/\S+) type=XML\s*", line)
            if not match:
                return set()
            paths.add(match.group(1))
    return paths


def check_play_friends(aapt: Path, apk: Path, badging: str, used: list[str], resources: str) -> None:
    manifest = dump_xmltree(aapt, apk, "AndroidManifest.xml")
    apps = [item for item in manifest.children if item.tag == "application"]
    app = apps[0] if len(apps) == 1 else Element("")
    check(manifest.tag == "manifest" and manifest.attrs.get("package") == PLAY_PACKAGE,
          "Play package com.waltzofempires")
    labels = re.findall(r"^application-label(-[^:]+)?:'([^']*)'\s*$", badging, re.M)
    by_locale = dict(labels)
    launcher_labels = re.findall(r"^launchable-activity:.*?\blabel='([^']*)'", badging, re.M)
    check(by_locale.get("") == by_locale.get("-ru") == PLAY_LABEL and
          all(label == PLAY_LABEL for locale, label in labels if re.match(r"^-(en|ru)(?:[-_]|$)", locale)) and
          all(label in ("", PLAY_LABEL) for label in launcher_labels),
          "Play app labels Waltz of Empires in English and Russian")

    expected = sorted(["android.permission.INTERNET", "android.permission.CAMERA", PLAY_RECEIVER_PERMISSION])
    permissions = [item.attrs.get("android:name", "") for item in manifest.children if item.tag.startswith("uses-permission")]
    declared = [(item.tag, item.attrs.get("android:name"), item.attrs.get("android:protectionLevel"))
                for item in manifest.children if item.tag.startswith("permission")]
    check(sorted(used) == sorted(permissions) == expected and declared == [("permission", PLAY_RECEIVER_PERMISSION, "0x00000002")],
          "only Play INTERNET, CAMERA and its own signature receiver permission")
    cameras = [item for item in manifest.children if item.tag == "uses-feature" and item.attrs.get("android:name", "").startswith("android.hardware.camera")]
    check(any(item.attrs.get("android:name") == "android.hardware.camera" for item in cameras) and
          all(item.attrs.get("android:required") == "false" for item in cameras) and
          not re.search(r"uses-(?:implied-)?feature: name='android\.hardware\.camera", badging),
          "camera hardware is optional")

    check(app.tag == "application" and app.attrs.get("android:debuggable", "false") == "false" and
          not any(item.tag == "profileable" for item in app.children), "Play app is non-debuggable with profiling disabled")
    paths = network_xml_files(resources, app.attrs.get("android:networkSecurityConfig", ""))
    expected_network = Element("network-security-config", children=[Element("base-config", {"cleartextTrafficPermitted": "false"}, [
        Element("trust-anchors", children=[Element("certificates", {"src": "system"})]),
    ])])
    check(app.attrs.get("android:usesCleartextTraffic") == "false" and bool(paths) and
          all(dump_xmltree(aapt, apk, name) == expected_network for name in sorted(paths)),
          "Play network configuration blocks HTTP and trusts only system roots in every qualifier")


def check_soundtrack_notices(apk: zipfile.ZipFile) -> None:
    for name in SOUNDTRACK_NOTICES:
        entry_suffix = f"/files/licenses/{name}"
        found = [entry for entry in apk.namelist() if entry.endswith(entry_suffix)]
        expected = (SOUNDTRACK_NOTICE_DIR / name).read_bytes()
        check(len(found) == 1 and apk.read(found[0]) == expected,
              f"APK ships the unmodified historical soundtrack text ({name})",
              found[0] if len(found) == 1 else f"{len(found)} copies")


def main(apk: Path, bt: Path, play_friends: bool = False) -> int:
    z = zipfile.ZipFile(apk)
    names = z.namelist()

    badging = subprocess.run([bt / "aapt2", "dump", "badging", apk], check=True, capture_output=True, text=True).stdout
    labels = [l for l in badging.splitlines() if l.startswith(("application-label", "application:", "launchable-activity"))]
    check(bool(labels) and not any(TRADEMARK.search(l) for l in labels), "labels without Diplomacy/Дипломатия",
          " | ".join(l for l in labels if l.startswith("application-label")))

    perms = subprocess.run([bt / "aapt2", "dump", "permissions", apk], check=True, capture_output=True, text=True).stdout
    used = re.findall(r"uses-permission: name='([^']+)'", perms)
    if not play_friends:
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
    if play_friends:
        try:
            check_play_friends(bt / "aapt2", apk, badging, used, res_dump)
        except (ValueError, subprocess.CalledProcessError):
            check(False, "compiled Play manifest or network configuration could not be read")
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
    art_detail = (
        f"{len(svg_files)} godip art files, {len(apk_hashes)} APK entries, {len(matches)} matches"
        if svg_files else "missing local godip reference art; see docs/DEVELOPMENT.md#apk-audit"
    )
    check(bool(svg_files) and not matches, "no APK entry equals a godip variant art file (sha256)", art_detail)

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

    check_soundtrack_notices(z)

    print(f"\n{len(failures)} failed" if failures else "\nall checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--play-friends", action="store_true", help="require the exact networked Play release manifest")
    parser.add_argument("apk", type=Path)
    parser.add_argument("build_tools", type=Path)
    args = parser.parse_args()
    sys.exit(main(args.apk, args.build_tools, args.play_friends))
