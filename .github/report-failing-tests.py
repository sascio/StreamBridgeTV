#!/usr/bin/env python3
"""Surface failing unit tests and Gradle build errors as GitHub Actions annotations."""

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

    for line in lines:
        if line.startswith("e: "):
            errors.append(line[:350])
        elif re.match(r"^Execution failed for task ", line):
            errors.append(line[:350])
        elif line.startswith("> ") and "What went wrong:" not in line:
            if any(k in line for k in ("Compilation error", "Could not", "failed", "error", "Exception", "mismatch", "unresolved", "Unresolved")):
                errors.append(line[:350])

    if not errors and "BUILD FAILED" in "\n".join(lines[-80:]):
        for line in lines[-40:]:
            stripped = line.strip()
            if stripped:
                errors.append(stripped[:350])

    # Deduplicate preserving order
    seen = set()
    unique = []
    for err in errors:
        if err not in seen:
            seen.add(err)
            unique.append(err)
    return unique[:15]


def main(argv):
    results_dirs = argv[1:] or ["app/build/test-results"]
    existing = [d for d in results_dirs if os.path.isdir(d)]
    total = 0
    failures = []
    if existing:
        total, failures = collect_test_failures(existing)

    for classname, name, message in failures[:15]:
        print(f"::error file={classname.replace('.', '/')}.kt::FAIL {classname} :: {name} :: {message}")

    log_errors = collect_log_errors("gradle-test.log")
    if not failures:
        for err in log_errors:
            print(f"::error::{err}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as out:
            out.write("\n## Unit test & Gradle diagnostics\n\n")
            out.write(f"{total} tests run, **{len(failures)} failing**.\n\n")
            if failures:
                out.write("| Test | Failure |\n|---|---|\n")
                for classname, name, message in failures:
                    safe = (message + " " + name).replace("|", "\\|").replace("\n", " ")
                    out.write(f"| `{classname}::{name}` | {safe[:400]} |\n")
            if log_errors:
                out.write("\n### Gradle error lines\n\n```\n")
                out.write("\n".join(log_errors))
                out.write("\n```\n")

    print(f"Unit tests: {total} run, {len(failures)} failing; log errors: {len(log_errors)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
