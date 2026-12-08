#!/usr/local/bin/python3
"""Install pinned Android inputs and prefetch assemble dependencies."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path, PurePosixPath

from server2_image_bootstrap import (
    ANDROID_HOME,
    AAPT2_OVERRIDE,
    GRADLE_HOME,
    GRADLE_RO_CACHE,
    ROOT,
    GRADLE_VERIFICATION_METADATA,
    check_aapt2_version,
    export_aapt2,
    freeze_tree,
    install_gradle,
    install_route_verification_metadata,
    prepare_read_only_dependency_cache,
    raise_check_failures,
    require,
)
PIN_FILE = ROOT / 'scripts/android-sdk-pins.json'
SDK_LICENSE_HASH = '24333f8a63b6825ea9c5514f83c2829b004d1fee'
SDK_DOWNLOAD_PROPERTY = '-Pandroid.builder.sdkDownload=false'
GRADLE_NATIVE_POLICY = '-Dorg.gradle.native=false'
MAX_ARCHIVE_BYTES = 100_000_000
GRADLE_TRANSFORM_SEED = Path('/opt/gradle-transform-seed')
GRADLE_TRANSFORM_BUILD_HOME = Path('/opt/gradle-transform-build-home')
GRADLE_TRANSFORMS = Path('caches/9.3.1/transforms')
MAX_ERROR_MESSAGE_CHARS = 320
REQUIRED_BUILD_TOOLS = {'aapt', 'aapt2', 'aidl', 'zipalign', 'd8', 'apksigner'}


def verified_download(package: dict[str, object], destination: Path) -> None:
    expected_url = package.get('url')
    expected_size = package.get('size_bytes')
    expected_sha256 = package.get('sha256')
    expected_sha1 = package.get('sha1')
    require(
        'SDK archive pins',
        isinstance(expected_url, str)
        and expected_url.startswith(
            'https://dl.google.com/android/repository/'
        )
        and type(expected_size) is int
        and 0 < expected_size <= MAX_ARCHIVE_BYTES
        and isinstance(expected_sha256, str)
        and re.fullmatch(r'[0-9a-f]{64}', expected_sha256) is not None
        and isinstance(expected_sha1, str)
        and re.fullmatch(r'[0-9a-f]{40}', expected_sha1) is not None,
        'URL, positive bounded size, SHA-256 and SHA-1 pins',
        package,
    )
    sha256 = hashlib.sha256()
    sha1 = hashlib.sha1()
    size = 0
    with urllib.request.urlopen(expected_url, timeout=60) as response:
        with destination.open('wb') as output:
            while chunk := response.read(1024 * 1024):
                size += len(chunk)
                if size > expected_size:
                    break
                sha256.update(chunk)
                sha1.update(chunk)
                output.write(chunk)
    observed = {
        'size_bytes': size,
        'sha256': sha256.hexdigest(),
        'sha1': sha1.hexdigest(),
    }
    expected = {
        'size_bytes': expected_size,
        'sha256': expected_sha256,
        'sha1': expected_sha1,
    }
    if observed != expected:
        destination.unlink(missing_ok=True)
        require('SDK archive payload', False, expected, observed)


def extract_checked(archive: Path, destination: Path) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    root = destination.resolve()
    with zipfile.ZipFile(archive) as zipped:
        members = zipped.infolist()
        for member in members:
            name = PurePosixPath(member.filename)
            target = (destination / Path(*name.parts)).resolve()
            if (
                name.is_absolute()
                or '..' in name.parts
                or (target != root and root not in target.parents)
            ):
                raise RuntimeError(
                    f'unsafe SDK archive path: {member.filename}'
                )
        zipped.extractall(destination)
        for member in members:
            relative = PurePosixPath(member.filename).parts
            target = destination.joinpath(*relative)
            mode = (member.external_attr >> 16) & 0o777
            if mode:
                target.chmod(mode)


def load_pins() -> list[dict[str, object]]:
    pins = json.loads(PIN_FILE.read_text(encoding='utf-8'))
    require(
        'SDK pin schema',
        isinstance(pins, dict)
        and pins.get('schema_version') == 1
        and isinstance(pins.get('provenance'), dict)
        and pins['provenance'].get('read_date') == '2026-12-07'
        and pins['provenance'].get('index_sha256')
        == 'de8aaf2a6355ea5e120a5a975cbaad57097c1f630a67cd42ad927ca7972013f0'
        and isinstance(pins.get('packages'), list)
        and len(pins['packages']) == 2,
        'schema 1 provenance and two SDK package pins',
        pins,
    )
    return pins['packages']


def install_sdk() -> None:
    packages = load_pins()
    (ANDROID_HOME / 'licenses').mkdir(parents=True, exist_ok=True)
    (ANDROID_HOME / 'licenses/android-sdk-license').write_text(
        f'{SDK_LICENSE_HASH}\n', encoding='ascii',
    )
    for package in packages:
        archive = Path('/tmp') / Path(str(package['url'])).name
        extracted_name = str(package['install_path']).replace('/', '-')
        extracted = Path('/tmp') / f'sdk-{extracted_name}'
        install_path = ANDROID_HOME / str(package['install_path'])
        verified_download(package, archive)
        extract_checked(archive, extracted)
        archive.unlink()
        source = extracted / str(package['archive_root'])
        require(
            'SDK archive root', source.is_dir(),
            str(package['archive_root']),
            'directory present' if source.is_dir() else 'missing',
        )
        metadata_path = source / 'source.properties'
        metadata = {}
        for line in metadata_path.read_text(encoding='utf-8').splitlines():
            if '=' in line and not line.lstrip().startswith(('#', '!')):
                key, value = line.split('=', 1)
                metadata[key.strip()] = value.strip()
        require(
            'SDK package identity',
            metadata.get('Pkg.Revision') == package['revision'],
            package['revision'], metadata.get('Pkg.Revision'),
        )
        if package['path'] == 'platforms;android-36':
            require(
                'Android platform metadata path',
                metadata.get('AndroidVersion.ApiLevel') == '36',
                '36', metadata.get('AndroidVersion.ApiLevel'),
            )
        install_path.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(str(source), install_path)
        shutil.rmtree(extracted)
        required = (
            ('android.jar',) if package['path'] == 'platforms;android-36'
            else ('aapt2', 'aidl', 'zipalign', 'source.properties')
        )
        for entry in required:
            candidate = install_path / entry
            require(
                f'SDK required entry {entry}', candidate.is_file(),
                'regular file',
                'present' if candidate.is_file() else 'missing',
            )
    build_tools = ANDROID_HOME / 'build-tools/36.0.0'
    check_build_tools_executables(build_tools)


def check_build_tools_executables(build_tools: Path) -> None:
    executable_names = {
        path.name for path in build_tools.rglob('*')
        if path.is_file() and path.stat().st_mode & stat.S_IXUSR
    }
    missing = sorted(REQUIRED_BUILD_TOOLS - executable_names)
    require(
        'build-tools required executables', not missing,
        sorted(REQUIRED_BUILD_TOOLS), sorted(executable_names),
    )


def bootstrap_failure_message(error: Exception) -> str:
    detail = ' '.join(str(error).split())[:MAX_ERROR_MESSAGE_CHARS]
    return (
        'ASSEMBLE_IMAGE_BOOTSTRAP result=failed '
        f'error={type(error).__name__} detail={detail}'
    )


def run_gradle(gradle: Path, generate_metadata: bool) -> None:
    environment = os.environ.copy()
    environment.update({
        'ANDROID_HOME': str(ANDROID_HOME),
        'ANDROID_SDK_ROOT': str(ANDROID_HOME),
        'GRADLE_USER_HOME': str(GRADLE_HOME),
        'JAVA_HOME': '/opt/java/openjdk',
    })
    command = [
        '/bin/sh', str(gradle), '--no-daemon', '--console=plain',
        '--max-workers=4', SDK_DOWNLOAD_PROPERTY,
    ]
    if not generate_metadata:
        command.append('--dependency-verification=strict')
    command.append(':app:assembleDebug')
    if generate_metadata:
        command.extend(['--write-verification-metadata', 'sha256'])
    result = subprocess.run(
        command, cwd=ROOT, env=environment, check=False, timeout=2400,
    )
    require('assemble prefetch', result.returncode == 0, 0, result.returncode)


def seed_transform_cache(gradle: Path) -> None:
    """Prepare immutable transform workspaces using the runtime Gradle flags."""
    environment = os.environ.copy()
    environment.update({
        'ANDROID_HOME': str(ANDROID_HOME),
        'ANDROID_SDK_ROOT': str(ANDROID_HOME),
        'ANDROID_USER_HOME': '/tmp/.android',
        'GRADLE_USER_HOME': str(GRADLE_TRANSFORM_BUILD_HOME),
        'GRADLE_RO_DEP_CACHE': str(GRADLE_RO_CACHE),
        'HOME': '/tmp',
        'TMPDIR': '/tmp',
        'JAVA_HOME': '/opt/java/openjdk',
    })
    command = [
        '/bin/sh', str(gradle), '--no-daemon', '--offline',
        '--console=plain', '--max-workers=4', '--no-watch-fs',
        '--dependency-verification=strict', SDK_DOWNLOAD_PROPERTY,
        f'-Pandroid.aapt2FromMavenOverride={AAPT2_OVERRIDE}',
        ':app:assembleDebug',
    ]
    result = subprocess.run(
        command, cwd=ROOT, env=environment, check=False, timeout=2400,
    )
    require('offline transform seed assemble', result.returncode == 0,
            0, result.returncode)

    source = GRADLE_TRANSFORM_BUILD_HOME / GRADLE_TRANSFORMS
    destination = GRADLE_TRANSFORM_SEED / GRADLE_TRANSFORMS
    require(
        'Gradle transform cache source', source.is_dir(), str(source),
        'directory present' if source.is_dir() else 'missing',
    )
    workspaces = [
        path for path in source.iterdir()
        if path.is_dir() and not path.is_symlink()
    ]
    require(
        'Gradle transform cache workspaces', bool(workspaces),
        'one or more workspace directories', len(workspaces),
    )
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copytree(source, destination)
    for pattern in ('*.lock', 'gc.properties'):
        for transient in destination.rglob(pattern):
            transient.unlink()
    freeze_tree(destination)
    shutil.rmtree(GRADLE_TRANSFORM_BUILD_HOME)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--generate-metadata', action='store_true')
    generate = parser.parse_args().generate_metadata
    require(
        'Gradle native integration policy',
        os.environ.get('JAVA_TOOL_OPTIONS') == GRADLE_NATIVE_POLICY,
        GRADLE_NATIVE_POLICY, os.environ.get('JAVA_TOOL_OPTIONS'),
    )
    install_route_verification_metadata()
    ANDROID_HOME.mkdir(parents=True, exist_ok=True)
    GRADLE_HOME.mkdir(parents=True, exist_ok=True)
    gradle = install_gradle()
    install_sdk()
    run_gradle(gradle, generate)
    if generate:
        metadata = ROOT / 'gradle/verification-metadata.xml'
        require(
            'generated verification metadata', metadata.is_file(),
            'regular metadata XML',
            'present' if metadata.is_file() else 'missing',
        )
        shutil.rmtree(ROOT / 'app/build', ignore_errors=True)
        return

    shutil.rmtree(ROOT / 'app/build', ignore_errors=True)
    failures: list[str] = []
    export_aapt2(failures)
    prepare_read_only_dependency_cache(failures)
    check_aapt2_version(failures)
    raise_check_failures('assemble image preparation', failures)
    seed_transform_cache(gradle)
    shutil.rmtree(ROOT / 'app/build', ignore_errors=True)


if __name__ == '__main__':
    try:
        main()
    except (
        OSError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile,
    ) as error:
        print(bootstrap_failure_message(error))
        sys.exit(1)
