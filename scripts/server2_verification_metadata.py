#!/usr/bin/env python3
"""Assemble and split the reviewable server2 Gradle metadata parts."""

from __future__ import annotations

import argparse
import os
import re
import stat
import sys
from pathlib import Path


MAX_PART_BYTES = 180_000
MAX_PART_COUNT = 3
PART_NAME = re.compile(r'part-([0-9]{2})\.xml\Z')


class VerificationMetadataError(RuntimeError):
    """Raised when metadata parts do not match the closed file contract."""


def assemble_parts(parts_directory: Path) -> bytes:
    flags = os.O_RDONLY | os.O_CLOEXEC | os.O_DIRECTORY | os.O_NOFOLLOW
    try:
        directory_fd = os.open(parts_directory, flags)
    except OSError as error:
        raise VerificationMetadataError(
            'metadata parts directory is unavailable or unsafe'
        ) from error

    try:
        names = sorted(os.listdir(directory_fd))
        numbers = []
        for name in names:
            match = PART_NAME.fullmatch(name)
            if match is None:
                raise VerificationMetadataError(
                    'metadata parts directory contains an unexpected entry'
                )
            numbers.append(int(match.group(1)))

        if not numbers or len(numbers) > MAX_PART_COUNT:
            raise VerificationMetadataError(
                'metadata parts directory has an invalid part count'
            )
        if numbers != list(range(1, len(numbers) + 1)):
            raise VerificationMetadataError(
                'metadata parts must be numbered contiguously from 01'
            )

        assembled = bytearray()
        for name in names:
            try:
                entry_stat = os.stat(
                    name, dir_fd=directory_fd, follow_symlinks=False,
                )
                if not stat.S_ISREG(entry_stat.st_mode):
                    raise VerificationMetadataError(
                        'metadata parts must be regular files'
                    )
                part_fd = os.open(
                    name,
                    os.O_RDONLY | os.O_CLOEXEC | os.O_NOFOLLOW
                    | os.O_NONBLOCK,
                    dir_fd=directory_fd,
                )
            except VerificationMetadataError:
                raise
            except OSError as error:
                raise VerificationMetadataError(
                    'metadata part is unavailable or unsafe'
                ) from error

            with os.fdopen(part_fd, 'rb') as part_file:
                before = os.fstat(part_file.fileno())
                if not stat.S_ISREG(before.st_mode):
                    raise VerificationMetadataError(
                        'metadata parts must be regular files'
                    )
                if before.st_size <= 0 or before.st_size > MAX_PART_BYTES:
                    raise VerificationMetadataError(
                        'metadata part size is outside the allowed range'
                    )
                content = part_file.read(MAX_PART_BYTES + 1)
                after = os.fstat(part_file.fileno())
                if (
                    len(content) != before.st_size
                    or before.st_ino != after.st_ino
                    or before.st_dev != after.st_dev
                    or before.st_size != after.st_size
                ):
                    raise VerificationMetadataError(
                        'metadata part changed while being read'
                    )
                assembled.extend(content)
        return bytes(assembled)
    finally:
        os.close(directory_fd)


def split_metadata(content: bytes, parts_directory: Path) -> tuple[Path, ...]:
    if not content:
        raise VerificationMetadataError('metadata source is empty')

    chunks = []
    current = bytearray()
    for line in content.splitlines(keepends=True):
        if len(line) > MAX_PART_BYTES:
            raise VerificationMetadataError(
                'metadata contains a line larger than the part limit'
            )
        if current and len(current) + len(line) > MAX_PART_BYTES:
            chunks.append(bytes(current))
            current.clear()
        current.extend(line)
    if current:
        chunks.append(bytes(current))

    if b''.join(chunks) != content or len(chunks) > MAX_PART_COUNT:
        raise VerificationMetadataError(
            'metadata cannot be split into bounded line parts'
        )
    if not parts_directory.parent.is_dir():
        raise VerificationMetadataError(
            'metadata parts destination parent is unavailable'
        )

    parts_directory.mkdir()
    written = []
    try:
        for number, chunk in enumerate(chunks, start=1):
            path = parts_directory / f'part-{number:02}.xml'
            with path.open('xb') as part_file:
                written.append(path)
                part_file.write(chunk)
                part_file.flush()
        return tuple(written)
    except OSError:
        for path in written:
            path.unlink(missing_ok=True)
        try:
            parts_directory.rmdir()
        except OSError:
            pass
        raise


def read_regular_file(path: Path) -> bytes:
    try:
        file_stat = path.lstat()
    except OSError as error:
        raise VerificationMetadataError(
            'metadata source file is unavailable'
        ) from error
    if not stat.S_ISREG(file_stat.st_mode) or file_stat.st_size <= 0:
        raise VerificationMetadataError(
            'metadata source must be a non-empty regular file'
        )
    content = path.read_bytes()
    if len(content) != file_stat.st_size:
        raise VerificationMetadataError(
            'metadata source changed while being read'
        )
    return content


def write_new_file(path: Path, content: bytes) -> None:
    try:
        with path.open('xb') as output:
            output.write(content)
            output.flush()
    except OSError as error:
        raise VerificationMetadataError(
            'metadata output already exists or is unavailable'
        ) from error


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    assemble_parser = commands.add_parser('assemble')
    assemble_parser.add_argument('--parts-dir', type=Path, required=True)
    assemble_parser.add_argument('--output', type=Path, required=True)
    split_parser = commands.add_parser('split')
    split_parser.add_argument('--input', type=Path, required=True)
    split_parser.add_argument('--parts-dir', type=Path, required=True)
    args = parser.parse_args(argv)

    try:
        if args.command == 'assemble':
            content = assemble_parts(args.parts_dir)
            write_new_file(args.output, content)
            print(f'assembled {len(content)} bytes into {args.output}')
        else:
            content = read_regular_file(args.input)
            paths = split_metadata(content, args.parts_dir)
            print(f'split {len(content)} bytes into {len(paths)} parts')
        return 0
    except (OSError, VerificationMetadataError) as error:
        print(f'server2_verification_metadata: {error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
