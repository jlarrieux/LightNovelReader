#!/usr/bin/env python3
"""Exercise the Android SDK root admission used by the image bootstrap."""

from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path
from types import ModuleType


def load_image_bootstrap() -> ModuleType:
    scripts_directory = Path(__file__).resolve().parents[1] / 'scripts'
    if str(scripts_directory) not in sys.path:
        sys.path.insert(0, str(scripts_directory))
    path = scripts_directory / 'server2_image_bootstrap.py'
    spec = importlib.util.spec_from_file_location(
        'server2_image_bootstrap_under_test', path,
    )
    if spec is None or spec.loader is None:
        raise ImportError('cannot load server2 image bootstrap')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


server2_image_bootstrap = load_image_bootstrap()


class Server2SdkRootTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.temporary_root = Path(self.temporary.name)
        self.sdk_root = self.temporary_root / 'sdk'
        self.sdk_root.mkdir()
        for name in server2_image_bootstrap.SDK_ROOT_DIRECTORIES:
            (self.sdk_root / name).mkdir()

    def tearDown(self) -> None:
        self.temporary.cleanup()

    def root_is_valid(self) -> bool:
        observed = server2_image_bootstrap.sdk_root_observation(self.sdk_root)
        return server2_image_bootstrap.sdk_root_observation_is_valid(observed)

    def test_required_directories_without_known_packages_are_allowed(self) -> None:
        self.assertTrue(self.root_is_valid())

    def test_max_size_regular_known_packages_file_is_allowed(self) -> None:
        (self.sdk_root / '.knownPackages').write_bytes(
            b'x' * server2_image_bootstrap.SDK_ROOT_OPTIONAL_FILE_MAX_BYTES
        )

        self.assertTrue(self.root_is_valid())

    def test_known_packages_symlink_is_rejected(self) -> None:
        target = self.temporary_root / 'known-packages-target'
        target.write_bytes(b'android-sdk\n')
        (self.sdk_root / '.knownPackages').symlink_to(target)

        self.assertFalse(self.root_is_valid())

    def test_known_packages_directory_is_rejected(self) -> None:
        (self.sdk_root / '.knownPackages').mkdir()

        self.assertFalse(self.root_is_valid())

    def test_oversized_known_packages_file_is_rejected(self) -> None:
        (self.sdk_root / '.knownPackages').write_bytes(
            b'x' * (server2_image_bootstrap.SDK_ROOT_OPTIONAL_FILE_MAX_BYTES + 1)
        )

        self.assertFalse(self.root_is_valid())

    def test_unknown_file_is_rejected(self) -> None:
        (self.sdk_root / 'unexpected.txt').write_text('unexpected')

        self.assertFalse(self.root_is_valid())


if __name__ == '__main__':
    unittest.main()
