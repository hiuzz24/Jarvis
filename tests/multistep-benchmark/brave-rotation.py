"""Separate Brave Private Window arm. Derive from the original deck. No input, network or scoring."""
import argparse
import json
from pathlib import Path
import runpy

deck = runpy.run_path(str(Path(__file__).with_name("web-rotation.py")))
EDGE = "Microsoft Edge InPrivate"
BRAVE = "Brave Private"


def brave_cases():
    original = deck["load_cases"]()
    spec = json.loads(Path(__file__).with_name("web-rotation.json").read_text(encoding="utf-8"))
    scope = spec["scope"]
    if scope.count(EDGE) != 1 or len(original) != 16:
        raise ValueError("Check original scope and deck with Owner")
    brave = scope.replace(EDGE, BRAVE, 1)
    result = []
    for row, unscoped in zip(original, spec["cases"], strict=True):
        if row["task"] != scope + unscoped["task"] + spec["limits"]:
            raise ValueError(row["id"])
        variant = dict(row, task=brave + row["task"][len(scope):])
        if dict(variant, task=variant["task"].replace(BRAVE, EDGE, 1)) != row:
            raise ValueError("Only the browser in the scope may change")
        result.append(variant)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--submitted", type=int)
    mode.add_argument("--selftest", action="store_true")
    parser.add_argument("--count", default=2, type=int)
    args = parser.parse_args()
    rows = brave_cases()
    if args.selftest:
        deck["selftest"](rows)
        print("BRAVE_PRIVATE 16/16 unchanged tasks, limits and checks, scope only")
    else:
        print(json.dumps(deck["select"](rows, args.submitted, args.count), ensure_ascii=False, indent=2))
