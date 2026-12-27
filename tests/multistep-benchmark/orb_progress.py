"""Single writer for one Orb trial. Progress never counts as a terminal receipt."""
import json
from pathlib import Path
import re


def _folder(evidence, case):
    if not re.fullmatch(r"[a-z][a-z0-9_-]{0,39}", case):
        raise ValueError("Invalid case identifier")
    return Path(evidence) / (case + "-progress")


class ProgressWriter:
    """Keep completed checkpoints immutable for readers with open Windows handles."""

    def __init__(self, evidence, case):
        self._folder = _folder(evidence, case)
        self._folder.mkdir()  # A second producer or reuse of an old trial is an error.
        self._ordinal = 0
        self._previous = None

    def publish(self, snapshot):
        payload = json.dumps(snapshot, ensure_ascii=False, allow_nan=False).encode("utf-8")
        if payload == self._previous:
            return
        ordinal = self._ordinal + 1
        pending = self._folder / f"{ordinal:08d}.tmp"
        with pending.open("xb") as file:
            file.write(payload)
        # Publish only after close. Never touch an earlier .json, even during cleanup.
        pending.rename(pending.with_suffix(".json"))
        self._ordinal = ordinal
        self._previous = payload


def latest_progress(evidence, case):
    """Return the last published checkpoint. Propagate read errors; never infer success."""
    folder = _folder(evidence, case)
    try:
        committed = (p for p in folder.iterdir() if re.fullmatch(r"[0-9]{8}\.json", p.name))
        latest = max(committed, default=None, key=lambda p: p.name)
    except FileNotFoundError:
        return None
    if latest is None:
        return None
    return json.loads(latest.read_text(encoding="utf-8"))
