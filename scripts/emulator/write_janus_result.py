#!/usr/bin/env python3
"""Write Janus result evidence from Android instrumentation output."""

from __future__ import annotations

import json
import sys
from pathlib import Path

from instrumentation_count import parse_executed_count


TEST_ID = (
    'com.jeannius.lightnovelreader.DatabaseMigrationTest'
    '#v1ToV4Migration_addsAllColumns'
)
EXPECTED_COUNT = 1


def build_result(log: str, process_exit_status: int) -> dict[str, object]:
    """Return complete evidence only for one successful expected test."""
    try:
        count = parse_executed_count(log)
    except ValueError:
        return {'schema_version': 1, 'finished': False, 'tests': []}

    outcome = (
        'passed'
        if count == EXPECTED_COUNT and process_exit_status == 0
        else 'failed'
    )
    return {
        'schema_version': 1,
        'finished': True,
        'tests': [{'id': TEST_ID, 'outcome': outcome}],
    }


def main() -> int:
    if len(sys.argv) != 4:
        print(
            'usage: write_janus_result.py LOG OUTPUT EXIT_STATUS',
            file=sys.stderr,
        )
        return 2

    log_path, output_path = map(Path, sys.argv[1:3])
    try:
        process_exit_status = int(sys.argv[3])
        if process_exit_status < 0:
            raise ValueError('exit status must be non-negative')
        log = log_path.read_text(encoding='utf-8')
    except (OSError, UnicodeError, ValueError) as error:
        print(f'instrumentation result unavailable: {error}', file=sys.stderr)
        return 1

    record = json.dumps(
        build_result(log, process_exit_status), separators=(',', ':')
    ) + '\n'
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(record, encoding='utf-8')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
