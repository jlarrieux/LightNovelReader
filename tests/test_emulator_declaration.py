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
from write_janus_result import TEST_ID, build_result  # noqa: E402


RUNNER_PATH = ROOT / 'docker-vm-builder/declarations/emulator-migration/runner.json'
OUTPUT_PATH = ROOT / 'docker-vm-builder/declarations/emulator-migration/output.json'
DECLARATION_PATH = ROOT / (
    'docker-vm-builder/declarations/emulator-migration/test-declaration.json'
)
INVENTORY_PATH = ROOT / (
    'docker-vm-builder/declarations/emulator-migration/test-inventory.json'
)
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
    declaration = json.loads(DECLARATION_PATH.read_text(encoding='utf-8'))
    assert set(declaration) == {
        'schema_version', 'result_path', 'format', 'inventory_path',
        'permitted_skips',
    }
    assert type(declaration['schema_version']) is int
    assert declaration['schema_version'] == 1
    assert declaration['format'] == 'janus-json-v1'
    assert declaration['result_path'] in paths
    assert declaration['result_path'] == (
        'build/test-results/janus-emulator-migration.json'
    )
    assert declaration['inventory_path'] == (
        'docker-vm-builder/declarations/emulator-migration/test-inventory.json'
    )
    assert declaration['permitted_skips'] == []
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
        'test-declaration.json',
        'test-inventory.json',
        'janus-emulator-migration.json',
        'finished result file are present and agree',
    ):
        assert phrase in readme


def _canonical_inventory_bytes(identities: list[str]) -> bytes:
    lines = ['{', '  "schema_version": 1,', '  "tests": [']
    for index, identity in enumerate(identities):
        suffix = ',' if index < len(identities) - 1 else ''
        encoded = json.dumps(identity, ensure_ascii=True, allow_nan=False)
        lines.append(f'    {encoded}{suffix}')
    lines.extend(['  ]', '}'])
    return ('\n'.join(lines) + '\n').encode('utf-8')


def test_inventory_uses_canonical_bytes_and_writer_identity() -> None:
    raw = INVENTORY_PATH.read_bytes()
    inventory = json.loads(raw.decode('utf-8'))
    identities = inventory['tests']
    assert set(inventory) == {'schema_version', 'tests'}
    assert inventory['schema_version'] == 1
    assert identities == [TEST_ID]
    assert len(identities) == len(set(identities))
    # Spec canonical inventory layout: each identity line has four ASCII
    # spaces and canonical json.dumps spelling; separators use LF and one
    # final LF follows the closing brace.
    assert raw == _canonical_inventory_bytes(identities)


@pytest.mark.parametrize(
    ('log', 'exit_status', 'finished', 'outcome'),
    [
        ('OK (1 test)\n', 0, True, 'passed'),
        ('OK (0 tests)\n', 0, True, 'failed'),
        ('OK (2 tests)\n', 0, True, 'failed'),
        ('FAILURES!!!\nTests run: 1, Failures: 1\n', 1, False, None),
        ('garbage output\n', 0, False, None),
        ('OK (1 test)\n', 1, True, 'failed'),
    ],
)
def test_result_bytes_and_outcome_mapping(
    log: str, exit_status: int, finished: bool, outcome: str | None,
) -> None:
    result = build_result(log, exit_status)
    encoded = (
        json.dumps(result, separators=(',', ':')) + '\n'
    ).encode('utf-8')
    assert encoded.endswith(b'\n') and not encoded.endswith(b'\n\n')
    parsed = json.loads(encoded.decode('utf-8'))
    assert set(parsed) == {'schema_version', 'finished', 'tests'}
    assert type(parsed['schema_version']) is int
    assert parsed['schema_version'] == 1
    assert parsed['finished'] is finished
    if outcome is None:
        assert parsed['tests'] == []
    else:
        assert parsed['tests'] == [{'id': TEST_ID, 'outcome': outcome}]
