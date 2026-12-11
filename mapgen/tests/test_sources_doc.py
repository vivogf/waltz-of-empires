"""data-sources.md, fetch.SOURCES and THIRD_PARTY.md name the same files, URLs, sha256 and versions."""
from __future__ import annotations

from pathlib import Path

from mapgen.fetch import SOURCES

ROOT = Path(__file__).resolve().parents[2]


def _table_rows(text: str, header: str) -> list[list[str]]:
    lines = text.splitlines()
    start = lines.index(header)
    rows = []
    for line in lines[start + 2:]:
        if not line.startswith("|"):
            break
        rows.append([c.strip() for c in line.strip().strip("|").split(" | ")])
    return rows


def _doc_rows() -> dict[str, list[str]]:
    text = (ROOT / "mapgen" / "data-sources.md").read_text()
    rows = _table_rows(text, "| File | Version | URL | sha256 | Licence | Used for |")
    return {r[0].strip("`"): r for r in rows}


def test_every_source_has_a_version():
    for name, src in SOURCES.items():
        assert src.version, name


def test_data_sources_table_matches_fetch_sources():
    rows = _doc_rows()
    assert set(rows) == set(SOURCES)
    for name, src in SOURCES.items():
        _, version, url, sha, *_ = rows[name]
        assert version == src.version, name
        assert url.split(" ")[0] == src.url, name
        assert sha.strip("`") == src.sha256, name


def test_third_party_map_data_rows_carry_the_source_versions():
    text = (ROOT / "THIRD_PARTY.md").read_text()
    rows = _table_rows(text, "| Data set | Version | Licence | Source | Where | Attribution |")
    for name, src in SOURCES.items():
        base = src.url.split("?")[0]
        matching = [r for r in rows if base in r[3]]
        assert len(matching) == 1, f"{name}: {len(matching)} THIRD_PARTY.md rows with source {base}"
        assert matching[0][1] == src.version, f"{name}: THIRD_PARTY.md version {matching[0][1]!r} != {src.version!r}"
