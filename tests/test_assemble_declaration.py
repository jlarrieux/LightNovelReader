"""Regression coverage for the isolated assemble declaration and scripts."""

from __future__ import annotations

import base64
import contextlib
import gzip
import hashlib
import importlib.util
import io
import json
import os
import sys
import threading
import time
import zipfile
from pathlib import Path
from unittest import mock

import pytest


ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / 'scripts'
sys.path.insert(0, str(SCRIPTS))


def load_script(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


bootstrap = load_script(
    'assemble_image_bootstrap', SCRIPTS / 'assemble_image_bootstrap.py',
)
entry = load_script(
    'assemble_debug_entry', SCRIPTS / 'assemble_debug_entry.py',
)
test_entry = load_script(
    'server2_test_entry', SCRIPTS / 'server2_test_entry.py',
)
metadata_entry = load_script(
    'assemble_metadata_entry', SCRIPTS / 'assemble_metadata_entry.py',
)


@pytest.mark.parametrize('capacity', [1_073_741_824, 21_474_836_480])
def test_assemble_entry_accepts_minimum_and_larger_tmp(
    capacity: int,
) -> None:
    output = io.StringIO()
    with (
        mock.patch.object(entry, 'tmp_usage', return_value=(capacity, 0)),
        mock.patch.object(entry, 'tmp_breakdown'),
        contextlib.redirect_stdout(output),
    ):
        # Missing prepared inputs fail after the capacity admission check.
        assert entry.main() == 1

    captured = output.getvalue()
    assert (
        'ASSEMBLE_TMP_CAPACITY '
        f'observed_bytes={capacity} '
        f'minimum_bytes={entry.MIN_TMP_CAPACITY_BYTES}'
    ) in captured
    assert 'runner /tmp capacity is below' not in captured
    if capacity == 21_474_836_480:
        measurement = next(
            line for line in captured.splitlines()
            if line.startswith('SERVER2_TMP_MEASUREMENTS=')
        )
        assert json.loads(measurement.split('=', 1)[1])[
            'tmp_capacity_bytes'
        ] == 21_474_836_480


def test_assemble_entry_rejects_tmp_below_minimum_without_gradle() -> None:
    output = io.StringIO()
    with (
        mock.patch.object(
            entry, 'tmp_usage',
            return_value=(entry.MIN_TMP_CAPACITY_BYTES - 1, 0),
        ),
        mock.patch.object(entry, 'tmp_breakdown'),
        mock.patch.object(entry, 'run_gradle') as run_gradle,
        contextlib.redirect_stdout(output),
    ):
        assert entry.main() == 1

    captured = output.getvalue()
    assert 'observed_bytes=1073741823 minimum_bytes=1073741824' in captured
    assert 'ASSEMBLE_ENTRY result=failed reason=RuntimeError' in captured
    run_gradle.assert_not_called()


@pytest.mark.parametrize(
    ('capacity', 'expected_failure'),
    [
        (1_073_741_823, True),
        (1_073_741_824, False),
        (21_474_836_480, True),
    ],
)
def test_unit_test_entry_retains_exact_tmp_capacity_gate(
    capacity: int, expected_failure: bool,
) -> None:
    output = io.StringIO()
    with (
        mock.patch.object(
            test_entry, 'tmp_usage', return_value=(capacity, 0),
        ),
        mock.patch.object(test_entry, 'require_runner_environment'),
        mock.patch.object(
            test_entry, 'count_declared_tests',
            side_effect=test_entry.ResultGateError('capacity check passed'),
        ) as count_tests,
        contextlib.redirect_stdout(output),
    ):
        assert test_entry.main() == 1

    captured = output.getvalue()
    if expected_failure:
        count_tests.assert_not_called()
    else:
        count_tests.assert_called_once()
    measurement = next(
        line for line in captured.splitlines()
        if line.startswith('SERVER2_TMP_MEASUREMENTS=')
    )
    assert json.loads(measurement.split('=', 1)[1])[
        'tmp_capacity_bytes'
    ] == capacity


def test_named_declaration_pair_has_expected_shape() -> None:
    pair = ROOT / 'docker-vm-builder/declarations/assemble-debug'
    runner_path = pair / 'runner.json'
    output_path = pair / 'output.json'
    runner = json.loads(runner_path.read_text())
    output = json.loads(output_path.read_text())

    assert set(runner) == {
        'schema_version', 'dockerfile', 'context', 'test_argv', 'shm_size_mib',
    }
    assert runner == {
        'schema_version': 1,
        'dockerfile': 'Dockerfile.assemble',
        'context': '.',
        'test_argv': ['python3', 'scripts/assemble_debug_entry.py'],
        'shm_size_mib': 64,
    }
    assert output == {'schema_version': 1, 'output_paths': ['app-debug.apk']}


@pytest.mark.parametrize(('path', 'digest'), [
    (ROOT / '.server2-docker-runner.json',
     'c813ff522ebf35c60531a79a8c0272f28cad12a94dc176adcce4260b72542c5e'),
    (ROOT / 'Dockerfile',
     '67a94af35f675a936073016115a0fbb1ef6bc0d5aef3a4dbef5dfa1736262abb'),
])
def test_unit_test_route_files_remain_byte_identical(
    path: Path, digest: str,
) -> None:
    assert hashlib.sha256(path.read_bytes()).hexdigest() == digest


@pytest.mark.parametrize('missing', [False, True])
def test_sdk_download_rejects_wrong_or_missing_checksum(
    tmp_path: Path, missing: bool,
) -> None:
    payload = b'archive bytes'
    package = {
        'url': 'https://dl.google.com/android/repository/package.zip',
        'size_bytes': len(payload),
        'sha256': None if missing else '0' * 64,
        'sha1': hashlib.sha1(payload).hexdigest(),
    }
    response = mock.MagicMock()
    response.__enter__.return_value.read.side_effect = [payload, b'']
    destination = tmp_path / 'package.zip'
    with mock.patch.object(
        bootstrap.urllib.request, 'urlopen', return_value=response,
    ):
        with pytest.raises(RuntimeError):
            bootstrap.verified_download(package, destination)
    assert not destination.exists()


def test_extraction_restores_zip_executable_bits(tmp_path: Path) -> None:
    archive = tmp_path / 'sdk.zip'
    with zipfile.ZipFile(archive, 'w') as zipped:
        info = zipfile.ZipInfo('sdk/bin/tool')
        info.external_attr = (0o100755 << 16)
        zipped.writestr(info, b'#!/bin/sh\n')
    destination = tmp_path / 'unpacked'

    bootstrap.extract_checked(archive, destination)

    assert os.access(destination / 'sdk/bin/tool', os.X_OK)


def test_build_tools_check_accepts_nested_required_executables(
    tmp_path: Path,
) -> None:
    for name in ('aapt', 'aapt2', 'aidl', 'zipalign'):
        executable = tmp_path / name
        executable.touch()
        executable.chmod(0o755)
    for directory, name in (('lib64', 'd8'), ('lld-bin', 'apksigner')):
        executable = tmp_path / directory / name
        executable.parent.mkdir()
        executable.touch()
        executable.chmod(0o755)

    bootstrap.check_build_tools_executables(tmp_path)


def test_bootstrap_error_line_includes_bounded_detail() -> None:
    error = RuntimeError('specific failure ' + 'x' * 500)

    line = bootstrap.bootstrap_failure_message(error)

    assert 'specific failure' in line
    assert (
        len(line.partition(' detail=')[2])
        == bootstrap.MAX_ERROR_MESSAGE_CHARS
    )


def test_assemble_entry_fails_when_gradle_does_not_create_apk(
    tmp_path: Path,
) -> None:
    source = tmp_path / 'source'
    source.mkdir()
    (source / 'app').mkdir()
    gradle = tmp_path / 'gradle'
    gradle.touch()
    dependencies = tmp_path / 'dependencies'
    dependencies.mkdir()
    sdk = tmp_path / 'sdk'
    sdk.mkdir()
    aapt2 = tmp_path / 'aapt2'
    aapt2.touch()
    transform_seed = tmp_path / 'transform-seed'
    (transform_seed / 'workspace').mkdir(parents=True)
    with (
        mock.patch.object(entry, 'SOURCE', source),
        mock.patch.object(entry, 'GRADLE', gradle),
        mock.patch.object(entry, 'DEPENDENCY_CACHE', dependencies),
        mock.patch.object(entry, 'ANDROID_HOME', sdk),
        mock.patch.object(entry, 'AAPT2', aapt2),
        mock.patch.object(
            entry, 'GRADLE_TRANSFORM_SEED', transform_seed,
        ),
        mock.patch.object(entry, 'OUTPUT', tmp_path / 'out/app-debug.apk'),
        mock.patch.object(entry, 'TMP_ROOT', tmp_path),
        mock.patch.object(
            entry, 'tmp_usage',
            return_value=(entry.MIN_TMP_CAPACITY_BYTES, 0),
        ),
        mock.patch.object(entry, 'run_gradle', return_value=0),
    ):
        assert entry.main() == 1


def test_tmp_breakdown_reports_bounded_allocated_sizes(
    tmp_path: Path,
) -> None:
    tmp_root = tmp_path / 'tmp'
    nested = tmp_root / 'assemble' / 'project' / 'app' / 'build'
    nested.mkdir(parents=True)
    (nested / 'output.bin').write_bytes(b'x' * 4096)
    android_cache = tmp_root / '.android'
    android_cache.mkdir()
    (android_cache / 'cache.bin').write_bytes(b'y' * 4096)
    deep_cache = (
        tmp_root / 'gradle' / 'caches' / '8.0' / 'transforms' / 'a' / 'b'
    )
    deep_cache.mkdir(parents=True)
    (deep_cache / 'transform.bin').write_bytes(b'z' * 4096)
    output = io.StringIO()

    with contextlib.redirect_stdout(output):
        entry.tmp_breakdown(tmp_root, 'near_peak')

    line = output.getvalue().strip()
    assert line.startswith('ASSEMBLE_TMP_BREAKDOWN label=near_peak ')
    entries = json.loads(line.partition(' ')[2].partition(' ')[2])
    assert len(entries) <= entry.MAX_TMP_BREAKDOWN_ENTRIES
    paths = {item['path'] for item in entries}
    assert 'assemble/project/app/build' in paths
    assert '.android' in paths
    assert 'gradle/caches/8.0/transforms/a/b' in paths
    assert all(item['allocated_bytes'] >= 4096 for item in entries)


def test_transform_seed_links_read_only_workspaces_and_reports_new_ones(
    tmp_path: Path,
) -> None:
    seed = tmp_path / 'seed/transforms'
    seeded_workspace = seed / 'seeded-workspace'
    seeded_workspace.mkdir(parents=True)
    (seeded_workspace / 'artifact.bin').write_bytes(b'x' * 8192)
    (seed / 'metadata.bin').write_bytes(b'metadata')
    gradle_home = tmp_path / 'gradle-home'

    assert entry.link_transform_seed(gradle_home, seed) == 1
    linked = (
        gradle_home / entry.TRANSFORMS_RELATIVE_PATH / 'seeded-workspace'
    )
    assert linked.is_symlink()
    assert linked.resolve() == seeded_workspace
    metadata = gradle_home / entry.TRANSFORMS_RELATIVE_PATH / 'metadata.bin'
    assert metadata.read_bytes() == b'metadata'

    new_workspace = gradle_home / entry.TRANSFORMS_RELATIVE_PATH / 'new-workspace'
    new_workspace.mkdir()
    (new_workspace / 'output.bin').write_bytes(b'y' * 4096)
    output = io.StringIO()
    with contextlib.redirect_stdout(output):
        entry.report_transform_workspaces(gradle_home, 1)

    report = output.getvalue().strip()
    assert 'seeded_links=1 expected_seeded=1' in report
    assert 'seeded_allocated_bytes=' in report
    assert 'new_real_directories=1' in report
    assert 'new_allocated_bytes=' in report


def test_image_transform_seed_uses_runtime_flags_and_freezes_cache(
    tmp_path: Path,
) -> None:
    build_home = tmp_path / 'build-home'
    source = build_home / bootstrap.GRADLE_TRANSFORMS
    workspace = source / 'workspace-1'
    workspace.mkdir(parents=True)
    (workspace / 'artifact.bin').write_bytes(b'cached transform')
    (source / 'gc.properties').write_text('transient', encoding='ascii')
    (source / 'cache.lock').write_text('transient', encoding='ascii')
    seed_root = tmp_path / 'seed'
    gradle = tmp_path / 'gradle'
    gradle.touch()
    sdk = tmp_path / 'sdk'
    ro_cache = tmp_path / 'dependency-cache'

    with (
        mock.patch.object(bootstrap, 'GRADLE_TRANSFORM_BUILD_HOME', build_home),
        mock.patch.object(bootstrap, 'GRADLE_TRANSFORM_SEED', seed_root),
        mock.patch.object(bootstrap, 'ANDROID_HOME', sdk),
        mock.patch.object(bootstrap, 'GRADLE_RO_CACHE', ro_cache),
        mock.patch.object(bootstrap, 'AAPT2_OVERRIDE', tmp_path / 'aapt2'),
        mock.patch.object(bootstrap.subprocess, 'run', return_value=mock.Mock(
            returncode=0,
        )) as run,
    ):
        bootstrap.seed_transform_cache(gradle)

    command = run.call_args.args[0]
    environment = run.call_args.kwargs['env']
    assert command[-1] == ':app:assembleDebug'
    assert '--offline' in command
    assert '--dependency-verification=strict' in command
    assert environment['GRADLE_USER_HOME'] == str(build_home)
    assert environment['GRADLE_RO_DEP_CACHE'] == str(ro_cache)
    assert environment['ANDROID_HOME'] == str(sdk)
    seeded = seed_root / bootstrap.GRADLE_TRANSFORMS
    assert (seeded / 'workspace-1/artifact.bin').read_bytes() == b'cached transform'
    assert not (seeded / 'gc.properties').exists()
    assert not (seeded / 'cache.lock').exists()
    assert not build_home.exists()
    assert not (seeded / 'workspace-1').stat().st_mode & 0o222


def test_tmp_breakdown_counts_files_below_reported_depth(
    tmp_path: Path,
) -> None:
    deep_file = tmp_path / 'a/b/c/d/e/f/g/data.bin'
    deep_file.parent.mkdir(parents=True)
    deep_file.write_bytes(b'x' * 8192)
    output = io.StringIO()

    with contextlib.redirect_stdout(output):
        entry.tmp_breakdown(tmp_path, 'near_peak')

    entries = json.loads(output.getvalue().split(' ', 2)[2])
    totals = {item['path']: item['allocated_bytes'] for item in entries}
    assert totals['a/b/c/d/e/f'] >= 8192


def test_slow_breakdown_does_not_block_tmp_sampling(
    tmp_path: Path,
) -> None:
    source = tmp_path / 'source'
    source.mkdir()
    (source / 'app').mkdir()
    gradle = tmp_path / 'gradle'
    gradle.touch()
    dependencies = tmp_path / 'dependencies'
    dependencies.mkdir()
    sdk = tmp_path / 'sdk'
    sdk.mkdir()
    aapt2 = tmp_path / 'aapt2'
    aapt2.touch()
    breakdown_started = threading.Event()
    samples = 0

    def usage() -> tuple[int, int]:
        nonlocal samples
        samples += 1
        return entry.MIN_TMP_CAPACITY_BYTES, samples

    def breakdown(_root: Path, label: str) -> None:
        if label == 'near_peak':
            breakdown_started.set()
            time.sleep(0.7)

    def run_gradle(_project: Path, _gradle_home: Path) -> int:
        assert breakdown_started.wait(timeout=2)
        time.sleep(0.55)
        return 1

    transform_seed = tmp_path / 'transform-seed'
    (transform_seed / 'workspace').mkdir(parents=True)
    with (
        mock.patch.object(entry, 'SOURCE', source),
        mock.patch.object(entry, 'GRADLE', gradle),
        mock.patch.object(entry, 'DEPENDENCY_CACHE', dependencies),
        mock.patch.object(entry, 'ANDROID_HOME', sdk),
        mock.patch.object(entry, 'AAPT2', aapt2),
        mock.patch.object(
            entry, 'GRADLE_TRANSFORM_SEED', transform_seed,
        ),
        mock.patch.object(entry, 'OUTPUT', tmp_path / 'out/app-debug.apk'),
        mock.patch.object(entry, 'TMP_ROOT', tmp_path),
        mock.patch.object(entry, 'TMP_BREAKDOWN_INTERVAL_BYTES', 1),
        mock.patch.object(entry, 'tmp_usage', side_effect=usage),
        mock.patch.object(entry, 'tmp_breakdown', side_effect=breakdown),
        mock.patch.object(entry, 'run_gradle', side_effect=run_gradle),
    ):
        assert entry.main() == 1

    assert samples >= 4


def test_tmp_breakdown_requests_only_at_configured_usage_intervals(
    tmp_path: Path,
) -> None:
    source = tmp_path / 'source'
    source.mkdir()
    (source / 'app').mkdir()
    gradle = tmp_path / 'gradle'
    gradle.touch()
    dependencies = tmp_path / 'dependencies'
    dependencies.mkdir()
    sdk = tmp_path / 'sdk'
    sdk.mkdir()
    aapt2 = tmp_path / 'aapt2'
    aapt2.touch()
    samples = 0
    labels: list[str] = []

    def usage() -> tuple[int, int]:
        nonlocal samples
        samples += 1
        return entry.MIN_TMP_CAPACITY_BYTES, samples * 1_000_000

    def breakdown(_root: Path, label: str) -> None:
        labels.append(label)

    def run_gradle(_project: Path, _gradle_home: Path) -> int:
        time.sleep(1.1)
        return 1

    transform_seed = tmp_path / 'transform-seed'
    (transform_seed / 'workspace').mkdir(parents=True)
    with (
        mock.patch.object(entry, 'SOURCE', source),
        mock.patch.object(entry, 'GRADLE', gradle),
        mock.patch.object(entry, 'DEPENDENCY_CACHE', dependencies),
        mock.patch.object(entry, 'ANDROID_HOME', sdk),
        mock.patch.object(entry, 'AAPT2', aapt2),
        mock.patch.object(
            entry, 'GRADLE_TRANSFORM_SEED', transform_seed,
        ),
        mock.patch.object(entry, 'OUTPUT', tmp_path / 'out/app-debug.apk'),
        mock.patch.object(entry, 'TMP_ROOT', tmp_path),
        mock.patch.object(entry, 'TMP_BREAKDOWN_INTERVAL_BYTES', 2_000_000),
        mock.patch.object(entry, 'tmp_usage', side_effect=usage),
        mock.patch.object(entry, 'tmp_breakdown', side_effect=breakdown),
        mock.patch.object(entry, 'run_gradle', side_effect=run_gradle),
    ):
        assert entry.main() == 1

    assert labels.count('near_peak') == 2
    assert labels[-1] == 'final'


def test_tmp_breakdown_failure_does_not_raise(
    tmp_path: Path,
) -> None:
    output = io.StringIO()
    with (
        mock.patch.object(entry.os, 'walk', side_effect=OSError('unavailable')),
        contextlib.redirect_stdout(output),
    ):
        entry.tmp_breakdown(tmp_path, 'final')

    assert output.getvalue().startswith(
        'ASSEMBLE_TMP_BREAKDOWN unavailable=OSError\n',
    )


def test_generator_framing_round_trips_metadata(tmp_path: Path) -> None:
    content = b'<verification-metadata>sample</verification-metadata>\n'
    source = tmp_path / 'metadata.xml'
    source.write_bytes(content)
    output = io.StringIO()
    with mock.patch.object(metadata_entry, 'METADATA', source):
        with contextlib.redirect_stdout(output):
            assert metadata_entry.main() == 0
    lines = output.getvalue().splitlines()
    begin = lines.index('ASSEMBLE_METADATA_BEGIN')
    end = lines.index('ASSEMBLE_METADATA_END')
    decoded = gzip.decompress(base64.b64decode(lines[begin + 1]))
    assert begin + 2 == end
    assert decoded == content
    assert f'bytes={len(content)}' in lines[0]
    assert f'sha256={hashlib.sha256(content).hexdigest()}' in lines[0]
