"""Contract tests for the Janus emulator migration declaration."""

from __future__ import annotations

import hashlib
import json
import re
import sys
from pathlib import Path, PurePosixPath

import pytest


ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts' / 'emulator'))
from instrumentation_count import parse_executed_count  # noqa: E402


RUNNER_PATH = ROOT / 'docker-vm-builder/declarations/emulator-migration/runner.json'
OUTPUT_PATH = ROOT / 'docker-vm-builder/declarations/emulator-migration/output.json'
EXPECTED_EXISTING_HASHES = {
    'docker-vm-builder/declarations/assemble-debug/runner.json':
        '73b833164f7b7764f357240d3bd63a0a7e23540c7ee7c419e92ef2f768cd7889',
    'docker-vm-builder/declarations/assemble-debug/output.json':
        '0a44f450d7218c1dea98c61af6c227fd1696f032e2f68844b94a91dc7f840928',
    'scripts/server2_test_entry.py':
        '1f5d0341ddf629835872959b5ad2711d57e823a9f9ca52d482a82ae0855bd95b',
}


def test_parser_counts_multiple_tests() -> None:
    assert parse_executed_count('INSTRUMENTATION_STATUS_CODE: 0\nOK (3 tests)\n') == 3


def test_parser_counts_one_test() -> None:
    assert parse_executed_count('OK (1 test)\n') == 1


def test_parser_accepts_zero_but_reports_zero() -> None:
    assert parse_executed_count('OK (0 tests)\n') == 0


def test_parser_rejects_failure_summary() -> None:
    with pytest.raises(ValueError):
        parse_executed_count('Tests run: 3, Failures: 1\nFAILURES!!!\n')


def test_parser_rejects_garbage() -> None:
    with pytest.raises(ValueError):
        parse_executed_count('instrumentation completed maybe')


def test_declaration_pair_has_closed_shapes_and_safe_output_paths() -> None:
    runner = json.loads(RUNNER_PATH.read_text(encoding='utf-8'))
    output = json.loads(OUTPUT_PATH.read_text(encoding='utf-8'))
    assert set(runner) == {
        'schema_version', 'dockerfile', 'context', 'test_argv', 'devices',
    }
    assert runner['schema_version'] == 1
    assert runner['dockerfile'] == 'Dockerfile.emulator'
    assert runner['context'] == '.'
    assert runner['test_argv'] == ['bash', '/work/scripts/emulator/run-test.sh']
    assert runner['devices'] == ['/dev/kvm']
    assert set(output) == {'schema_version', 'output_paths'}
    assert output['schema_version'] == 1
    paths = output['output_paths']
    assert 'build/test-results/docker-vm-builder-executed-count.json' in paths
    assert len(paths) == len(set(paths))
    for value in paths:
        assert isinstance(value, str)
        assert not re.match(r'^[A-Za-z]:', value)
        path = PurePosixPath(value)
        assert not path.is_absolute()
        assert '..' not in path.parts
        assert path.as_posix() == value


def test_dockerfile_and_emulator_scripts_exist() -> None:
    assert (ROOT / 'Dockerfile.emulator').is_file()
    assert (ROOT / 'scripts/emulator/build-image.sh').is_file()
    assert (ROOT / 'scripts/emulator/run-test.sh').is_file()
    assert (ROOT / 'scripts/emulator/instrumentation_count.py').is_file()
    assert (ROOT / 'scripts/emulator/write_instrumentation_count.py').is_file()


def test_existing_assemble_and_server2_route_files_are_unchanged() -> None:
    for relative_path, expected_hash in EXPECTED_EXISTING_HASHES.items():
        content = (ROOT / relative_path).read_bytes()
        assert hashlib.sha256(content).hexdigest() == expected_hash


def test_readme_documents_the_janus_fixture() -> None:
    readme = (ROOT / 'README.md').read_text(encoding='utf-8')
    for phrase in (
        'emulator-migration',
        'docker-vm-builder-executed-count.json',
        'Janus/server2',
        'never on the laptop',
    ):
        assert phrase in readme
