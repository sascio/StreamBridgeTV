#!/usr/bin/env python3
"""Inspect StreamBridge TV unit-test results and built APK metadata/size breakdown for CI verification."""

import argparse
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


def fmt_mib(num_bytes):
    return f"{num_bytes / (1024 * 1024):.2f}"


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

    cats = {
        "lib": [0, 0],
        "dex": [0, 0],
        "res": [0, 0],
        "assets": [0, 0],
        "arsc": [0, 0],
        "other": [0, 0],
    }
    so_sizes = {}
    top_res = []
    top_assets = []
    compressed_entries = 0
    stored_entries = 0

    with zipfile.ZipFile(apk_path, "r") as zf:
        infos = zf.infolist()
        for zi in infos:
            n = zi.filename
            csz = zi.compress_size
            usz = zi.file_size
            if zi.compress_type == zipfile.ZIP_STORED:
                stored_entries += 1
            else:
                compressed_entries += 1

            if n.startswith("lib/") and n.endswith(".so"):
                cats["lib"][0] += csz
                cats["lib"][1] += usz
                so_name = os.path.basename(n)
                prev = so_sizes.get(so_name, [0, 0])
                so_sizes[so_name] = [prev[0] + csz, prev[1] + usz]
            elif re.match(r"^classes\d*\.dex$", n):
                cats["dex"][0] += csz
                cats["dex"][1] += usz
            elif n.startswith("res/"):
                cats["res"][0] += csz
                cats["res"][1] += usz
                top_res.append((csz, usz, n))
            elif n.startswith("assets/"):
                cats["assets"][0] += csz
                cats["assets"][1] += usz
                top_assets.append((csz, usz, n))
            elif n == "resources.arsc":
                cats["arsc"][0] += csz
                cats["arsc"][1] += usz
            else:
                cats["other"][0] += csz
                cats["other"][1] += usz

    top_res.sort(reverse=True)
    top_assets.sort(reverse=True)
    so_files = sorted(so_sizes.keys())
    leanback = [f for f in features if "leanback" in f or "touchscreen" in f]
    install_perms = [
        p.rsplit(".", 1)[-1]
        for p in permissions
        if any(k in p for k in ("REQUEST_INSTALL_PACKAGES", "FOREGROUND_SERVICE", "UPDATE_PACKAGES", "INTERNET"))
    ]

    return {
        "file": os.path.basename(apk_path),
        "size_bytes": size_bytes,
        "size_mib": fmt_mib(size_bytes),
        "sha256": digest,
        "package": pkg.get("name", "?"),
        "versionCode": pkg.get("versionCode", "?"),
        "versionName": pkg.get("versionName", "?"),
        "sdk": f"{sdk_version}/{target_sdk}",
        "labels": labels[:2],
        "activities": activities,
        "leanback": leanback,
        "key_permissions": install_perms,
        "permission_count": len(permissions),
        "native_abis": native_code,
        "so_files": so_files,
        "so_sizes": so_sizes,
        "cats": cats,
        "top_res": top_res[:10],
        "top_assets": top_assets[:8],
        "entry_count": len(infos),
        "stored_entries": stored_entries,
        "compressed_entries": compressed_entries,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk-root", default="app/build/outputs/apk")
    parser.add_argument("--label", default="StreamBridgeTV")
    parser.add_argument("--no-tests", action="store_true")
    parser.add_argument("--tests-only", action="store_true")
    args = parser.parse_args()

    if not args.no_tests:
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

    if args.tests_only:
        return 0

    aapt2 = find_aapt2()
    variants = [
        ("fullDebug", os.path.join(args.apk_root, "full", "debug")),
        ("playstoreDebug", os.path.join(args.apk_root, "playstore", "debug")),
        ("fullRelease", os.path.join(args.apk_root, "full", "release")),
        ("playstoreRelease", os.path.join(args.apk_root, "playstore", "release")),
    ]

    all_variant_results = []
    for variant_name, vdir in variants:
        apks = sorted(glob.glob(os.path.join(vdir, "*.apk")))
        if not apks:
            continue
        inspected = [inspect_apk(p, aapt2) for p in apks]
        all_variant_results.append((variant_name, inspected))

        # Notice 1 per variant: all APKs with exact size & sha256
        parts = []
        for info in inspected:
            abis = ",".join(info["native_abis"])
            parts.append(
                f"{info['file']}: {info['size_mib']} MiB ({info['size_bytes']} B) "
                f"sha256={info['sha256']} abis=[{abis}] so={len(info['so_files'])} "
                f"entries={info['entry_count']}"
            )
        head = inspected[0]
        meta = (
            f"pkg={head['package']} v={head['versionName']}({head['versionCode']}) "
            f"sdk={head['sdk']} perms={head['permission_count']}{head['key_permissions']} "
            f"label={head['labels'][:1]} | "
        )
        print(f"::notice title={args.label} {variant_name} APKs::{meta}" + " ; ".join(parts))

    for variant_name, inspected in all_variant_results:
        # Pick arm64-v8a (or first) and universal for category breakdown
        arm64 = next((x for x in inspected if "arm64-v8a" in x["file"]), inspected[0])
        univ = next((x for x in inspected if "universal" in x["file"]), inspected[-1])

        def fmt_cats(info):
            return ", ".join(
                f"{k}={fmt_mib(v[0])}/{fmt_mib(v[1])}MiB"
                for k, v in info["cats"].items()
            )

        so_detail = ", ".join(
            f"{name}:{arm64['so_sizes'][name][0]//1024}K"
            for name in arm64["so_files"]
        )
        top_res_detail = ", ".join(
            f"{n}:{csz//1024}K" for csz, _, n in arm64["top_res"][:6]
        )
        top_assets_detail = ", ".join(
            f"{n}:{csz//1024}K" for csz, _, n in arm64["top_assets"][:4]
        )
        breakdown_msg = (
            f"arm64({arm64['file']})[{fmt_cats(arm64)}] stored/comp={arm64['stored_entries']}/{arm64['compressed_entries']} | "
            f"univ({univ['file']})[{fmt_cats(univ)}] | "
            f"so_arm64({len(arm64['so_files'])})=[{so_detail}] | "
            f"top_res=[{top_res_detail}] | top_assets=[{top_assets_detail}]"
        )
        print(f"::notice title={args.label} {variant_name} Breakdown::{breakdown_msg}")

    if not all_variant_results:
        print(f"::error::No APKs found under {args.apk_root}")
        return 1

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as out:
            out.write(f"\n## {args.label} Build Output Verification\n\n")
            for variant_name, inspected in all_variant_results:
                out.write(f"### {variant_name}\n\n")
                for info in inspected:
                    out.write(
                        f"- **{info['file']}**: `{info['package']}` v`{info['versionName']}` "
                        f"(`{info['versionCode']}`), `{info['size_mib']} MiB` (`{info['size_bytes']}` B), "
                        f"SHA-256 `{info['sha256']}`, ABIs `{info['native_abis']}`, libs `{len(info['so_files'])}`\n"
                    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
