#!/usr/bin/env python3
"""Surface failing unit tests and Gradle build errors as GitHub Actions annotations."""

import argparse
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET


def collect_test_failures(results_dirs):
    failures = []
    total = 0
    for results_dir in results_dirs:
        for path in sorted(glob.glob(os.path.join(results_dir, "**", "TEST-*.xml"), recursive=True)):
            try:
                root = ET.parse(path).getroot()
            except ET.ParseError as e:
                failures.append(("unparsable-results-file", path, str(e)))
                continue
            total += int(root.get("tests", "0") or 0)
            for case in root.iter("testcase"):
                classname = case.get("classname") or "?"
                name = case.get("name", "?")
                for problem in list(case.iter("failure")) + list(case.iter("error")):
                    message = (problem.get("message") or problem.text or "").strip()
                    message = " ".join(message.split())[:350]
                    failures.append((classname, name, message))
    return total, failures


def collect_log_errors(log_path):
    if not os.path.isfile(log_path):
        return []
    errors = []
    with open(log_path, "r", encoding="utf-8", errors="replace") as f:
        lines = f.read().splitlines()

    in_what_went_wrong = False
    for idx, line in enumerate(lines):
        stripped = line.strip()
        if line.startswith("e: "):
            errors.append(line[:350])
            continue
        if stripped == "* What went wrong:":
            in_what_went_wrong = True
            continue
        if in_what_went_wrong:
            if stripped.startswith("* Try:") or stripped == "* Exception is:":
                in_what_went_wrong = False
            elif stripped:
                errors.append(stripped[:350])
            continue
        if re.match(r"^Execution failed for task ", line):
            errors.append(line[:350])
        elif stripped.startswith("Caused by:"):
            errors.append(stripped[:350])
            if idx + 1 < len(lines) and lines[idx + 1].strip():
                next_line = lines[idx + 1].strip()
                if not next_line.startswith("at "):
                    errors.append(next_line[:350])

    if not errors and "BUILD FAILED" in "\n".join(lines[-80:]):
        for line in lines[-40:]:
            stripped = line.strip()
            if stripped:
                errors.append(stripped[:350])

    seen = set()
    unique = []
    for err in errors:
        if err not in seen:
            seen.add(err)
            unique.append(err)
    return unique[:20]


def main(argv):
    parser = argparse.ArgumentParser()
    parser.add_argument("--log", default="gradle-test.log")
    parser.add_argument("results_dirs", nargs="*")
    args = parser.parse_args(argv[1:])

    existing = [d for d in args.results_dirs if os.path.isdir(d)]
    total = 0
    failures = []
    if existing:
        total, failures = collect_test_failures(existing)

    for classname, name, message in failures[:15]:
        print(f"::error file={classname.replace('.', '/')}.kt::FAIL {classname} :: {name} :: {message}")

    log_errors = collect_log_errors(args.log)
    if not failures:
        for err in log_errors:
            print(f"::error::{err}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as out:
            out.write("\n## Unit test & Gradle diagnostics\n\n")
            if existing:
                out.write(f"{total} tests run, **{len(failures)} failing**.\n\n")
            if failures:
                out.write("| Test | Failure |\n|---|---|\n")
                for classname, name, message in failures:
                    safe = (message + " " + name).replace("|", "\\|").replace("\n", " ")
                    out.write(f"| `{classname}::{name}` | {safe[:400]} |\n")
            if log_errors:
                out.write(f"\n### Gradle error lines ({args.log})\n\n```\n")
                out.write("\n".join(log_errors))
                out.write("\n```\n")

    print(f"Unit tests: {total} run, {len(failures)} failing; log errors ({args.log}): {len(log_errors)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
