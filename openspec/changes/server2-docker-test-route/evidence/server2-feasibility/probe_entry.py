#!/usr/local/bin/python3
"""Run one focused feasibility test and measure the runner's /tmp mount."""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
import threading
import uuid
from pathlib import Path

from bootstrap import (
    AAPT2_OVERRIDE,
    GRADLE_NATIVE_POLICY,
    GRADLE_RO_CACHE,
    check_aapt2_version,
    check_read_only_dependency_cache,
    check_sdk_package_set,
    diagnostic_value,
    report_check,
)


SOURCE = Path('/opt/project')
GRADLE = Path('/opt/gradle/bin/gradle')
READ_ONLY_DEP_CACHE = GRADLE_RO_CACHE
EXPECTED_TMP_BYTES = 1_073_741_824
MAX_GRADLE_LOG_TAIL_BYTES = 64 * 1024
GRADLE_ARGS = [
    ':app:testDebugUnitTest',
    '--tests',
    'com.jeannius.lightnovelreader.theme.ColorTest',
]


def tmp_usage() -> tuple[int, int]:
    stats = os.statvfs('/tmp')
    capacity = stats.f_frsize * stats.f_blocks
    used = capacity - stats.f_frsize * stats.f_bfree
    return capacity, used


def unescape_mount_field(value: str) -> str:
    return re.sub(
        r'\\([0-7]{3})',
        lambda match: chr(int(match.group(1), 8)),
        value,
    )


def mount_observation() -> dict[str, object]:
    mounts = []
    for line in Path('/proc/self/mountinfo').read_text().splitlines():
        fields = line.split()
        separator = fields.index('-')
        mountpoint = Path(unescape_mount_field(fields[4]))
        options = set(fields[5].split(','))
        options.update(fields[separator + 3].split(','))
        mounts.append({
            'mountpoint': str(mountpoint),
            'options': sorted(options),
            'filesystem': fields[separator + 1],
        })

    def selected_mount(path: Path) -> dict[str, object] | None:
        matches = [
            mount for mount in mounts
            if path == Path(mount['mountpoint'])
            or Path(mount['mountpoint']) in path.parents
        ]
        return (
            max(matches, key=lambda mount: len(mount['mountpoint']))
            if matches else None
        )

    return {
        'root': selected_mount(Path('/')),
        'tmp': selected_mount(Path('/tmp')),
    }


def check_container_mounts(failures: list[str]) -> None:
    expected = {'root_read_only': True, 'tmp_noexec': True}

    def observe() -> dict[str, object]:
        mounts = mount_observation()
        root = mounts['root'] or {}
        temporary = mounts['tmp'] or {}
        root_read_only = 'ro' in root.get('options', [])
        tmp_noexec = (
            temporary.get('mountpoint') != '/'
            and 'noexec' in temporary.get('options', [])
        )
        return {
            'root_read_only': root_read_only,
            'tmp_noexec': tmp_noexec,
            'mounts': mounts,
        }

    try:
        observed = observe()
        passed = all(observed[key] == value for key, value in expected.items())
    except Exception as error:
        observed = {
            'error': type(error).__name__,
            'detail': str(error)[:240],
        }
        passed = False
    report_check(
        failures, 'container_mounts', expected, observed, passed,
    )


def check_image_inputs(failures: list[str]) -> None:
    expected = {
        'HOME': '/tmp',
        'TMPDIR': '/tmp',
        'JAVA_TOOL_OPTIONS': GRADLE_NATIVE_POLICY,
    }
    observed = {
        'HOME': os.environ.get('HOME'),
        'TMPDIR': os.environ.get('TMPDIR'),
        'JAVA_TOOL_OPTIONS': os.environ.get('JAVA_TOOL_OPTIONS'),
    }
    report_check(
        failures, 'runner_environment', expected, observed,
        observed == expected,
    )

    expected_paths = {
        'gradle': '/opt/gradle/bin/gradle executable',
        'source': '/opt/project directory',
        'dependency_cache': '/opt/gradle-ro-dependency-cache directory',
    }
    observed_paths = {
        'gradle': {
            'exists': GRADLE.is_file(),
            'executable': os.access(GRADLE, os.X_OK),
        },
        'source': SOURCE.is_dir(),
        'dependency_cache': READ_ONLY_DEP_CACHE.is_dir(),
    }
    passed = (
        observed_paths['gradle']['exists']
        and observed_paths['gradle']['executable']
        and observed_paths['source']
        and observed_paths['dependency_cache']
    )
    report_check(
        failures, 'image_inputs', expected_paths, observed_paths, passed,
    )


def check_aapt2_location(failures: list[str]) -> None:
    observed = {
        'path': str(AAPT2_OVERRIDE),
        'is_file': AAPT2_OVERRIDE.is_file(),
        'executable': os.access(AAPT2_OVERRIDE, os.X_OK),
        'outside_tmp': Path('/tmp') not in AAPT2_OVERRIDE.parents,
    }
    report_check(
        failures, 'aapt2_location',
        'executable image-root file outside /tmp', observed,
        observed['is_file'] and observed['executable']
        and observed['outside_tmp'],
    )


