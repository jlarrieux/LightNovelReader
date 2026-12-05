#!/usr/bin/env python3
"""Exercise missing, skipped-only, and executed Gradle XML result evidence."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


REPOSITORY_ROOT = Path(__file__).resolve().parents[1]
RESULT_GATE = REPOSITORY_ROOT / 'scripts/server2_result_gate.py'


class Server2ResultGateTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.results = self.root / 'results'
        self.results.mkdir()

    def tearDown(self) -> None:
        self.temporary.cleanup()

    def run_gate(
        self, floor: int = 2, exclusions: Path | None = None,
    ) -> subprocess.CompletedProcess[str]:
        command = [
            sys.executable,
            str(RESULT_GATE),
            '--results-dir',
            str(self.results),
            '--minimum-executed',
            str(floor),
        ]
        if exclusions is not None:
            command.extend(['--exclusions', str(exclusions)])
        return subprocess.run(
            command,
            capture_output=True,
            check=False,
            text=True,
        )

    def test_missing_results_fail(self) -> None:
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('result=failed', result.stderr)

    def test_skipped_only_results_fail(self) -> None:
        (self.results / 'TEST-skipped.xml').write_text(
            '<testsuite><testcase name="one"><skipped/></testcase>'
            '<testcase name="two"><skipped/></testcase></testsuite>',
            encoding='utf-8',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('below_the_committed_floor', result.stderr)

    def test_executed_results_at_floor_pass(self) -> None:
        (self.results / 'TEST-passed.xml').write_text(
            '<testsuite><testcase name="one"/><testcase name="two"/>'
            '</testsuite>',
            encoding='utf-8',
        )
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('"executed_non_skipped":2', result.stdout)

    def test_nonempty_exclusion_inventory_fails(self) -> None:
        exclusions = self.root / 'exclusions.json'
        exclusions.write_text(
            '{"schema_version":1,"exclusions":[{"test":"sample"}]}',
            encoding='utf-8',
        )
        result = self.run_gate(exclusions=exclusions)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('inventory_must_be_empty', result.stderr)


if __name__ == '__main__':
    unittest.main()
