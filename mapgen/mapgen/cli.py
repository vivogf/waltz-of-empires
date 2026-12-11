"""Command line: `uv run mapgen fetch | graph <variant> | build <variant>`."""
from __future__ import annotations

import argparse
import sys

from mapgen import paths


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="mapgen")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("fetch", help="download the input data into .cache and check sha256")
    g = sub.add_parser("graph", help="dump the engine graph to out/<variant>/graph.json")
    g.add_argument("variant")
    b = sub.add_parser("build", help="geometry + VERIFY gate + anchors + map.json + tile export")
    b.add_argument("variant")
    b.add_argument("--spec", help="spec.yaml to use instead of maps/<variant>/spec.yaml")
    b.add_argument("--graph", help="graph.json to use instead of a fresh graphdump")
    b.add_argument("--no-export", action="store_true", help="write map.json and tiles only to out/<variant>/")
    b.add_argument("--no-tiles", action="store_true", help="skip the tile bake (map.json only)")
    a = ap.parse_args(argv)
    if a.cmd == "fetch":
        from mapgen.fetch import fetch_all

        fetch_all()
        return 0
    if a.cmd == "graph":
        from mapgen.graph import dump

        gr = dump(a.variant, paths.out_dir(a.variant) / "graph.json")
        print(f"{gr.path} sha256 {gr.raw_sha256} nodes {len(gr.nodes)} edges {len(gr.edges)}")
        return 0
    from mapgen.build import main_build

    return main_build(a.variant, a.spec, a.graph, not a.no_export, not a.no_tiles)


if __name__ == "__main__":
    sys.exit(main())
