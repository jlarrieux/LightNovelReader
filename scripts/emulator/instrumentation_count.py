"""Parse executed-test counts from Android instrumentation output."""

from __future__ import annotations

import re


_OK_LINE = re.compile(r"^OK \((\d+) tests?\)$", re.MULTILINE)
_FAILURE_MARKERS = ("FAILURES!!!", "Tests run:")


def parse_executed_count(log: str) -> int:
    """Return the executed test count from a successful instrumentation log."""
    if any(marker in log for marker in _FAILURE_MARKERS):
        raise ValueError('instrumentation log reports a failure')

    matches = _OK_LINE.findall(log.replace('\r', ''))
    if len(matches) != 1:
        raise ValueError('instrumentation log must contain one OK summary')

    return int(matches[0])
