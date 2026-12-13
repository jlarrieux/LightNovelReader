#!/usr/bin/env python3
"""Build and return the debug APK inside the isolated Docker VM runner."""

from __future__ import annotations

import hashlib
import json
import os
import queue
import shutil
import subprocess
import sys
import tempfile
import threading
from pathlib import Path


SOURCE = Path('/opt/project')
GRADLE = Path('/opt/gradle/bin/gradle')
DEPENDENCY_CACHE = Path('/opt/gradle-ro-dependency-cache')
ANDROID_HOME = Path('/opt/android-sdk')
AAPT2 = Path('/opt/gradle-tools/aapt2')
GRADLE_TRANSFORM_SEED = Path(
    '/opt/gradle-transform-seed/caches/9.3.1/transforms'
)
OUTPUT = Path('/tmp/docker-vm-builder-output/app-debug.apk')
TMP_ROOT = Path('/tmp')
TMP_BREAKDOWN_INTERVAL_BYTES = 25_000_000
MIN_TMP_CAPACITY_BYTES = 1_073_741_824
MAX_LOG_TAIL_BYTES = 64 * 1024
MAX_TMP_BREAKDOWN_ENTRIES = 30
MAX_TMP_BREAKDOWN_DEPTH = 6
TRANSFORMS_RELATIVE_PATH = Path('caches/9.3.1/transforms')


def tmp_usage() -> tuple[int, int]:
    stats = os.statvfs('/tmp')
    capacity = stats.f_frsize * stats.f_blocks
    return capacity, capacity - stats.f_frsize * stats.f_bfree


def memory_peak() -> int | None:
    candidates = (
        Path('/sys/fs/cgroup/memory.peak'),
        Path('/sys/fs/cgroup/memory/memory.max_usage_in_bytes'),
    )
    for path in candidates:
        try:
            value = path.read_text(encoding='ascii').strip()
            if value.isdigit():
                return int(value)
        except OSError:
            pass
    return None


def tmp_breakdown(tmp_root: Path, label: str) -> None:
    """Print a bounded allocated-blocks summary without writing to /tmp."""
    try:
        totals: dict[Path, int] = {}
        for current, directories, files in os.walk(tmp_root):
            current_path = Path(current)
            relative_parts = current_path.relative_to(tmp_root).parts
            depth = len(relative_parts)
            directories.sort()
            for name in files:
                path = current_path / name
                try:
                    info = path.stat(follow_symlinks=False)
                except OSError:
                    continue
                allocated = info.st_blocks * 512
                for level in range(min(depth, MAX_TMP_BREAKDOWN_DEPTH) + 1):
                    ancestor = Path(*relative_parts[:level])
                    totals[ancestor] = totals.get(ancestor, 0) + allocated
        largest = sorted(
            totals.items(), key=lambda item: (-item[1], str(item[0])),
        )[:MAX_TMP_BREAKDOWN_ENTRIES]
        entries = [
            {'path': str(path) or '.', 'allocated_bytes': size}
            for path, size in largest
        ]
        print(
            f'ASSEMBLE_TMP_BREAKDOWN label={label} '
            + json.dumps(entries, separators=(',', ':')), flush=True,
        )
    except Exception as error:
        print(
            'ASSEMBLE_TMP_BREAKDOWN unavailable='
            f'{type(error).__name__}', flush=True,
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
        ':app:assembleDebug',
    ]
    print(
        'ASSEMBLE_COMMAND='
        + json.dumps(command, separators=(',', ':')),
        flush=True,
    )
    process = subprocess.Popen(
        command, cwd=project, env=environment, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, bufsize=0,
    )
    if process.stdout is None:
        process.kill()
        process.wait()
        raise RuntimeError('Gradle output pipe is unavailable')
    tail = bytearray()
    total = 0
    while chunk := process.stdout.read(8192):
        total += len(chunk)
        tail.extend(chunk)
        if len(tail) > MAX_LOG_TAIL_BYTES:
            del tail[:len(tail) - MAX_LOG_TAIL_BYTES]
    result = process.wait()
    rendered = tail.decode('utf-8', errors='replace')
    print(
        f'ASSEMBLE_GRADLE_OUTPUT_TAIL_BEGIN total_bytes={total} '
        f'shown_bytes={len(tail)}', flush=True,
    )
    sys.stdout.write(rendered)
    if rendered and not rendered.endswith('\n'):
        sys.stdout.write('\n')
    print('ASSEMBLE_GRADLE_OUTPUT_TAIL_END', flush=True)
    print(f'ASSEMBLE_GRADLE_EXIT_CODE={result}', flush=True)
    return result


def allocated_tree_bytes(path: Path) -> int:
    total = 0
    for current, directories, files in os.walk(path, followlinks=False):
        directories[:] = [
            name for name in directories
            if not (Path(current) / name).is_symlink()
        ]
        for name in files:
            try:
                total += (Path(current) / name).lstat().st_blocks * 512
            except OSError:
                continue
    return total


def link_transform_seed(gradle_home: Path, seed_root: Path) -> int:
    """Link seeded transform workspaces without replacing Gradle's cache root."""
    destination = gradle_home / TRANSFORMS_RELATIVE_PATH
    destination.mkdir(parents=True)
    seeded = 0
    for workspace in sorted(seed_root.iterdir()):
        target = destination / workspace.name
        if workspace.is_dir() and not workspace.is_symlink():
            target.symlink_to(workspace, target_is_directory=True)
            seeded += 1
        elif workspace.is_file():
            shutil.copyfile(workspace, target)
    if not seeded:
        raise RuntimeError('transform seed contains no workspace directories')
    return seeded


