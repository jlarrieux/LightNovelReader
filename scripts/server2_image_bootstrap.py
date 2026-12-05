#!/usr/local/bin/python3
"""Install pinned tool archives and prefetch the unit-test dependencies."""

from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path, PurePosixPath


ROOT = Path('/opt/project')
ANDROID_HOME = Path('/opt/android-sdk')
GRADLE_HOME = Path('/opt/gradle-home')
GRADLE_RO_CACHE = Path('/opt/gradle-ro-dependency-cache')
ROUTE_VERIFICATION_METADATA = (
    ROOT / 'scripts/server2-verification-metadata.xml'
)
GRADLE_VERIFICATION_METADATA = ROOT / 'gradle/verification-metadata.xml'
PREFETCH_SCRIPT = ROOT / 'scripts/server2-prefetch.init.gradle'
WRAPPER_PROPERTIES = ROOT / 'gradle/wrapper/gradle-wrapper.properties'
ANDROID_TOOLS_URL = (
    'https://dl.google.com/android/repository/'
    'commandlinetools-linux-15859902_latest.zip'
)
ANDROID_TOOLS_SHA256 = (
    '4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583'
)
CMDLINE_TOOLS_REVISION = '22.0'
SDK_LICENSE_HASH = '24333f8a63b6825ea9c5514f83c2829b004d1fee'
SDK_PACKAGES = ('platforms;android-36', 'build-tools;36.0.0')
CMDLINE_TOOLS_PACKAGE = 'cmdline-tools;22.0'
SDK_PACKAGE_ROOTS = {'build-tools', 'cmdline-tools', 'platforms'}
SDK_ROOT_DIRECTORIES = {
    'build-tools', 'cmdline-tools', 'licenses', 'platforms',
}
SDK_ROOT_OPTIONAL_FILE = '.knownPackages'
SDK_ROOT_OPTIONAL_FILE_MAX_BYTES = 64 * 1024
SDK_DOWNLOAD_PROPERTY = '-Pandroid.builder.sdkDownload=false'
GRADLE_NATIVE_POLICY = '-Dorg.gradle.native=false'
AAPT2_CACHE = (
    GRADLE_HOME / 'caches/modules-2/files-2.1/com.android.tools.build/aapt2'
)
AAPT2_OVERRIDE = Path('/opt/gradle-tools/aapt2')
MAX_DIAGNOSTIC_CHARS = 320


def diagnostic_value(value: object) -> str:
    rendered = json.dumps(
        value, sort_keys=True, ensure_ascii=True, default=str,
    )
    if len(rendered) > MAX_DIAGNOSTIC_CHARS:
        return rendered[:MAX_DIAGNOSTIC_CHARS - 3] + '...'
    return rendered


def require(
    label: str, condition: bool, expected: object, observed: object,
) -> None:
    if not condition:
        raise RuntimeError(
            f'{label}: expected={diagnostic_value(expected)} '
            f'observed={diagnostic_value(observed)}'
        )


def report_check(
    failures: list[str], name: str, expected: object, observed: object,
    passed: bool, skipped: bool = False,
) -> None:
    state = 'SKIP' if skipped else 'PASS' if passed else 'FAIL'
    line = (
        f'SERVER2_CHECK name={name} result={state} '
        f'expected={diagnostic_value(expected)} '
        f'observed={diagnostic_value(observed)}'
    )
    print(line, flush=True)
    if not passed and not skipped:
        failures.append(line)


def observe_check(
    failures: list[str], name: str, expected: object, observe,
    validate,
) -> tuple[bool, object]:
    try:
        observed = observe()
        passed = bool(validate(observed))
    except Exception as error:
        observed = {
            'error': type(error).__name__,
            'detail': str(error)[:MAX_DIAGNOSTIC_CHARS],
        }
        passed = False
    report_check(failures, name, expected, observed, passed)
    return passed, observed


def raise_check_failures(label: str, failures: list[str]) -> None:
    if failures:
        details = '; '.join(failures)
        raise RuntimeError(
            f'{label}: expected=all checks pass observed={details}'
        )


