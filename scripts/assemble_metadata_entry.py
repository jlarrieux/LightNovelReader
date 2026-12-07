#!/usr/bin/env python3
"""Emit generated Gradle verification metadata in bounded log framing."""

from __future__ import annotations

import base64
import gzip
import hashlib
from pathlib import Path


METADATA = Path('/opt/project/gradle/verification-metadata.xml')


def main() -> int:
    content = METADATA.read_bytes()
    payload = base64.b64encode(gzip.compress(content, mtime=0)).decode('ascii')
    print(
        f'ASSEMBLE_METADATA bytes={len(content)} '
        f'sha256={hashlib.sha256(content).hexdigest()}',
        flush=True,
    )
    print('ASSEMBLE_METADATA_BEGIN', flush=True)
    print(payload, flush=True)
    print('ASSEMBLE_METADATA_END', flush=True)
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