def report_transform_workspaces(gradle_home: Path, seeded: int) -> None:
    root = gradle_home / TRANSFORMS_RELATIVE_PATH
    symlinks = 0
    new_directories = 0
    seeded_bytes = 0
    new_bytes = 0
    try:
        for workspace in root.iterdir():
            if workspace.is_symlink():
                symlinks += 1
                seeded_bytes += allocated_tree_bytes(workspace.resolve())
            elif workspace.is_dir():
                new_directories += 1
                new_bytes += allocated_tree_bytes(workspace)
        print(
            'ASSEMBLE_TRANSFORM_WORKSPACES '
            f'seeded_links={symlinks} expected_seeded={seeded} '
            f'seeded_allocated_bytes={seeded_bytes} '
            f'new_real_directories={new_directories} '
            f'new_allocated_bytes={new_bytes}',
            flush=True,
        )
    except OSError as error:
        print(
            'ASSEMBLE_TRANSFORM_WORKSPACES unavailable='
            f'{type(error).__name__}', flush=True,
        )


def main() -> int:
    capacity, initial = tmp_usage()
    state = {'capacity': capacity, 'peak': initial}
    finished = threading.Event()
    work_root: Path | None = None
    last_breakdown_high = initial
    breakdown_requests: queue.Queue[str | None] = queue.Queue(maxsize=1)

    def breakdown_worker() -> None:
        while True:
            label = breakdown_requests.get()
            try:
                if label is None:
                    return
                tmp_breakdown(TMP_ROOT, label)
            finally:
                breakdown_requests.task_done()

    breakdown_thread = threading.Thread(target=breakdown_worker, daemon=True)
    breakdown_thread.start()

    def sample_tmp() -> None:
        nonlocal last_breakdown_high
        while not finished.is_set():
            try:
                observed_capacity, used = tmp_usage()
                state['capacity'] = observed_capacity
                state['peak'] = max(state['peak'], used)
                if used - last_breakdown_high >= TMP_BREAKDOWN_INTERVAL_BYTES:
                    try:
                        breakdown_requests.put_nowait('near_peak')
                    except queue.Full:
                        pass
                    else:
                        last_breakdown_high = used
            except OSError:
                pass
            finished.wait(0.25)

    sampler = threading.Thread(target=sample_tmp, daemon=True)
    sampler.start()
    exit_code = 1
    try:
        print(
            'ASSEMBLE_TMP_CAPACITY '
            f'observed_bytes={capacity} '
            f'minimum_bytes={MIN_TMP_CAPACITY_BYTES}',
            flush=True,
        )
        if capacity < MIN_TMP_CAPACITY_BYTES:
            raise RuntimeError('runner /tmp capacity is below 1 GiB minimum')
        if not GRADLE.is_file() or not ANDROID_HOME.is_dir():
            raise RuntimeError('prepared Gradle or SDK input is missing')
        if not DEPENDENCY_CACHE.is_dir() or not AAPT2.is_file():
            raise RuntimeError('prepared offline dependencies are missing')
        work_root = Path(tempfile.mkdtemp(prefix='assemble-', dir='/tmp'))
        project = work_root / 'project'
        shutil.copytree(
            SOURCE, project,
            ignore=shutil.ignore_patterns(
                '.git', '.gradle', 'build', 'local.properties',
            ),
        )
        gradle_home = work_root / 'gradle-home'
        gradle_home.mkdir()
        seeded = link_transform_seed(gradle_home, GRADLE_TRANSFORM_SEED)
        exit_code = run_gradle(project, gradle_home)
        report_transform_workspaces(gradle_home, seeded)
        if exit_code != 0:
            return exit_code
        built = project / 'app/build/outputs/apk/debug/app-debug.apk'
        if not built.is_file() or built.is_symlink():
            raise RuntimeError('debug APK is missing')
        OUTPUT.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(built, OUTPUT)
        digest = hashlib.sha256()
        size = 0
        with OUTPUT.open('rb') as apk:
            while chunk := apk.read(1024 * 1024):
                digest.update(chunk)
                size += len(chunk)
        print(
            f'ASSEMBLE_APK size_bytes={size} sha256={digest.hexdigest()}',
            flush=True,
        )
        return 0
    except (OSError, RuntimeError, subprocess.SubprocessError) as error:
        print(
            'ASSEMBLE_ENTRY result=failed '
            f'reason={type(error).__name__}', flush=True,
        )
        return 1
    finally:
        finished.set()
        sampler.join()
        breakdown_requests.put('final')
        breakdown_requests.join()
        breakdown_requests.put(None)
        breakdown_requests.join()
        breakdown_thread.join()
        final_capacity, final = tmp_usage()
        state['peak'] = max(state['peak'], final)
        measurement = {
            'schema_version': 1,
            'tmp_capacity_bytes': max(state['capacity'], final_capacity),
            'tmp_initial_used_bytes': initial,
            'tmp_peak_used_bytes': state['peak'],
            'tmp_final_used_bytes': final,
            'tmp_peak_remaining_bytes': (
                max(state['capacity'], final_capacity) - state['peak']
            ),
            'tmp_final_remaining_bytes': final_capacity - final,
        }
        print(
            'SERVER2_TMP_MEASUREMENTS='
            + json.dumps(measurement, sort_keys=True, separators=(',', ':')),
            flush=True,
        )
        peak = memory_peak()
        if peak is not None:
            print(f'ASSEMBLE_MEMORY_PEAK_BYTES={peak}', flush=True)


if __name__ == '__main__':
    raise SystemExit(main())
