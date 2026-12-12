#!/usr/bin/env python3
"""Validate Gradle XML results for the temporary server2 test route."""

from __future__ import annotations

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


MIN_EXECUTED_TESTS = 292
TEST_ANNOTATION = re.compile(r'(?m)^[ \t]*@Test\b')


class ResultGateError(ValueError):
    """Raised when test results cannot prove the committed floor."""


def _local_name(tag: str) -> str:
    return tag.rsplit('}', 1)[-1]


def count_declared_tests(source_root: Path) -> int:
    if not source_root.is_dir():
        raise ResultGateError('test source inventory is missing')

    sources = sorted(
        path for path in source_root.rglob('*')
        if path.is_file() and path.suffix in {'.java', '.kt'}
    )
    if not sources:
        raise ResultGateError('test source inventory is empty')

    count = 0
    for path in sources:
        try:
            source = path.read_text(encoding='utf-8')
        except (OSError, UnicodeError) as error:
            raise ResultGateError(
                'test source inventory cannot be read'
            ) from error
        count += len(TEST_ANNOTATION.findall(source))
    return count


def require_empty_exclusions(path: Path) -> None:
    try:
        document = json.loads(path.read_text(encoding='utf-8'))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise ResultGateError(
            'test exclusion inventory is unreadable'
        ) from error

    if (
        not isinstance(document, dict)
        or set(document) != {'schema_version', 'exclusions'}
        or type(document.get('schema_version')) is not int
        or document['schema_version'] != 1
        or not isinstance(document.get('exclusions'), list)
    ):
        raise ResultGateError('test exclusion inventory is malformed')
    if document['exclusions']:
        raise ResultGateError('test exclusion inventory must be empty')


def count_executed_tests(results_dir: Path) -> tuple[int, int]:
    if not results_dir.is_dir():
        raise ResultGateError('Gradle result directory is missing')

    result_files = sorted(results_dir.rglob('TEST-*.xml'))
    if not result_files:
        raise ResultGateError('Gradle XML result files are missing')

    executed = 0
    total = 0
    for path in result_files:
        if path.is_symlink() or not path.is_file():
            raise ResultGateError('Gradle XML result file is not regular')
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as error:
            raise ResultGateError(
                'Gradle XML result file is malformed'
            ) from error

        cases = [
            element for element in root.iter()
            if _local_name(element.tag) == 'testcase'
        ]
        if not cases:
            raise ResultGateError('Gradle XML result file has no test cases')
        for case in cases:
            total += 1
            skipped = any(
                _local_name(child.tag) == 'skipped'
                for child in case
            )
            if not skipped:
                executed += 1

    if total == 0:
        raise ResultGateError('Gradle reported no test cases')
    return executed, total


def validate_results(
    results_dir: Path, minimum_executed: int,
    source_root: Path | None = None, exclusions_path: Path | None = None,
) -> dict[str, int]:
    if minimum_executed < 1:
        raise ResultGateError('minimum executed-test floor must be positive')
    if source_root is not None:
        declared = count_declared_tests(source_root)
        if declared != minimum_executed:
            raise ResultGateError(
                'test source inventory differs from the committed floor'
            )
    if exclusions_path is not None:
        require_empty_exclusions(exclusions_path)

    executed, total = count_executed_tests(results_dir)
    if executed < minimum_executed:
        raise ResultGateError(
            'executed non-skipped test count is below the committed floor'
        )
    return {
        'executed_non_skipped': executed,
        'reported_total': total,
        'minimum_executed': minimum_executed,
    }


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--results-dir', type=Path, required=True)
    parser.add_argument(
        '--minimum-executed', type=int, default=MIN_EXECUTED_TESTS,
    )
    parser.add_argument('--test-source-root', type=Path)
    parser.add_argument('--exclusions', type=Path)
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    arguments = parse_args(argv)
    try:
        evidence = validate_results(
            arguments.results_dir,
            arguments.minimum_executed,
            arguments.test_source_root,
            arguments.exclusions,
        )
    except ResultGateError as error:
        print(
            'SERVER2_RESULT_GATE result=failed '
            f'reason={str(error).replace(" ", "_")}',
            file=sys.stderr,
            flush=True,
        )
        return 1

    print(
        'SERVER2_RESULT_GATE result=passed '
        + json.dumps(evidence, sort_keys=True, separators=(',', ':')),
        flush=True,
    )
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
