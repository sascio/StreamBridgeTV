#!/usr/bin/env python3
"""Inspect StreamBridge TV unit-test results and built APK metadata for CI verification."""

import glob
import hashlib
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile


def find_aapt2():
    sdk_root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    candidates = sorted(glob.glob(os.path.join(sdk_root, "build-tools", "*", "aapt2")))
    return candidates[-1] if candidates else None


def summarize_test_dir(results_dir):
    suites = 0
    tests = 0
    failures = 0
    errors = 0
    skipped = 0
    verified_suites = {}
    targets = (
        "TrailerServiceFallbackConfigTest",
        "ImdbEpisodeRatingsRepositoryTest",
        "ServerConfigurationStoreTest",
        "PartyRepositoryConfigurationTest",
    )
    for path in sorted(glob.glob(os.path.join(results_dir, "TEST-*.xml"))):
        root = ET.parse(path).getroot()
        suites += 1
        t = int(root.get("tests", "0") or 0)
        f = int(root.get("failures", "0") or 0)
        e = int(root.get("errors", "0") or 0)
        s = int(root.get("skipped", "0") or 0)
        tests += t
        failures += f
        errors += e
        skipped += s
        suite_name = root.get("name", "")
        for target in targets:
            if suite_name.endswith(target):
                verified_suites[target] = f"{t - f - e - s}/{t} passed"
    return {
        "suites": suites,
        "tests": tests,
        "failures": failures,
        "errors": errors,
        "skipped": skipped,
        "verified_suites": verified_suites,
    }


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def inspect_apk(apk_path, aapt2_path):
    size_bytes = os.path.getsize(apk_path)
    digest = sha256_file(apk_path)

    badging_lines = []
    if aapt2_path:
        proc = subprocess.run(
            [aapt2_path, "dump", "badging", apk_path],
            capture_output=True,
            text=True,
            check=True,
        )
        badging_lines = proc.stdout.splitlines()

    pkg = {}
    labels = []
    activities = []
    features = []
    permissions = []
    native_code = []
    banner = None
    sdk_version = None
    target_sdk = None

    for line in badging_lines:
        if line.startswith("package:"):
            for k, v in re.findall(r"(\w+)='([^']*)'", line):
                pkg[k] = v
        elif line.startswith("sdkVersion:"):
            sdk_version = line.split(":", 1)[1].strip().strip("'")
        elif line.startswith("targetSdkVersion:"):
            target_sdk = line.split(":", 1)[1].strip().strip("'")
        elif line.startswith("application-label:") or line.startswith("application-label-en"):
            labels.append(line)
        elif line.startswith("launchable-activity:"):
            m = re.search(r"name='([^']*)'", line)
            if m:
                activities.append(m.group(1))
        elif line.startswith("application:"):
            banner = line
        elif line.startswith("uses-feature") or line.startswith("uses-implied-feature"):
            features.append(line)
        elif line.startswith("uses-permission:"):
            m = re.search(r"name='([^']*)'", line)
            if m:
                permissions.append(m.group(1))
        elif line.startswith("native-code:"):
            native_code = re.findall(r"'([^']+)'", line)

    with zipfile.ZipFile(apk_path, "r") as zf:
        names = zf.namelist()
    so_files = sorted({os.path.basename(n) for n in names if n.startswith("lib/") and n.endswith(".so")})
    has_dex = any(re.match(r"^classes\d*\.dex$", n) for n in names)
    has_resources = "resources.arsc" in names
    leanback = [f for f in features if "leanback" in f or "touchscreen" in f]
    install_perms = [
        p.rsplit(".", 1)[-1]
        for p in permissions
        if any(k in p for k in ("REQUEST_INSTALL_PACKAGES", "FOREGROUND_SERVICE", "UPDATE_PACKAGES", "INTERNET"))
    ]

    return {
        "file": os.path.basename(apk_path),
        "size_mb": f"{size_bytes / (1024 * 1024):.2f} MiB",
        "sha256": digest,
        "package": pkg.get("name", "?"),
        "versionCode": pkg.get("versionCode", "?"),
        "versionName": pkg.get("versionName", "?"),
        "sdk": f"{sdk_version}/{target_sdk}",
        "labels": labels[:3],
        "activities": activities,
        "banner": banner,
        "leanback": leanback,
        "key_permissions": install_perms,
        "permission_count": len(permissions),
        "native_abis": native_code,
        "so_files": so_files,
        "has_dex": has_dex,
        "has_resources": has_resources,
        "entry_count": len(names),
    }


def main():
    full_tests = summarize_test_dir("app/build/test-results/testFullDebugUnitTest")
    playstore_tests = summarize_test_dir("app/build/test-results/testPlaystoreDebugUnitTest")

    test_notice = (
        f"fullDebug={full_tests['tests']} tests ({full_tests['suites']} suites, "
        f"fail={full_tests['failures']}, err={full_tests['errors']}, skip={full_tests['skipped']}); "
        f"playstoreDebug={playstore_tests['tests']} tests ({playstore_tests['suites']} suites, "
        f"fail={playstore_tests['failures']}, err={playstore_tests['errors']}, skip={playstore_tests['skipped']}); "
        f"new={full_tests['verified_suites']}"
    )
    print(f"::notice title=Unit Tests Verification::{test_notice}")

    aapt2 = find_aapt2()
    apk_paths = sorted(
        glob.glob("app/build/outputs/apk/full/debug/*.apk")
        + glob.glob("app/build/outputs/apk/playstore/debug/*.apk")
    )
    if not apk_paths:
        print("::error::No debug APKs found to inspect")
        return 1

    inspected = [inspect_apk(p, aapt2) for p in apk_paths]
    for info in inspected:
        variant_title = "APK Inspection (" + info["package"] + ")"
        msg = (
            f"file={info['file']} size={info['size_mb']} sha256={info['sha256'][:16]} "
            f"pkg={info['package']} vCode={info['versionCode']} vName={info['versionName']} "
            f"sdk={info['sdk']} label={info['labels']} activity={info['activities']} "
            f"banner={info['banner']} features={info['leanback']} "
            f"perms({info['permission_count']})={info['key_permissions']} "
            f"abis={info['native_abis']} so={info['so_files']} "
            f"dex={info['has_dex']} arsc={info['has_resources']} entries={info['entry_count']}"
        )
        print(f"::notice title={variant_title}::{msg}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as out:
            out.write("\n## Build Output Verification\n\n")
            out.write(f"- **Unit tests**: `{test_notice}`\n")
            for info in inspected:
                out.write(
                    f"- **{info['file']}**: `{info['package']}` v`{info['versionName']}` "
                    f"(`{info['versionCode']}`), `{info['size_mb']}`, SHA-256 `{info['sha256']}`, "
                    f"ABIs `{info['native_abis']}`, libs `{info['so_files']}`\n"
                )
    return 0


if __name__ == "__main__":
    sys.exit(main())