def run_focused_test(
    failures: list[str], project: Path,
) -> int:
    environment = os.environ.copy()
    environment.update({
        'ANDROID_HOME': '/opt/android-sdk',
        'ANDROID_SDK_ROOT': '/opt/android-sdk',
        'ANDROID_USER_HOME': '/tmp/.android',
        'GRADLE_USER_HOME': '/tmp/gradle-home',
        'GRADLE_RO_DEP_CACHE': str(READ_ONLY_DEP_CACHE),
        'JAVA_HOME': '/opt/java/openjdk',
    })
    command = [
        '/bin/sh', str(GRADLE), '--no-daemon', '--offline',
        '--console=plain', '--max-workers=4', '--no-watch-fs', '--stacktrace',
        '-Pandroid.builder.sdkDownload=false',
        f'-Pandroid.aapt2FromMavenOverride={AAPT2_OVERRIDE}', *GRADLE_ARGS,
    ]
    print(
        'SERVER2_PROBE_COMMAND='
        + json.dumps(command, separators=(',', ':')),
        flush=True,
    )
    try:
        process = subprocess.Popen(
            command,
            cwd=project,
            env=environment,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            bufsize=0,
        )
        if process.stdout is None:
            report_check(
                failures, 'focused_gradle_output', 'stdout pipe created',
                {'stdout_pipe_created': False, 'pid': process.pid}, False,
            )
            process.kill()
            process.wait()
            return 1
        tail = bytearray()
        total_output_bytes = 0
        while chunk := process.stdout.read(8192):
            total_output_bytes += len(chunk)
            tail.extend(chunk)
            excess = len(tail) - MAX_GRADLE_LOG_TAIL_BYTES
            if excess > 0:
                del tail[:excess]
        exit_code = process.wait()
        print(
            'SERVER2_GRADLE_LOG_TAIL_BEGIN '
            f'total_bytes={total_output_bytes} '
            f'shown_bytes={len(tail)}',
            flush=True,
        )
        output = tail.decode('utf-8', errors='replace')
        sys.stdout.write(output)
        if output and not output.endswith('\n'):
            sys.stdout.write('\n')
        print('SERVER2_GRADLE_LOG_TAIL_END', flush=True)
        report_check(
            failures, 'focused_gradle_test', 'exit code 0',
            {
                'exit_code': exit_code,
                'log_tail_bytes': len(tail),
                'log_total_bytes': total_output_bytes,
            },
            exit_code == 0,
        )
        return exit_code
    except (OSError, subprocess.SubprocessError) as error:
        observed = {
            'error': type(error).__name__,
            'detail': str(error)[:240],
        }
        report_check(
            failures, 'focused_gradle_test', 'exit code 0', observed, False,
        )
        return 1


def main() -> int:
    failures: list[str] = []
    check_container_mounts(failures)
    check_image_inputs(failures)
    check_aapt2_location(failures)
    check_aapt2_version(failures, prefix='probe_aapt2')
    check_read_only_dependency_cache(failures, prefix='probe_cache')

    capacity, initial = tmp_usage()
    state = {'peak': initial}
    finished = threading.Event()

    def sample_tmp() -> None:
        while not finished.is_set():
            current_capacity, used = tmp_usage()
            state['peak'] = max(state['peak'], used)
            state['capacity'] = current_capacity
            finished.wait(0.25)

    sampler = threading.Thread(target=sample_tmp, daemon=True)
    sampler.start()
    project = Path('/tmp') / f'lightnovelreader-{uuid.uuid4().hex}'
    exit_code = 1
    copied = False
    try:
        shutil.copytree(
            SOURCE,
            project,
            ignore=shutil.ignore_patterns('.git', '.gradle', 'build'),
        )
        copied = True
        report_check(
            failures, 'source_copy', 'source copied under /tmp',
            {'project': str(project), 'exists': project.is_dir()},
            project.is_dir(),
        )
    except OSError as error:
        report_check(
            failures, 'source_copy', 'source copied under /tmp',
            {'error': type(error).__name__, 'detail': str(error)[:240]}, False,
        )

    try:
        if copied and GRADLE.is_file():
            exit_code = run_focused_test(failures, project)
        else:
            report_check(
                failures, 'focused_gradle_test', 'exit code 0',
                'not run: source copy or Gradle launcher unavailable', False,
                skipped=True,
            )
            exit_code = 1
    finally:
        finished.set()
        sampler.join(timeout=2)

    check_sdk_package_set(failures, prefix='post_test_sdk')
    final_capacity, final = tmp_usage()
    state['peak'] = max(state['peak'], final)
    effective_capacity = max(capacity, final_capacity)
    report_check(
        failures, 'tmp_capacity', EXPECTED_TMP_BYTES,
        effective_capacity, effective_capacity == EXPECTED_TMP_BYTES,
    )
    measurement = {
        'schema_version': 1,
        'probe': 'focused_ColorTest',
        'gradle_exit_code': exit_code,
        'tmp_capacity_bytes': effective_capacity,
        'tmp_initial_used_bytes': initial,
        'tmp_peak_used_bytes': state['peak'],
        'tmp_final_used_bytes': final,
        'tmp_peak_remaining_bytes': effective_capacity - state['peak'],
    }
    print(
        'SERVER2_PROBE_MEASUREMENTS='
        + json.dumps(measurement, sort_keys=True, separators=(',', ':')),
        flush=True,
    )
    if failures:
        names = [
            line.split(' name=', 1)[1].split(' ', 1)[0]
            for line in failures
        ]
        print('SERVER2_PROBE_FAILURES=' + diagnostic_value(names), flush=True)
        return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
