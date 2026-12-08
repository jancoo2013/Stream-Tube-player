#!/usr/bin/env python3
"""Verify release APKs with disposable signing keys. No installation or publication."""
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

from security.release import (APP_ID, SIGNED, SUPPORT, UNSIGNED, check_build, check_release,
                              context, inspect_apk, make_build, make_release, verify_signer)


sign = runpy.run_path(Path(__file__).with_name("sign-apk.py"))["sign"]
generate = runpy.run_path(Path(__file__).with_name("setup-apk-signing.py"))["generate"]


def reject(action, description):
    try:
        action()
    except (ValueError, subprocess.CalledProcessError):
        return
    raise AssertionError(f"Accepted {description}")


def check_android_update(sdk, root, old, update, wrong, bundle, expected, serial):
    assert serial == "emulator-5568"
    android = Path(os.environ["ANDROID_HOME"])
    platform = android / "platforms/android-36/android.jar"
    adb = android / "platform-tools/adb"
    probe_package = APP_ID + ".updateprobe"
    manifest = root / "AndroidManifest.xml"
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{probe_package}">
    <uses-sdk android:minSdkVersion="33" android:targetSdkVersion="36" />
    <application />
    <instrumentation android:name=".SigningUpdateProbe" android:targetPackage="{APP_ID}" />
</manifest>
""", encoding="utf-8")
    classes, dex = root / "classes", root / "dex"
    classes.mkdir()
    dex.mkdir()
    java = Path(__file__).with_name("security") / "SigningUpdateProbe.java"
    subprocess.run(["javac", "--release", "17", "-cp", platform, "-d", classes, java], check=True)
    probe_class = classes / f"{probe_package.replace('.', '/')}/SigningUpdateProbe.class"
    subprocess.run([sdk / "d8", "--lib", platform, "--min-api", "33", "--output", dex, probe_class], check=True)
    unaligned, unsigned, probe = (root / name for name in ("probe-raw.apk", "probe-unsigned.apk", "probe.apk"))
    subprocess.run([sdk / "aapt", "package", "-M", manifest, "-I", platform, "-F", unaligned], check=True)
    subprocess.run([sdk / "aapt", "add", unaligned, "classes.dex"], cwd=dex, check=True)
    subprocess.run([sdk / "zipalign", "-f", "4", unaligned, unsigned], check=True)
    sign(sdk / "apksigner", unsigned, probe, bundle, expected)

    def device(*args, check=True):
        result = subprocess.run([adb, "-s", serial, *args], capture_output=True, text=True, timeout=120)
        if check and result.returncode:
            raise ValueError(f"Emulator command failed: {result.stdout}{result.stderr}")
        return result

    def confirm_state(mode):
        result = device("shell", "am", "instrument", "-w", "-e", "mode", mode, f"{probe_package}/.SigningUpdateProbe")
        assert "task020_probe=ok" in result.stdout and "INSTRUMENTATION_CODE: -1" in result.stdout, result.stdout

    device("install", old)
    device("install", probe)
    confirm_state("write")
    device("install", "-r", update)
    confirm_state("read")
    rejected = device("install", "-r", wrong, check=False)
    assert rejected.returncode != 0 and "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in rejected.stdout + rejected.stderr, rejected
    confirm_state("read")
    print("Android Package Manager accepted the same-key update, preserved private test state, and rejected the wrong key.")


def check_signing(sdk, first, second, debug):
    signer = sdk / "apksigner"
    one, two = generate(), generate()
    bundle = json.dumps(one)
    expected = one["certificate_sha256"]
    with TemporaryDirectory() as folder:
        root = Path(folder)
        signed1, signed2, wrong = (root / name for name in ("v1.apk", "v2.apk", "wrong.apk"))
        assert sign(signer, first, signed1, bundle, expected) == expected
        assert sign(signer, second, signed2, bundle, expected) == expected
        v1, v2 = (inspect_apk(sdk, apk) for apk in (signed1, signed2))
        assert v1["application_id"] == v2["application_id"] == APP_ID
        assert v1["version_code"] + 1 == v2["version_code"]
        assert verify_signer(signer, signed2, expected) == verify_signer(signer, signed1, expected)

        alternate = two["certificate_sha256"]
        assert sign(signer, second, wrong, json.dumps(two), alternate) == alternate
        reject(lambda: verify_signer(signer, wrong, expected), "an APK signed by a different key")
        reject(lambda: inspect_apk(sdk, debug), "a debuggable APK")

        candidate = root / "rejected.apk"
        for bad_bundle, bad_pin in (
            ("", expected), ("{}", expected), ("{malformed:", expected),
            (bundle, ""), (bundle, "b" * 64),
            (json.dumps(dict(one, keystore_b64="!!")), expected),
            (json.dumps(dict(one, password="bad")), expected),
            (json.dumps(dict(two, certificate_sha256=expected)), expected),
        ):
            reject(lambda: sign(signer, first, candidate, bad_bundle, bad_pin), "an invalid signing configuration")
            assert not candidate.exists()
        reject(lambda: sign(signer, signed1, candidate, bundle, expected), "an already signed APK")

        handoff = root / "unsigned"
        handoff.mkdir()
        shutil.copyfile(first, handoff / UNSIGNED)
        for name in SUPPORT:
            (handoff / name).write_text("synthetic metadata\n")
        make_build(handoff, sdk)
        release = root / "release"
        make_release(handoff, sdk, expected, signed1, release)
        check_release(release, sdk, expected, context())
        with (handoff / UNSIGNED).open("ab") as file:
            file.write(b"modified")
        reject(lambda: check_build(handoff, sdk, context()), "a modified unsigned handoff")
        with (release / SIGNED).open("r+b") as file:
            file.seek(30)
            byte = file.read(1)
            file.seek(30)
            file.write(bytes([byte[0] ^ 1]))
        reject(lambda: check_release(release, sdk, expected, context()), "a modified signed handoff")

        # Exercise the real CLI's secret-bearing process with invalid input. Capture both streams.
        result = subprocess.run([sys.executable, str(Path(__file__).with_name("sign-apk.py")),
                                 signer, first, candidate], text=True, capture_output=True,
                                env={"VIDEOPLAYER_SIGNING_BUNDLE": bundle, "VIDEOPLAYER_SIGNER_SHA256": "f" * 64})
        assert result.returncode != 0 and not candidate.exists()
        assert all(secret not in result.stdout + result.stderr for secret in (bundle, one["password"], one["keystore_b64"]))
        serial = os.environ.get("VIDEOPLAYER_TEST_EMULATOR")
        if serial:
            check_android_update(sdk, root, signed1, signed2, wrong, bundle, expected, serial)
        assert not list(root.glob(".sign-*"))
    print(f"APK signatures and policies verified for versions {v1['version_code']} → {v2['version_code']} with disposable keys.")


if __name__ == "__main__":
    check_signing(*(Path(arg) for arg in sys.argv[1:]))
