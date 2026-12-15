#!/usr/bin/env python3
"""Write the bounded executed-test count record for instrumentation output."""

from __future__ import annotations

import json
import sys
from pathlib import Path

from instrumentation_count import parse_executed_count


MAX_RECORD_BYTES = 4096


def main() -> int:
    if len(sys.argv) != 3:
        print('usage: write_instrumentation_count.py LOG OUTPUT', file=sys.stderr)
        return 2

    log_path, output_path = map(Path, sys.argv[1:])
    try:
        count = parse_executed_count(log_path.read_text(encoding='utf-8'))
    except (OSError, UnicodeError, ValueError) as error:
        print(f'instrumentation count unavailable: {error}', file=sys.stderr)
        return 1

    record = json.dumps(
        {'schema_version': 1, 'executed_count': count},
        separators=(',', ':'),
    ) + '\n'
    if len(record.encode('utf-8')) > MAX_RECORD_BYTES:
        print('instrumentation count record exceeds size limit', file=sys.stderr)
        return 1

    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(record, encoding='utf-8')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
