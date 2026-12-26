"""Offline case selection only. Never start applications, type or call providers."""
import argparse
import json
from pathlib import Path


def load_cases():
    spec = json.loads(Path(__file__).with_name("web-rotation.json").read_text(encoding="utf-8"))
    rows = spec["cases"]
    if not rows or len({r["id"] for r in rows}) != len(rows) or len({r["task"] for r in rows}) != len(rows):
        raise ValueError("empty or duplicate test")
    for position, row in enumerate(rows):
        expected = "info" if position % 2 else "video"
        if (row["kind"] != expected or not row["task"].strip() or len(row["verify"]) < 3
                or not all(c.strip() for c in row["verify"])):
            raise ValueError(row["id"])
        row["task"] = spec["scope"] + row["task"] + spec["limits"]
    if len(rows) % 2:
        raise ValueError("require paired cases")
    return rows


def select(rows, submitted, count):
    """Count submitted cases, not launches, reservations, retries or only successful cases."""
    if submitted < 0 or not 1 <= count <= len(rows):
        raise ValueError("invalid offset or count")
    result = []
    for serial in range(submitted, submitted + count):
        cycle, offset = divmod(serial, len(rows))
        # Change the pairing between cycles. Keep a complete deck in each cycle.
        shift = 2 * (cycle % (len(rows) // 2)) if offset % 2 else 0
        result.append(rows[(offset + shift) % len(rows)])
    return result


def selftest(rows):
    ids = {row["id"] for row in rows}
    for n in range(len(rows) * 2):
        deck = select(rows, n * len(rows), len(rows))
        assert {row["id"] for row in deck} == ids
        assert [row["kind"] for row in deck] == ["video", "info"] * (len(rows) // 2)
    for n in range(len(rows) * 3):
        pair = select(rows, n, 2)
        assert pair[0] == select(rows, n, 1)[0]
        assert pair[1] == select(rows, n + 1, 1)[0]
        assert pair[0]["kind"] != pair[1]["kind"]
    assert select(rows, 0, 2)[1] != select(rows, len(rows), 2)[1]
    assert all(r.get("signedOutOnly") is True for r in rows if "Thích" in r["task"])
    for args in ((-1, 1), (0, 0), (0, len(rows) + 1)):
        try:
            select(rows, *args)
        except ValueError:
            continue
        raise AssertionError(args)
    print(f"OK {len(rows)} unique real web cases, alternating, no input or network")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--submitted", type=int)
    mode.add_argument("--selftest", action="store_true")
    parser.add_argument("--count", default=2, type=int)
    args = parser.parse_args()
    cases = load_cases()
    if args.selftest:
        selftest(cases)
    else:
        print(json.dumps(select(cases, args.submitted, args.count), ensure_ascii=False, indent=2))