def download_verified(
    url: str, expected_sha256: str, destination: Path
) -> None:
    digest = hashlib.sha256()
    with urllib.request.urlopen(url, timeout=60) as response:
        with destination.open('wb') as output:
            while chunk := response.read(1024 * 1024):
                digest.update(chunk)
                output.write(chunk)
    if digest.hexdigest() != expected_sha256:
        destination.unlink(missing_ok=True)
        require(
            f'{destination.name} SHA-256', False, expected_sha256,
            digest.hexdigest(),
        )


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
                require(
                    'archive member path', False,
                    'relative path contained under extraction root',
                    member.filename,
                )
        zipped.extractall(destination)


def read_properties(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for line in path.read_text(encoding='utf-8').splitlines():
        if not line or line.startswith(('#', '!')) or '=' not in line:
            continue
        key, value = line.split('=', 1)
        values[key.strip()] = value.strip().replace('\\:', ':')
    return values


def install_route_verification_metadata() -> None:
    require(
        'default Gradle verification path absent before staging',
        not GRADLE_VERIFICATION_METADATA.exists()
        and not GRADLE_VERIFICATION_METADATA.is_symlink(),
        'no gradle/verification-metadata.xml in source checkout',
        'already present',
    )
    source_stat = ROUTE_VERIFICATION_METADATA.lstat()
    require(
        'route verification metadata source',
        stat.S_ISREG(source_stat.st_mode) and source_stat.st_size > 0,
        'non-empty regular scripts/server2-verification-metadata.xml',
        {
            'regular': stat.S_ISREG(source_stat.st_mode),
            'size': source_stat.st_size,
        },
    )
    source_bytes = ROUTE_VERIFICATION_METADATA.read_bytes()
    source_digest = hashlib.sha256(source_bytes).hexdigest()
    GRADLE_VERIFICATION_METADATA.write_bytes(source_bytes)
    staged_bytes = GRADLE_VERIFICATION_METADATA.read_bytes()
    staged_digest = hashlib.sha256(staged_bytes).hexdigest()
    require(
        'staged Gradle verification metadata bytes',
        staged_bytes == source_bytes and staged_digest == source_digest,
        source_digest, staged_digest,
    )
    print(
        'SERVER2_VERIFICATION_METADATA '
        f'sha256={source_digest} bytes={len(source_bytes)}',
        flush=True,
    )


def sdk_manifest_observation() -> dict[str, list[str]]:
    installed = []
    malformed = []
    for manifest in sorted(ANDROID_HOME.rglob('package.xml')):
        try:
            root = ET.parse(manifest).getroot()
        except (ET.ParseError, OSError):
            malformed.append(str(manifest.relative_to(ANDROID_HOME)))
            continue
        for element in root.iter():
            if element.tag.rsplit('}', 1)[-1] == 'localPackage':
                package_path = element.attrib.get('path')
                if package_path:
                    installed.append(package_path)
    return {'installed': sorted(installed), 'malformed': malformed}


def sdk_root_observation(sdk_root: Path = ANDROID_HOME) -> list[dict[str, object]]:
    entries: list[dict[str, object]] = []
    for child in sdk_root.iterdir():
        child_stat = child.lstat()
        mode = child_stat.st_mode
        if stat.S_ISLNK(mode):
            kind = 'symlink'
        elif stat.S_ISDIR(mode):
            kind = 'directory'
        elif stat.S_ISREG(mode):
            kind = 'file'
        else:
            kind = 'other'
        entry: dict[str, object] = {'name': child.name, 'kind': kind}
        if child.name == SDK_ROOT_OPTIONAL_FILE and kind == 'file':
            entry['size_bytes'] = child_stat.st_size
        entries.append(entry)
    return sorted(entries, key=lambda entry: entry['name'])


def sdk_root_observation_is_valid(entries: object) -> bool:
    if not isinstance(entries, list):
        return False

    names: list[str] = []
    for entry in entries:
        if not isinstance(entry, dict):
            return False
        name = entry.get('name')
        kind = entry.get('kind')
        if not isinstance(name, str):
            return False
        names.append(name)

        if name in SDK_ROOT_DIRECTORIES:
            if kind != 'directory' or set(entry) != {'name', 'kind'}:
                return False
        elif name == SDK_ROOT_OPTIONAL_FILE:
            size_bytes = entry.get('size_bytes')
            if (
                kind != 'file'
                or type(size_bytes) is not int
                or size_bytes < 0
                or size_bytes > SDK_ROOT_OPTIONAL_FILE_MAX_BYTES
                or set(entry) != {'name', 'kind', 'size_bytes'}
            ):
                return False
        else:
            return False

    required_roots = SDK_ROOT_DIRECTORIES
    observed_roots = set(names)
    return (
        len(names) == len(set(names))
        and required_roots.issubset(names)
        and (
            observed_roots == required_roots
            or observed_roots == required_roots | {SDK_ROOT_OPTIONAL_FILE}
        )
    )


def sdk_version_observation() -> dict[str, list[str]]:
    return {
        package_root: sorted(
            child.name for child in (ANDROID_HOME / package_root).iterdir()
            if child.is_dir() and not child.is_symlink()
        )
        for package_root in sorted(SDK_PACKAGE_ROOTS)
    }


def sdk_license_observation() -> dict[str, object]:
    licenses = ANDROID_HOME / 'licenses'
    entries = sorted(path.name for path in licenses.iterdir())
    regular_files = sorted(
        path.name for path in licenses.iterdir()
        if path.is_file() and not path.is_symlink()
    )
    license_file = licenses / 'android-sdk-license'
    hashes = []
    if license_file.is_file() and not license_file.is_symlink():
        hashes = [
            line.strip()
            for line in license_file.read_text(encoding='ascii').splitlines()
            if line.strip()
        ]
    return {
        'entries': entries,
        'regular_files': regular_files,
        'accepted_hashes': hashes,
    }


def clean_sdkmanager_temp(failures: list[str]) -> None:
    temporary = ANDROID_HOME / '.temp'
    if temporary.is_symlink():
        observed = 'symlink'
        passed = False
    elif temporary.is_dir():
        try:
            shutil.rmtree(temporary)
            observed = 'removed temporary directory'
            passed = True
        except OSError as error:
            observed = f'{type(error).__name__}: {error}'
            passed = False
    elif temporary.exists():
        observed = 'non-directory entry'
        passed = False
    else:
        observed = 'absent'
        passed = True
    report_check(
        failures, 'sdkmanager_temp_cleanup', 'directory removed or absent',
        observed, passed,
    )


def check_sdk_package_set(
    failures: list[str], prefix: str = 'sdk',
) -> None:
    expected_packages = sorted(SDK_PACKAGES)
    observe_check(
        failures, f'{prefix}_package_manifests', expected_packages,
        sdk_manifest_observation,
        lambda value: value == {
            'installed': expected_packages, 'malformed': [],
        },
    )
    observe_check(
        failures, f'{prefix}_package_roots', {
            'required_directories': sorted(SDK_ROOT_DIRECTORIES),
            'optional_regular_file': {
                'name': SDK_ROOT_OPTIONAL_FILE,
                'maximum_bytes': SDK_ROOT_OPTIONAL_FILE_MAX_BYTES,
            },
        },
        sdk_root_observation,
        sdk_root_observation_is_valid,
    )
    expected_versions = {
        'build-tools': ['36.0.0'],
        'cmdline-tools': ['22.0'],
        'platforms': ['android-36'],
    }
    observe_check(
        failures, f'{prefix}_package_versions', expected_versions,
        sdk_version_observation,
        lambda value: value == expected_versions,
    )
    observe_check(
        failures, f'{prefix}_license_set', {
            'entries': ['android-sdk-license'],
            'regular_files': ['android-sdk-license'],
            'accepted_hashes': [SDK_LICENSE_HASH],
        },
        sdk_license_observation,
        lambda value: value == {
            'entries': ['android-sdk-license'],
            'regular_files': ['android-sdk-license'],
            'accepted_hashes': [SDK_LICENSE_HASH],
        },
    )


def check_aapt2_version(failures: list[str], prefix: str = 'aapt2') -> None:
    if not AAPT2_OVERRIDE.is_file() or not os.access(AAPT2_OVERRIDE, os.X_OK):
        report_check(
            failures, f'{prefix}_version',
            'executable exits 0 with version output',
            'not run: executable missing or not executable', False,
            skipped=True,
        )
        return

    def observe() -> dict[str, object]:
        result = subprocess.run(
            [str(AAPT2_OVERRIDE), 'version'],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            check=False,
            timeout=30,
            text=True,
        )
        output = result.stdout.strip().splitlines()
        return {
            'exit_code': result.returncode,
            'version_output': output[0][:160] if output else '',
        }

    observe_check(
        failures, f'{prefix}_version',
        'exit code 0 and non-empty version output',
        observe,
        lambda value: (
            value['exit_code'] == 0 and bool(value['version_output'])
        ),
    )


def check_read_only_dependency_cache(
    failures: list[str], prefix: str = 'dependency_cache',
) -> None:
    module_cache = GRADLE_RO_CACHE / 'modules-2'
    files_cache = module_cache / 'files-2.1'
    try:
        roots = sorted(path.name for path in GRADLE_RO_CACHE.iterdir())
        writable = []
        symlinks = []
        for path in [GRADLE_RO_CACHE, *GRADLE_RO_CACHE.rglob('*')]:
            if path.is_symlink():
                symlinks.append(str(path.relative_to(GRADLE_RO_CACHE)))
            elif path.stat().st_mode & 0o222:
                writable.append(str(path.relative_to(GRADLE_RO_CACHE)))
        observed = {
            'root_entries': roots,
            'files_2_1_exists': files_cache.is_dir(),
            'writable_count': len(writable),
            'writable_samples': writable[:4],
            'symlink_count': len(symlinks),
            'symlink_samples': symlinks[:4],
        }
    except OSError as error:
        observed = {'error': f'{type(error).__name__}: {error}'}
    report_check(
        failures, f'{prefix}_layout',
        'root contains modules-2/files-2.1; tree is read-only '
        'and has no symlinks',
        observed,
        isinstance(observed, dict)
        and observed.get('root_entries') == ['modules-2']
        and observed.get('files_2_1_exists') is True
        and observed.get('writable_count') == 0
        and observed.get('symlink_count') == 0,
    )


def install_gradle() -> Path:
    wrapper = read_properties(WRAPPER_PROPERTIES)
    url = wrapper.get('distributionUrl', '')
    digest = wrapper.get('distributionSha256Sum', '')
    match = re.fullmatch(
        r'https://services\.gradle\.org/distributions/'
        r'(gradle-9\.3\.1-bin\.zip)',
        url,
    )
    require(
        'Gradle distribution pin',
        bool(match) and bool(re.fullmatch(r'[0-9a-f]{64}', digest)),
        {'url': 'gradle-9.3.1-bin.zip', 'sha256': '64 lowercase hex'},
        {'url': url, 'sha256': digest},
    )

    gradle_archive = Path('/tmp/gradle-9.3.1-bin.zip')
    download_verified(url, digest, gradle_archive)
    extract_checked(gradle_archive, Path('/opt'))
    gradle_archive.unlink()
    extracted = Path('/opt/gradle-9.3.1')
    require(
        'Gradle extraction directory', extracted.is_dir(),
        '/opt/gradle-9.3.1 directory',
        'directory present' if extracted.is_dir() else 'missing',
    )
    gradle_home = Path('/opt/gradle')
    if gradle_home.exists():
        shutil.rmtree(gradle_home)
    extracted.rename(gradle_home)
    launcher = gradle_home / 'bin/gradle'
    require(
        'Gradle launcher', launcher.is_file(),
        '/opt/gradle/bin/gradle regular file',
        'regular file present' if launcher.is_file() else 'missing',
    )
    launcher.chmod(0o755)
    require(
        'Gradle launcher mode', os.access(launcher, os.X_OK),
        'executable /opt/gradle/bin/gradle',
        {'mode': oct(launcher.stat().st_mode & 0o777)},
    )
    return launcher


def install_android_sdk() -> None:
    archive = Path('/tmp/commandlinetools-linux.zip')
    download_verified(ANDROID_TOOLS_URL, ANDROID_TOOLS_SHA256, archive)
    extracted_root = Path('/tmp/android-commandlinetools')
    extract_checked(archive, extracted_root)
    archive.unlink()

    package = extracted_root / 'cmdline-tools'
    metadata = read_properties(package / 'source.properties')
    observed_metadata = {
        'Pkg.Path': metadata.get('Pkg.Path'),
        'Pkg.Revision': metadata.get('Pkg.Revision'),
    }
    require(
        'command-line tools archive metadata',
        observed_metadata == {
            'Pkg.Path': CMDLINE_TOOLS_PACKAGE,
            'Pkg.Revision': CMDLINE_TOOLS_REVISION,
        },
        {'Pkg.Path': CMDLINE_TOOLS_PACKAGE,
         'Pkg.Revision': CMDLINE_TOOLS_REVISION},
        observed_metadata,
    )
    versioned = ANDROID_HOME / 'cmdline-tools/22.0'
    versioned.parent.mkdir(parents=True, exist_ok=True)
    if versioned.exists():
        shutil.rmtree(versioned)
    shutil.move(str(package), versioned)
    latest = versioned.parent / 'latest'
    if latest.exists() or latest.is_symlink():
        latest.unlink()
    latest.symlink_to(versioned.name)
    shutil.rmtree(extracted_root)

    sdkmanager = versioned / 'bin/sdkmanager'
    licenses = ANDROID_HOME / 'licenses'
    licenses.mkdir(parents=True, exist_ok=True)
    license_file = licenses / 'android-sdk-license'
    license_file.write_text(f'{SDK_LICENSE_HASH}\n', encoding='ascii')

    install = subprocess.run(
        [
            '/bin/sh', str(sdkmanager), f'--sdk_root={ANDROID_HOME}',
            '--channel=0', '--install', *SDK_PACKAGES,
        ],
        stdin=subprocess.DEVNULL,
        stdout=None,
        stderr=None,
        check=False,
        timeout=1200,
    )
    require(
        'sdkmanager install', install.returncode == 0, 0,
        install.returncode,
    )
    license_observed = sdk_license_observation()
    license_expected = {
        'entries': ['android-sdk-license'],
        'regular_files': ['android-sdk-license'],
        'accepted_hashes': [SDK_LICENSE_HASH],
    }
    require(
        'SDK Manager accepted license set',
        license_observed == license_expected,
        license_expected, license_observed,
    )
    temp_failures: list[str] = []
    clean_sdkmanager_temp(temp_failures)
    raise_check_failures('post-sdkmanager cleanup', temp_failures)
    for package_path in ('platforms/android-36', 'build-tools/36.0.0'):
        package_dir = ANDROID_HOME / package_path
        require(
            f'required SDK package {package_path}', package_dir.is_dir(),
            'directory present',
            'directory present' if package_dir.is_dir() else 'missing',
        )


def export_aapt2(failures: list[str]) -> None:
    archives = []
    if AAPT2_CACHE.is_dir():
        for version_dir in AAPT2_CACHE.iterdir():
            if not re.fullmatch(r'9\.1\.0-[0-9]+', version_dir.name):
                continue
            archives.extend(
                version_dir.rglob(f'aapt2-{version_dir.name}-linux.jar')
            )
    artifacts = [
        str(path.relative_to(GRADLE_HOME))
        for path in sorted(archives)
    ]
    has_one_artifact = len(archives) == 1 and archives[0].is_file()
    report_check(
        failures, 'aapt2_artifact', 'exactly one AGP 9.1.0 Linux AAPT2 jar',
        {'count': len(archives), 'paths': artifacts[:4]}, has_one_artifact,
    )
    if not has_one_artifact:
        report_check(
            failures, 'aapt2_export', 'executable at /opt/gradle-tools/aapt2',
            'not attempted: artifact count is not one', False, skipped=True,
        )
        check_aapt2_version(failures)
        return

    try:
        AAPT2_OVERRIDE.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(archives[0]) as archive:
            entry = archive.getinfo('aapt2')
            require(
                'AGP AAPT2 archive entry', not entry.is_dir(),
                'regular aapt2 file entry',
                'directory entry' if entry.is_dir() else 'regular file entry',
            )
            with archive.open(entry) as source:
                with AAPT2_OVERRIDE.open('wb') as destination:
                    shutil.copyfileobj(source, destination)
        AAPT2_OVERRIDE.chmod(0o755)
        report_check(
            failures, 'aapt2_export', 'executable at /opt/gradle-tools/aapt2',
            'file extracted and mode set to 0755',
            AAPT2_OVERRIDE.is_file()
            and os.access(AAPT2_OVERRIDE, os.X_OK),
        )
    except (KeyError, OSError, zipfile.BadZipFile, RuntimeError) as error:
        report_check(
            failures, 'aapt2_export', 'executable at /opt/gradle-tools/aapt2',
            f'{type(error).__name__}: {str(error)[:MAX_DIAGNOSTIC_CHARS]}',
            False,
        )
    check_aapt2_version(failures)


def freeze_tree(path: Path) -> None:
    for child in sorted(path.rglob('*'), reverse=True):
        require(
            f'image-root entry is not a symlink: {child}',
            not child.is_symlink(), 'regular file or directory', 'symlink',
        )
        child.chmod(child.stat().st_mode & ~0o222)
    path.chmod(path.stat().st_mode & ~0o222)


def prepare_read_only_dependency_cache(failures: list[str]) -> None:
    source_cache = GRADLE_HOME / 'caches/modules-2'
    try:
        require(
            'Gradle dependency cache source', source_cache.is_dir(),
            'directory at ' + str(source_cache),
            'directory present' if source_cache.is_dir() else 'missing',
        )
        GRADLE_RO_CACHE.mkdir(parents=True, exist_ok=True)
        shutil.copytree(
            source_cache,
            GRADLE_RO_CACHE / 'modules-2',
            dirs_exist_ok=True,
        )
        module_cache = GRADLE_RO_CACHE / 'modules-2'
        for pattern in ('*.lock', 'gc.properties'):
            for entry in module_cache.rglob(pattern):
                entry.unlink()
        freeze_tree(GRADLE_RO_CACHE)
        observed = 'copied, transient lock files removed, write bits cleared'
        passed = True
    except (OSError, RuntimeError) as error:
        observed = (
            f'{type(error).__name__}: '
            f'{str(error)[:MAX_DIAGNOSTIC_CHARS]}'
        )
        passed = False
    report_check(
        failures, 'dependency_cache_prepare',
        'copy modules-2, remove lock/gc files, make tree read-only',
        observed, passed,
    )


def prefetch_dependencies(gradle: Path) -> None:
    require(
        'Gradle native integration policy',
        os.environ.get('JAVA_TOOL_OPTIONS') == GRADLE_NATIVE_POLICY,
        GRADLE_NATIVE_POLICY, os.environ.get('JAVA_TOOL_OPTIONS'),
    )
    environment = os.environ.copy()
    environment.update({
        'ANDROID_HOME': str(ANDROID_HOME),
        'ANDROID_SDK_ROOT': str(ANDROID_HOME),
        'GRADLE_USER_HOME': str(GRADLE_HOME),
        'JAVA_HOME': '/opt/java/openjdk',
    })
    prefetch_task = ':app:server2PrefetchDebugUnitTestInputs'
    command = [
        '/bin/sh', str(gradle), '--no-daemon', '--console=plain',
        '--max-workers=4', SDK_DOWNLOAD_PROPERTY,
        '--dependency-verification=strict',
        '-I', str(PREFETCH_SCRIPT),
        prefetch_task,
    ]
    result = subprocess.run(
        command,
        cwd=ROOT,
        env=environment,
        check=False,
        timeout=2400,
    )
    require(
        'Gradle dependency prefetch', result.returncode == 0, 0,
        result.returncode,
    )

    failures: list[str] = []
    clean_sdkmanager_temp(failures)
    check_sdk_package_set(failures, prefix='post_prefetch_sdk')

    export_aapt2(failures)
    prepare_read_only_dependency_cache(failures)
    check_read_only_dependency_cache(failures, prefix='post_prefetch_cache')
    raise_check_failures('post-prefetch validation', failures)


def main() -> None:
    install_route_verification_metadata()
    ANDROID_HOME.mkdir(parents=True, exist_ok=True)
    GRADLE_HOME.mkdir(parents=True, exist_ok=True)
    gradle = install_gradle()
    install_android_sdk()
    prefetch_dependencies(gradle)
    print(
        'SERVER2_PROBE_IMAGE_READY sdk=android-36 '
        'build-tools=36.0.0 cmdline-tools=22.0 gradle=9.3.1'
    )


if __name__ == '__main__':
    main()
