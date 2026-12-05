#!/usr/bin/env python3
"""Run the complete offline unit-test suite in the shared runner container."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
from pathlib import Path

from server2_result_gate import (
    MIN_EXECUTED_TESTS,
    ResultGateError,
    count_declared_tests,
    require_empty_exclusions,
    validate_results,
)
from server2_verification_metadata import assemble_parts


SOURCE = Path('/opt/project')
GRADLE = Path('/opt/gradle/bin/gradle')
DEPENDENCY_CACHE = Path('/opt/gradle-ro-dependency-cache')
ANDROID_HOME = Path('/opt/android-sdk')
AAPT2 = Path('/opt/gradle-tools/aapt2')
EXPECTED_TMP_BYTES = 1_073_741_824
MAX_GRADLE_LOG_TAIL_BYTES = 64 * 1024


def tmp_usage() -> tuple[int, int]:
    stats = os.statvfs('/tmp')
    capacity = stats.f_frsize * stats.f_blocks
    used = capacity - stats.f_frsize * stats.f_bfree
    return capacity, used


def report_measurements(
    capacity: int, initial: int, peak: int, final: int,
) -> None:
    measurement = {
        'schema_version': 1,
        'tmp_capacity_bytes': capacity,
        'tmp_initial_used_bytes': initial,
        'tmp_peak_used_bytes': peak,
        'tmp_final_used_bytes': final,
        'tmp_peak_remaining_bytes': capacity - peak,
        'tmp_final_remaining_bytes': capacity - final,
    }
    print(
        'SERVER2_TMP_MEASUREMENTS='
        + json.dumps(measurement, sort_keys=True, separators=(',', ':')),
        flush=True,
    )


def require_runner_environment() -> None:
    expected = {'HOME': '/tmp', 'TMPDIR': '/tmp'}
    observed = {key: os.environ.get(key) for key in expected}
    if observed != expected:
        raise ResultGateError('runner HOME and TMPDIR must be /tmp')
    if os.environ.get('JAVA_TOOL_OPTIONS') != '-Dorg.gradle.native=false':
        raise ResultGateError('Gradle native integrations must be disabled')
    if not GRADLE.is_file() or not os.access(GRADLE, os.X_OK):
        raise ResultGateError('image-root Gradle launcher is unavailable')
    if (
        not ANDROID_HOME.is_dir()
        or not AAPT2.is_file()
        or not os.access(AAPT2, os.X_OK)
    ):
        raise ResultGateError('pinned Android SDK inputs are unavailable')
    if not DEPENDENCY_CACHE.is_dir():
        raise ResultGateError('read-only dependency cache is unavailable')
    route_parts = SOURCE / 'scripts/server2-verification-metadata'
    staged_metadata = SOURCE / 'gradle/verification-metadata.xml'
    if not staged_metadata.is_file():
        raise ResultGateError('route verification metadata is not staged')
    try:
        route_metadata = assemble_parts(route_parts)
    except RuntimeError as error:
        raise ResultGateError(
            'route verification metadata parts are invalid'
        ) from error
    if route_metadata != staged_metadata.read_bytes():
        raise ResultGateError('staged route verification metadata differs')

    try:
        mounts = []
        for line in Path('/proc/self/mountinfo').read_text().splitlines():
            fields = line.split()
            separator = fields.index('-')
            mountpoint = Path(fields[4])
            options = set(fields[5].split(','))
            options.update(fields[separator + 3].split(','))
            mounts.append((mountpoint, options))
        root_mount = next(
            options for mountpoint, options in mounts
            if mountpoint == Path('/')
        )
        tmp_mount = next(
            options for mountpoint, options in mounts
            if mountpoint == Path('/tmp')
        )
    except (OSError, ValueError, StopIteration) as error:
        raise ResultGateError(
            'runner mount controls cannot be verified'
        ) from error

    if 'ro' not in root_mount:
        raise ResultGateError('runner image root must be read-only')
    if not {'noexec', 'nosuid', 'nodev'} <= tmp_mount:
        raise ResultGateError(
            'runner /tmp mount controls differ from contract'
        )


def run_gradle(project: Path, gradle_home: Path) -> int:
    environment = os.environ.copy()
    environment.update({
        'ANDROID_HOME': str(ANDROID_HOME),
        'ANDROID_SDK_ROOT': str(ANDROID_HOME),
        'ANDROID_USER_HOME': '/tmp/.android',
        'GRADLE_USER_HOME': str(gradle_home),
        'GRADLE_RO_DEP_CACHE': str(DEPENDENCY_CACHE),
        'JAVA_HOME': '/opt/java/openjdk',
    })
    command = [
        '/bin/sh', str(GRADLE), '--no-daemon', '--offline',
        '--console=plain', '--max-workers=4', '--no-watch-fs',
        '--dependency-verification=strict',
        '-Pandroid.builder.sdkDownload=false',
        f'-Pandroid.aapt2FromMavenOverride={AAPT2}',
        ':app:testDebugUnitTest',
    ]
    print(
        'SERVER2_TEST_COMMAND='
        + json.dumps(command, separators=(',', ':')),
        flush=True,
    )
    process = subprocess.Popen(
        command,
        cwd=project,
        env=environment,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        bufsize=0,
    )
    if process.stdout is None:
        process.kill()
        process.wait()
        raise ResultGateError('Gradle output pipe is unavailable')

    tail = bytearray()
    total_bytes = 0
    while chunk := process.stdout.read(8192):
        total_bytes += len(chunk)
        tail.extend(chunk)
        overflow = len(tail) - MAX_GRADLE_LOG_TAIL_BYTES
        if overflow > 0:
            del tail[:overflow]

    exit_code = process.wait()
    rendered = tail.decode('utf-8', errors='replace')
    print(
        'SERVER2_GRADLE_OUTPUT_TAIL_BEGIN '
        f'total_bytes={total_bytes} shown_bytes={len(tail)}',
        flush=True,
    )
    sys.stdout.write(rendered)
    if rendered and not rendered.endswith('\n'):
        sys.stdout.write('\n')
    print('SERVER2_GRADLE_OUTPUT_TAIL_END', flush=True)
    print(f'SERVER2_GRADLE_EXIT_CODE={exit_code}', flush=True)
    return exit_code


def main() -> int:
    capacity, initial = tmp_usage()
    state = {'capacity': capacity, 'peak': initial}
    finished = threading.Event()

    def sample_tmp() -> None:
        while not finished.is_set():
            try:
                sampled_capacity, used = tmp_usage()
                state['capacity'] = sampled_capacity
                state['peak'] = max(state['peak'], used)
            except OSError:
                pass
            finished.wait(0.25)

    sampler = threading.Thread(target=sample_tmp, daemon=True)
    sampler.start()
    exit_code = 1
    final = initial
    try:
        require_runner_environment()
        if capacity != EXPECTED_TMP_BYTES:
            raise ResultGateError('runner /tmp capacity differs from 1 GiB')

        test_source_root = SOURCE / 'app/src/test'
        declared_tests = count_declared_tests(test_source_root)
        if declared_tests != MIN_EXECUTED_TESTS:
            raise ResultGateError(
                'test source inventory differs from the committed floor'
            )
        print(
            f'SERVER2_TEST_INVENTORY declared={declared_tests} '
            f'minimum_executed={MIN_EXECUTED_TESTS}',
            flush=True,
        )
        require_empty_exclusions(SOURCE / 'server2-test-exclusions.json')

        work_root = Path(tempfile.mkdtemp(
            prefix='lightnovelreader-', dir='/tmp',
        ))
        project = work_root / 'project'
        shutil.copytree(
            SOURCE,
            project,
            ignore=shutil.ignore_patterns(
                '.git', '.gradle', 'build', 'local.properties',
            ),
        )
        gradle_home = work_root / 'gradle-home'
        gradle_home.mkdir()

        exit_code = run_gradle(project, gradle_home)
        try:
            result = validate_results(
                project / 'app/build/test-results/testDebugUnitTest',
                MIN_EXECUTED_TESTS,
                project / 'app/src/test',
                project / 'server2-test-exclusions.json',
            )
            print(
                'SERVER2_RESULT_GATE result=passed '
                + json.dumps(result, sort_keys=True, separators=(',', ':')),
                flush=True,
            )
        except ResultGateError as error:
            print(
                'SERVER2_RESULT_GATE result=failed '
                f'reason={str(error).replace(" ", "_")}',
                flush=True,
            )
            exit_code = 1
    except (OSError, ResultGateError, subprocess.SubprocessError) as error:
        print(
            'SERVER2_TEST_ENTRY result=failed '
            f'reason={type(error).__name__}',
            flush=True,
        )
        exit_code = 1
    finally:
        finished.set()
        sampler.join(timeout=2)
        final_capacity, final = tmp_usage()
        state['peak'] = max(state['peak'], final)
        report_measurements(
            max(state['capacity'], final_capacity),
            initial,
            state['peak'],
            final,
        )

    return exit_code


if __name__ == '__main__':
    raise SystemExit(main())
