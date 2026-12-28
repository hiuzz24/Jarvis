"""Offline contract checks. No desktop input, cloud, or database."""
import ast
import hashlib
import json
import os
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from orb_desktop import Laptop, require_g4, sole_panel
from orb_prepare import HERE, STOP, read, web_case, windows_case, once
from orb_batch import command, latest, run
from orb_case import query


WIN = runpy.run_path(str(HERE / "windows-bench.py"))


def checksum(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


class TrialContracts(unittest.TestCase):
    def test_original_decks_and_oracles(self):
        # 363ffbb reference. New result collection must not move the goalposts.
        for name, signature in {
            "windows-cases.json": "367741f7cec7c743dbe246685f390c8e68f8ec968ab90bfbcbcb51f33d1cf1e2",
            "web-rotation.json": "47148c5ea96e310edf0a540737efe3e362d1190be28b4b0961935181c49be141",
        }.items():
            self.assertEqual(checksum(read(HERE / name)), signature)
        for script, hashes in {
            "windows-bench.py": {
                "meets": "b311c291ebc99a5a627dda00797418183dc46b6c38a7ea6366a99d8213514228",
                "judge": "3f832f41786c808a5a956a0c7eea99b8cbed4d68e146a9aa46870e6b68518045",
                "score": "c1d45e6ad1d99ec9b9f7e11cedc5c369f7e2e4b608a0acc539f08850fcba4177",
            },
            "stop-bench.py": {
                "ok": "5951cfa340c369d9a3c2a2c4f918dac9e7f20257724458419672a2bee83bdec9",
                "grade": "464e104debd2233dd4d68b404cb82f51d9842ac0cebc028c01e655a83e143b05",
                "decide": "8ca45d363a68b04959a9580197aa8a5f06a55a123716ecae71ef7be8c219fe98",
            }
        }.items():
            text = read(HERE / script)
            bodies = {fn.name: ast.get_source_segment(text, fn) for fn in ast.parse(text).body
                      if isinstance(fn, ast.FunctionDef)}
            for name, signature in hashes.items():
                self.assertEqual(checksum(bodies[name]), signature)

    def test_both_g4_flags_and_stub_credential(self):
        for arm, value, other in [("on", "true", "off"), ("off", "false", "on")]:
            base = ("$env:NEXA_NATIVE_MULTISTEP='" + value + "'\n-Dnexa.native.multistep=" + value +
                    "\n-Dnexa.candidate.block-cloud-model=true\n-Dnexa.candidate.stub-model.url=" +
                    "http://127.0.0.1:18399/chat/completions\n$env:DEEPSEEK_API_KEY='local-stub-no-cloud'")
            STOP["validate_stub"](base, arm)
            with self.assertRaises(ValueError):
                require_g4(base, other)
            for bad in [base.replace("127.0.0.1", "example.invalid"), base + "\n" + base,
                        base.replace("block-cloud-model=true", "block-cloud-model=false"),
                        base.replace("multistep=" + value, "multistep=" + ("false" if value=="true" else "true")),
                        base.replace("local-stub-no-cloud","other"), base + "\n#deepseek-key.dpapi",
                        base.replace("$env:NEXA_NATIVE_MULTISTEP", "$env:OTHER")]:
                with self.assertRaises(ValueError):
                    STOP["validate_stub"](bad, arm)

    def test_single_physical_panel_including_unusual_origin(self):
        for kind in (6, 11, 13, 0x80000000):
            panel = sole_panel([("screen", kind, -1600, -50, 1600, 900)])
            self.assertTrue(panel.contains(-1600, -50, 1600, 900))
            self.assertFalse(panel.contains(-1600, -50, 1601, 900))
            self.assertFalse(panel.contains(-1600, -50, 0, 0))
            self.assertEqual(panel.probe()[:2], ["-1300", "140"])
        with self.assertRaises(ValueError):
            Laptop(0, 0, 768, 480).probe()

    def test_external_duplicate_unknown_or_cloned(self):
        p = ("screen", 11, 0, 0, 1600, 900)
        for rows in ([], [p,p], [("screen",5,0,0,1920,1080)], [("",11,0,0,222,222)], [p,("other",5,0,0,1600,900)]):
            with self.assertRaises(ValueError):
                sole_panel(rows)

    def test_windows_all_23_and_no_reaction(self):
        spec = json.loads(read(HERE / "windows-cases.json"))
        rows = [c for c in spec["cases"] if c["group"] != "reaction"]
        self.assertEqual((len(rows), sum(bool(c.get("heldout")) for c in rows)), (23,8))
        for case in rows:
            self.assertEqual(windows_case(case["id"]), case)
            args = command(Path("live"), dict(arm="windows", case=case["id"], db="test"))
            self.assertEqual("--heldout" in args, bool(case.get("heldout")))
            self.assertNotIn(case["say"], args)
        with self.assertRaises(ValueError):
            windows_case("moving-target")

    def test_readonly_orb_adapter_required_for_every_windows_case(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "driver"
            target.mkdir()
            for name, src in (("orb-input.ps1","orb-input.ps1"), ("case.py","orb_case.py"),
                              ("case-real.py","orb_case.py"), ("watch.ps1","wait-orb.ps1"), ("watch-real.ps1","wait-orb.ps1")):
                (target / name).write_bytes((HERE / src).read_bytes())
            spec = json.loads(read(HERE / "windows-cases.json"))
            drivers = [WIN["orb_driver"](root, WIN["needed_driver"](c)).name for c in spec["cases"] if c["group"] != "reaction"]
            self.assertEqual(len(drivers), 23)
            self.assertEqual(set(drivers), {"case-real.py", "case.py"})
            (target / "watch-real.ps1").write_text("changed")
            with self.assertRaises(ValueError):
                WIN["orb_driver"](root, "case-real.py")
            with self.assertRaises(ValueError):
                WIN["orb_driver"](root, "../case.py")

    def test_web_browsers_vary_only_scope(self):
        seen = set()
        for index in range(16):
            edge = web_case("edge", index)
            brave = web_case("brave", index)
            self.assertEqual(brave, {**edge,"task":edge["task"].replace("Microsoft Edge InPrivate","Brave Private",1)})
            self.assertTrue(edge["verify"])
            seen.add(edge["id"])
        self.assertEqual(len(seen),16)
        for params in (("brave", -1), ("edge",16), ("other",0)):
            with self.assertRaises(ValueError):
                web_case(*params)

    def test_input_before_permission_or_expired_is_refused(self):
        with self.assertRaisesRegex(ValueError, "WAIT_FOR_OWNER"):
            run(Path("."), 0, "")
        with self.assertRaisesRegex(ValueError, "CONFIRMED_TIME_REQUIRED"):
            run(Path("."), 0, "máy yên")

    def test_immutable_sql_and_old_database_refused(self):
        with patch("orb_case.sp.run") as execute:
            for db in ("jarvis", "postgres", "nexa_cua_candidate_other", "nexa_cua_candidate_duet_1135_0000000;"):
                with self.assertRaises(ValueError):
                    query(db, "BEGIN READ ONLY; SELECT 1; ROLLBACK;")
            with self.assertRaises(ValueError):
                query("nexa_cua_candidate_duet_1135_0000000", "DELETE FROM messages")
            execute.assert_not_called()
        for filename in ("orb-web-evidence.sql", "orb-web-delivery.sql"):
            data = read(HERE / filename).strip()
            self.assertTrue(data.startswith("BEGIN READ ONLY;") and data.endswith("ROLLBACK;"))
            self.assertNotIn("reasoning_content", data)

    def test_never_restarts_a_broken_ledger(self):
        with TemporaryDirectory() as temp:
            ledger = Path(temp) / "ledger"
            for count, ok in [([3462,3463],True), ([3462,3464],False), ([3462,3462],False),
                              ([], False), (list(range(3462,4664)),False)]:
                auth = dict(kind="authorization_extension",totalCap=8000,usedAtAuthorization=3462)
                ledger.write_text("\n".join(map(json.dumps,[auth]+[{"ordinal":i} for i in count])))
                before = ledger.read_bytes()
                if ok:
                    self.assertEqual(latest(ledger),3463)
                else:
                    with self.assertRaises(ValueError):
                        latest(ledger)
                self.assertEqual(before,ledger.read_bytes())

    def test_template_mismatch_cannot_go_live(self):
        self.assertEqual(once("a:b",":","/"), "a/b")
        for text in ("abc","a::b"):
            with self.assertRaises(ValueError):
                once(text,":","/")

if __name__ == "__main__":
    unittest.main()
