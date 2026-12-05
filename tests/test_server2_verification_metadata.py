#!/usr/bin/env python3
"""Verify assembly and refresh splitting for server2 Gradle metadata."""

from __future__ import annotations

import importlib.util
import hashlib
import tempfile
import unittest
from pathlib import Path
from types import ModuleType


def load_metadata_helper() -> ModuleType:
    helper_path = Path(__file__).resolve().parents[1]
    helper_path = helper_path / 'scripts/server2_verification_metadata.py'
    spec = importlib.util.spec_from_file_location(
        'server2_verification_metadata_under_test', helper_path,
    )
    if spec is None or spec.loader is None:
        raise ImportError('cannot load server2 verification metadata helper')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


metadata_helper = load_metadata_helper()


class Server2VerificationMetadataTests(unittest.TestCase):
    def test_checked_in_parts_match_approved_metadata_digest(self) -> None:
        repository = Path(__file__).resolve().parents[1]
        parts = repository / 'scripts/server2-verification-metadata'
        content = metadata_helper.assemble_parts(parts)

        self.assertEqual(len(content), 334_870)
        self.assertEqual(
            hashlib.sha256(content).hexdigest(),
            '345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312',
        )

    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)

    def tearDown(self) -> None:
        self.temporary.cleanup()

    def test_split_and_assembly_preserve_all_bytes(self) -> None:
        content = b'A' * 170_000 + b'\n' + b'B' * 164_870
        parts = self.root / 'parts'

        written = metadata_helper.split_metadata(content, parts)

        self.assertEqual(len(written), 2)
        self.assertLessEqual(
            max(path.stat().st_size for path in written),
            metadata_helper.MAX_PART_BYTES,
        )
        self.assertTrue(written[0].read_bytes().endswith(b'\n'))
        self.assertEqual(metadata_helper.assemble_parts(parts), content)

    def test_gap_in_part_numbers_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        (parts / 'part-01.xml').write_bytes(b'first\n')
        (parts / 'part-03.xml').write_bytes(b'third\n')

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_unexpected_directory_entry_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        (parts / 'part-01.xml').write_bytes(b'content\n')
        (parts / 'notes.txt').write_text('unexpected')

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_symlink_part_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        target = self.root / 'target.xml'
        target.write_bytes(b'content\n')
        (parts / 'part-01.xml').symlink_to(target)

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_directory_part_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        (parts / 'part-01.xml').mkdir()

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_empty_part_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        (parts / 'part-01.xml').write_bytes(b'')

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_oversized_part_is_rejected(self) -> None:
        parts = self.root / 'parts'
        parts.mkdir()
        (parts / 'part-01.xml').write_bytes(
            b'x' * (metadata_helper.MAX_PART_BYTES + 1)
        )

        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(parts)

    def test_missing_parts_directory_is_rejected(self) -> None:
        with self.assertRaises(metadata_helper.VerificationMetadataError):
            metadata_helper.assemble_parts(self.root / 'missing')


if __name__ == '__main__':
    unittest.main()
