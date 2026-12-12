"""Self-tests for the agent system itself.

These run with the standard library only, so `python3 -m unittest discover -s
tools/agents/tests` works on a bare machine and in the CI `agents` workflow.
An agent system without tests would be exactly the kind of unverified claim the
project's quality gates forbid.
"""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE / "checks"))

import agentlib  # noqa: E402
from checks import analyst, build_release, ocr_specialist, qa, security_reviewer, ui_designer  # noqa: E402
import orchestrator  # noqa: E402


class StripLiteralsTest(unittest.TestCase):
    def test_keeps_line_numbers_and_drops_strings(self):
        source = 'val a = "TODO in a string"\nval b = 1 // FIXME\nval c = 2\n'
        stripped = agentlib.strip_strings_and_comments(source)
        self.assertEqual(stripped.count("\n"), source.count("\n"))
        self.assertNotIn("TODO", stripped)
        self.assertNotIn("FIXME", stripped)
        self.assertIn("val c = 2", stripped)

    def test_nested_block_comment_is_consumed(self):
        source = "/* outer /* inner */ still comment */\nval x = 1\n"
        stripped = agentlib.strip_strings_and_comments(source)
        self.assertIn("val x = 1", stripped)
        self.assertNotIn("still comment", stripped)

    def test_raw_string(self):
        stripped = agentlib.strip_strings_and_comments('val s = """line1\nTODO\n"""\nval y = 2')
        self.assertNotIn("TODO", stripped)
        self.assertIn("val y = 2", stripped)


class AgentsRunTest(unittest.TestCase):
    """The real tree must never fail a blocking gate in a healthy checkout."""

    def assertNoError(self, result):
        errors = [f.format() for f in result.findings if f.severity == "error"]
        self.assertEqual(errors, [], f"{result.agent} reported errors: {errors}")

    def test_analyst(self):
        result = analyst.analyze(ROOT)
        self.assertIn(result.status, {"pass", "warn"})
        self.assertNoError(result)

    def test_ocr_specialist(self):
        result = ocr_specialist.analyze(ROOT)
        self.assertNoError(result)
        codes = {f.code for f in result.findings}
        self.assertIn("OCR-ASSET", codes)

    def test_ui_designer(self):
        result = ui_designer.analyze(ROOT)
        self.assertNoError(result)

    def test_security_reviewer(self):
        result = security_reviewer.review(ROOT)
        self.assertNoError(result)

    def test_build_release_invariants(self):
        result = build_release.verify(ROOT, run_build=False)
        self.assertNoError(result)

    def test_qa_fallback_never_executes(self):
        with tempfile.TemporaryDirectory() as tmp:
            result = orchestrator._qa_fallback(ROOT, "unit test")
            self.assertEqual(result.status, "fallback")
            self.assertEqual(result.performed_by, "main-agent (coordinator)")
            self.assertTrue(any(f.code == "QA-NOT-EXECUTED" for f in result.findings))


class DetectionTest(unittest.TestCase):
    """A check that cannot fail is not a check."""

    def test_secret_pattern_is_detected(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake = Path(tmp) / "config.yml"
            # Assembled at runtime: a literal key here would (correctly) be
            # reported by the very check under test.
            fake.write_text("token: " + "AKIA" + "ABCDEFGHIJKLMNOP" + "\n", encoding="utf-8")
            findings = security_reviewer._secrets(Path(tmp))
            self.assertTrue(findings)
            self.assertEqual(findings[0].severity, "error")

    def test_known_placeholder_is_allowed(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake = Path(tmp) / "build.gradle.kts"
            fake.write_text('storePassword = "formocr2026"\n', encoding="utf-8")
            self.assertEqual(security_reviewer._secrets(Path(tmp)), [])

    def test_internet_permission_is_an_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            manifest = Path(tmp) / "app/src/main/AndroidManifest.xml"
            manifest.parent.mkdir(parents=True)
            manifest.write_text('<uses-permission android:name="android.permission.INTERNET"/>', encoding="utf-8")
            findings = security_reviewer._manifest(Path(tmp))
            self.assertTrue(any(f.code == "SEC-INTERNET" and f.severity == "error" for f in findings))


class ReportTest(unittest.TestCase):
    def test_report_contains_every_agent(self):
        env = {"python": "3", "platform": "test", "ci": "false", "run_id": "-", "sha": "deadbeef", "ref": "test"}
        results = [stage.execute(ROOT) for stage in orchestrator.build_stages(False)[:1]]
        markdown = orchestrator._render_markdown(results, env, "2026-01-01 00:00:00Z")
        self.assertIn("# Agent run report", markdown)
        self.assertIn("`code-analyst`", markdown)

    def test_cli_writes_reports(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = orchestrator.main(["--stage", "code-analyst", "--report-dir", tmp, "--quiet"])
            self.assertIn(code, (0, 1))
            self.assertTrue((Path(tmp) / "latest.md").exists())
            self.assertTrue(list(Path(tmp).glob("run-*.json")))


if __name__ == "__main__":
    unittest.main(verbosity=2)
