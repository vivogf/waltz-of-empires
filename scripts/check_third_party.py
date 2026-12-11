"""Audit THIRD_PARTY.md and the legal invariants of the source tree (VAL-LEGAL-001..014).

Run through scripts/check-third-party.sh. Prints one line per check and exits 1 on any failure.
Never reads the clean-room bot files: the DumbBot search covers only core/ and android/.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import tomllib
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "android"
GRADLE_CACHE = Path.home() / ".gradle/caches/modules-2/files-2.1"
POM_CACHE = Path.home() / ".cache/greatpowers-poms"
MAVEN_REPOS = ("https://dl.google.com/android/maven2", "https://repo1.maven.org/maven2")
SKIP_DIRS = {"build", ".gradle", ".kotlin", "bin", ".git"}

# VAL-LEGAL-007: the only licences allowed in THIRD_PARTY.md (normalised tokens).
ALLOWED = {
    "GPL-3.0", "GPL-3.0-only", "GPL-3.0-or-later", "AGPL-3.0", "AGPL-3.0-only", "AGPL-3.0-or-later",
    "LGPL", "LGPL-2.1", "LGPL-3.0", "Apache-2.0", "MIT", "MIT-CMU",
    "BSD-2-Clause", "BSD-3-Clause", "ISC", "MPL-2.0", "OFL-1.1", "Unicode", "Public domain", "CC0-1.0",
    "CC-BY-4.0", "CC-BY-SA-4.0",
}
FORBIDDEN_WORDS = re.compile(r"non-commercial|proprietary|GPL-2\.0-only|CC-BY-NC|unknown", re.I)
TRACKING_GROUPS = ("com.google.android.gms", "com.google.firebase", "com.google.android.play", "com.crashlytics",
                   "io.sentry", "com.flurry", "com.appsflyer", "com.facebook", "com.amplitude", "com.mixpanel")
# Strings that may name the trademark: licence/attribution body text and the disclaimer (VAL-LEGAL-009).
TRADEMARK_BODY_KEYS = {"authors_licences", "authors_vdip", "authors_disclaimer"}

failures: list[str] = []


def check(ok: bool, name: str, detail: str = "") -> None:
    print(f"{'PASS' if ok else 'FAIL'}  {name}{': ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


def walk(root: Path):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for f in filenames:
            yield Path(dirpath) / f


# ---------- THIRD_PARTY.md tables ----------

def tables(text: str) -> list[tuple[str, list[str], list[list[str]]]]:
    out, section, lines, i = [], "", text.splitlines(), 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("## "):
            section = line[3:]
        if line.startswith("|") and i + 1 < len(lines) and re.match(r"^\|(-+\|)+$", lines[i + 1]):
            header = [c.strip() for c in line.strip().strip("|").split(" | ")]
            rows, i = [], i + 2
            while i < len(lines) and lines[i].startswith("|"):
                rows.append([c.strip() for c in lines[i].strip().strip("|").split(" | ")])
                i += 1
            out.append((section, header, rows))
            continue
        i += 1
    return out


def licence_tokens(cell: str) -> list[str]:
    s = re.sub(r"\([^)]*\)", "", cell)  # explanations and URLs in brackets
    s = s.replace("SIL Open Font License 1.1", "OFL-1.1")
    return [t.strip() for t in re.split(r"\s*/\s*|\s+OR\s+|,", s) if t.strip()]


def normalise_pom_licence(name: str, url: str) -> str:
    n = f"{name} {url}".lower()
    if "apache" in n:
        return "Apache-2.0"
    if "mit" in n.split() or "/mit" in n:
        return "MIT"
    if "bsd" in n:
        return "BSD-3-Clause" if "3" in n or "new" in n else "BSD-2-Clause"
    return name.strip() or "unknown"


def check_tables(tp: str, tbls) -> None:
    bad = []
    for section, header, rows in tbls:
        for col in ("Version", "Licence", "Source"):
            if col not in header:
                bad.append(f"[{section}] no {col} column")
        if "Source" not in header or "Licence" not in header or "Version" not in header:
            continue
        si, li, vi = header.index("Source"), header.index("Licence"), header.index("Version")
        for r in rows:
            if len(r) != len(header):
                bad.append(f"[{section}] {r[0]}: {len(r)} cells, header has {len(header)}")
                continue
            if not re.search(r"https://[^\s/]+\.[^\s/]+/\S+", r[si]):
                bad.append(f"[{section}] {r[0]}: Source lacks a full https URL")
            if not r[vi]:
                bad.append(f"[{section}] {r[0]}: empty Version")
            toks = licence_tokens(r[li])
            if not toks or FORBIDDEN_WORDS.search(r[li]) or any(t not in ALLOWED for t in toks):
                bad.append(f"[{section}] {r[0]}: licence {r[li]!r} not in the allowed set")
    check(not bad, "THIRD_PARTY.md tables: Version/Licence/Source columns, https URL per row, allowed licences",
          "; ".join(bad) or f"{sum(len(t[2]) for t in tbls)} rows in {len(tbls)} tables")


# ---------- Gradle runtime classpath ----------

def resolved_coordinates() -> set[tuple[str, str, str]]:
    path = os.environ.get("RRC_FILE")
    if path:
        text = Path(path).read_text()
    else:
        text = subprocess.run(
            ["./gradlew", "--console=plain", "--max-workers=4", "-q", ":androidApp:dependencies",
             "--configuration", "releaseRuntimeClasspath"],
            cwd=ANDROID, check=True, capture_output=True, text=True).stdout
    coords = set()
    for line in text.splitlines():
        if line.rstrip().endswith(("(c)", "(n)")):
            continue
        m = re.search(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::([\w.\-]+))?(?: -> ([\w.\-]+))?", line)
        if m and not line.strip().startswith("+--- project") and m.group(1) != "project":
            g, a, v, forced = m.groups()
            if v or forced:
                coords.add((g, a, forced or v))
    return coords


def pom_file(g: str, a: str, v: str) -> Path | None:
    """The artifact's POM from the Gradle cache, else downloaded once from its Maven repository.

    Gradle prefers Gradle Module Metadata and often never downloads the POM, which holds the licence."""
    poms = list((GRADLE_CACHE / g / a / v).glob(f"*/{a}-{v}.pom"))
    if poms:
        return poms[0]
    cached = POM_CACHE / g / f"{a}-{v}.pom"
    if cached.is_file():
        return cached
    rel = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
    for repo in MAVEN_REPOS:
        try:
            with urllib.request.urlopen(f"{repo}/{rel}", timeout=60) as r:
                data = r.read()
        except OSError:
            continue
        cached.parent.mkdir(parents=True, exist_ok=True)
        cached.write_bytes(data)
        return cached
    return None


def pom_licences(g: str, a: str, v: str, depth: int = 0) -> list[str]:
    pom = pom_file(g, a, v)
    if pom is None or depth > 5:
        return []
    root = ET.parse(pom).getroot()
    ns = {"m": root.tag.split("}")[0].strip("{")} if root.tag.startswith("{") else {"m": ""}
    q = (lambda p: p.replace("m:", "")) if not ns["m"] else (lambda p: p)
    lic = [normalise_pom_licence(l.findtext(q("m:name"), "", ns), l.findtext(q("m:url"), "", ns))
           for l in root.findall(q("m:licenses/m:license"), ns)]
    if lic:
        return lic
    parent = root.find(q("m:parent"), ns)
    if parent is not None:
        return pom_licences(parent.findtext(q("m:groupId"), "", ns), parent.findtext(q("m:artifactId"), "", ns),
                            parent.findtext(q("m:version"), "", ns), depth + 1)
    return []


def check_gradle(tbls) -> None:
    runtime = [t for t in tbls if t[0].startswith("Android runtime libraries")]
    if not runtime:
        check(False, "Gradle runtime deps", "no 'Android runtime libraries' table")
        return
    header, rows = runtime[0][1], runtime[0][2]
    gi, vi, li = header.index("Maven groups"), header.index("Version"), header.index("Licence")
    by_group = {}
    for r in rows:
        for g in re.findall(r"`([^`]+)`", r[gi]):
            by_group[g] = r
    coords = resolved_coordinates()
    if not coords:
        source = os.environ.get("RRC_FILE") or "./gradlew :androidApp:dependencies"
        check(False, "releaseRuntimeClasspath resolves to at least one artifact",
              f"0 artifacts parsed from {source}; expected '+--- group:artifact:version' lines")
        return
    groups = sorted({g for g, _, _ in coords})
    missing = [g for g in groups if g not in by_group]
    check(not missing, "every releaseRuntimeClasspath group has a THIRD_PARTY.md row",
          ", ".join(missing) or f"{len(groups)} groups, {len(coords)} artifacts")
    vbad = sorted(f"{g}:{a}:{v}" for g, a, v in coords if g in by_group and v not in by_group[g][vi])
    check(not vbad, "every resolved version appears in its row", ", ".join(vbad) or "ok")
    lbad, nopom = [], []
    for g, a, v in sorted(coords):
        if g not in by_group:
            continue
        lic = pom_licences(g, a, v)
        if not lic:
            if not a.endswith("-bom"):
                nopom.append(f"{g}:{a}:{v}")
            continue
        if not set(lic) <= set(licence_tokens(by_group[g][li])):
            lbad.append(f"{g}:{a}:{v} POM {lic} vs row {by_group[g][li]}")
    check(not lbad and not nopom, "POM licence of every runtime artifact equals its row",
          "; ".join(lbad + [f"no POM licence: {x}" for x in nopom]) or f"{len(coords)} POMs checked")
    tracking = [g for g in groups if g.startswith(TRACKING_GROUPS)]
    check(not tracking, "no Play Services/Firebase/analytics group in releaseRuntimeClasspath", ", ".join(tracking) or "0 hits")


# ---------- Go ----------

def go_env() -> dict:
    return {**os.environ, "GOFLAGS": "-buildvcs=false", "GOTOOLCHAIN": "local"}


def check_go(tp: str, tbls) -> None:
    out = subprocess.run(["go", "list", "-deps", "-f", "{{with .Module}}{{.Path}}{{end}}", "."],
                         cwd=ROOT / "core", check=True, capture_output=True, text=True, env=go_env()).stdout
    mods = sorted(set(out.split()) - {"greatpowers/core"})
    go_tbl = [t for t in tbls if t[0].startswith("Go code linked")]
    cells = " ".join(r[0] for r in go_tbl[0][2]) if go_tbl else ""
    missing = [m for m in mods + ["golang.org/x/mobile"] if f"`{m}`" not in cells and m not in cells]
    if "Go runtime and standard library" not in cells:
        missing.append("Go runtime and standard library")
    check(not missing, "every linked Go module has a row", ", ".join(missing) or ", ".join(mods + ["golang.org/x/mobile", "Go runtime"]))
    godip = [r for r in go_tbl[0][2] if "zond/godip" in r[0]] if go_tbl else []
    check(bool(godip) and "cd24442" in godip[0][1] and godip[0][2] == "GPL-3.0", "godip row: GPL-3.0 at cd24442")
    deps = subprocess.run(["go", "list", "-deps", "./..."], cwd=ROOT / "core", check=True,
                          capture_output=True, text=True, env=go_env()).stdout
    check("dipbots" not in deps, "core: go list -deps ./... has no dipbots package")


# ---------- mapgen and build tools ----------

def check_build_tools(tbls) -> None:
    py = tomllib.loads((ROOT / "mapgen/pyproject.toml").read_text())
    deps = py["project"]["dependencies"] + sum(py.get("dependency-groups", {}).values(), [])
    names = [re.split(r"[<>=!~\[ ;]", d, maxsplit=1)[0].lower() for d in deps]
    tool_tbl = [t for t in tbls if t[0].startswith("Build tools")]
    pkgs = [r[0].split()[0].lower() for r in tool_tbl[0][2]] if tool_tbl else []
    first_cells = " ".join(r[0] for r in tool_tbl[0][2]).lower() if tool_tbl else ""
    missing = [n for n in names if n not in pkgs] + [t for t in ("resvg", "gomobile", "gobind") if t not in first_cells]
    check(not missing, "build tools: every mapgen dependency, resvg and gomobile/gobind have a row",
          ", ".join(missing) or ", ".join(names))


# ---------- fonts, map.json attributions ----------

def check_fonts_and_data(tp: str, tbls) -> None:
    fonts = sorted(p.name for p in walk(ANDROID) if p.suffix.lower() in (".ttf", ".otf"))
    font_tbl = [t for t in tbls if t[0] == "Fonts"]
    rows = font_tbl[0][2] if font_tbl else []
    missing = [f for f in fonts if not any(f in r[0] and "OFL-1.1" in r[2] for r in rows)]
    check(bool(fonts) and not missing, "every bundled font has an OFL-1.1 row", ", ".join(missing) or ", ".join(fonts))
    upstream = ROOT / "third_party/fonts/ebgaramond/OFL.txt"
    shipped = ANDROID / "shared/src/commonMain/composeResources/files/licenses/ebgaramond-OFL.txt"
    holders = upstream.read_text().splitlines()[:2]
    check(shipped.is_file() and shipped.read_bytes() == upstream.read_bytes(),
          "unmodified EB Garamond OFL.txt ships as a compose resource")
    check(all(h.removeprefix("Copyright ").split(" (")[0] in tp for h in holders) and
          "EBGaramond12/tree/106a4a6d377987459ae5e68673a4570f13b957fb" in tp,
          "EB Garamond row names both copyright holders and the pinned upstream tree")
    attrs = set()
    import json
    for p in sorted((ANDROID / "shared/src/commonMain/composeResources/files/maps").glob("*/map.json")):
        attrs.update(json.loads(p.read_text()).get("attribution", []))
    missing = sorted(a for a in attrs if f'"{a}"' not in tp)
    check(bool(attrs) and not missing, "every map.json attribution string is quoted in a THIRD_PARTY.md row",
          "; ".join(missing) or f"{len(attrs)} strings")
    for name in ("Natural Earth 1:10m", "Natural Earth II", "ETOPO 2022"):
        check(name in tp, f"geodata row: {name}")


# ---------- LICENSE, SOURCE_URL, names, clean room, manifest ----------

def check_repo(tp: str, tbls) -> None:
    lic = (ROOT / "LICENSE").read_text() if (ROOT / "LICENSE").is_file() else ""
    canon = (ROOT / "third_party/godip/LICENSE").read_text()
    norm = lambda s: " ".join(s.split())
    check(lic.lstrip().startswith("GNU GENERAL PUBLIC LICENSE") and "Version 3, 29 June 2007" in lic[:200]
          and norm(lic) == norm(canon), "LICENSE is the full GPL-3.0 text (equals third_party/godip/LICENSE)")

    defs = [(p, i + 1, l) for p in walk(ANDROID) if p.suffix in (".kt", ".kts", ".java", ".xml")
            for i, l in enumerate(p.read_text(errors="replace").splitlines()) if "SOURCE_URL =" in l]
    check(len(defs) == 1, "SOURCE_URL is defined exactly once in android/", "; ".join(f"{p.relative_to(ROOT)}:{n}" for p, n, _ in defs))
    if defs:
        url = re.search(r'"(https://[^"]+)"', defs[0][2])
        app = [t for t in tbls if t[0] == "The app"]
        check(bool(url) and bool(app) and app[0][2][0][3] == url.group(1),
              "THIRD_PARTY.md 'The app' Source equals SOURCE_URL", url.group(1) if url else "no https value")

    hits = [str(p.relative_to(ROOT)) for d in ("core", "android") for p in walk(ROOT / d)
            if p.is_file() and b"dumbbot" in p.read_bytes().lower()]
    check(not hits, "no 'dumbbot' in core/ or android/ (comments and tests included)", ", ".join(hits) or "0 hits")

    pat = re.compile(r"diplomac|дипломати", re.I)
    bad = []
    for p in walk(ANDROID):
        if p.name != "strings.xml":
            continue
        for s in ET.parse(p).getroot().iter("string"):
            if pat.search("".join(s.itertext())) and s.get("name") not in TRADEMARK_BODY_KEYS:
                bad.append(f"{p.relative_to(ROOT)}:{s.get('name')}")
    check(not bad, "'Diplomacy'/'Дипломатия' only in licence and disclaimer body strings", ", ".join(bad) or "ok")

    manifests = [p for p in walk(ANDROID) if p.name == "AndroidManifest.xml" and "/src/main/" in str(p)]
    internet = [str(p.relative_to(ROOT)) for p in manifests if re.search(r'<uses-permission[^>]+INTERNET', p.read_text())]
    check(not internet, "no INTERNET permission in the app manifests", ", ".join(internet) or f"{len(manifests)} manifests")

    art = [str(p.relative_to(ROOT)) for d in ("android/androidApp/src/main", "android/shared/src/commonMain")
           for p in walk(ROOT / d) if p.suffix.lower() in (".png", ".jpg", ".svg", ".gif")]
    check(not art, "no image files outside the generated map tiles", ", ".join(art) or "0 files")


def main() -> int:
    tp = (ROOT / "THIRD_PARTY.md").read_text()
    tbls = tables(tp)
    check_repo(tp, tbls)
    check_tables(tp, tbls)
    check_go(tp, tbls)
    check_build_tools(tbls)
    check_fonts_and_data(tp, tbls)
    check_gradle(tbls)
    print(f"\n{len(failures)} failed" if failures else "\nall checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
