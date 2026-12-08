"""Validate unsigned build artifacts and disposable signing fixtures."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile

APP_ID = "com.jancoo2013.videoplayer"
UNSIGNED = "StreamTube-unsigned.apk"
SIGNED = "StreamTube.apk"
BUILD = "build-provenance.json"
RELEASE = "release.json"
SUMS = "SHA256SUMS.txt"
SUPPORT = (
    "StreamTube.cdx.json", "LICENSES.txt", "Stream-Tube-player-source.zip",
    "NewPipeExtractor-v0.27.1-source.zip", "Gradle-wrapper.zip", "Cargo.lock",
)
BUILD_FILES = (UNSIGNED, *SUPPORT, BUILD)
RELEASE_FILES = (SIGNED, *SUPPORT, BUILD, RELEASE, SUMS)
CERT = re.compile(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$", re.M)
HASH = re.compile(r"[0-9a-f]{64}")
MAX_ARCHIVE_BYTES = 250 * 1024 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


def pin(value):
    value = value.strip().lower()
    require(HASH.fullmatch(value), "A valid certificate SHA-256 pin is required")
    return value


def sha256(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def output(*args):
    return subprocess.check_output(args, text=True)


def context(env=os.environ):
    return {
        "repository": env["GITHUB_REPOSITORY"],
        "ref": env["GITHUB_REF"],
        "commit": env["GITHUB_SHA"],
        "workflow": env["GITHUB_WORKFLOW_REF"],
        "run_id": env["GITHUB_RUN_ID"],
        "attempt": env["GITHUB_RUN_ATTEMPT"],
    }


def inspect_apk(sdk, apk):
    apk = Path(apk)
    subprocess.run([sdk / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    badging = output(sdk / "aapt", "dump", "badging", apk)
    package = re.findall(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging, re.M)
    require(len(package) == 1, "APK package information is missing or ambiguous")
    app, code, version = package[0]
    require(app == APP_ID and 21 < int(code) <= 2_100_000_000 and re.fullmatch(r"[0-9][0-9A-Za-z.+-]{0,63}", version),
            "Unexpected application ID or release version")
    require({"sdkVersion:'33'", "targetSdkVersion:'36'", "native-code: 'arm64-v8a'"} <= set(badging.splitlines()),
            "Unexpected SDK levels or native ABI")
    manifest = output(sdk / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    flags = [line.strip() for line in manifest.splitlines()
             if re.match(r"\s*A: android:(debuggable|testOnly)\(", line)]
    require("application-debuggable" not in badging.splitlines()
            and all(re.fullmatch(r"A: android:(debuggable|testOnly)\(0x[0-9a-f]+\)=\(type 0x12\)0x0", line) for line in flags),
            "Debuggable or test-only APK rejected")
    with ZipFile(apk) as zip_file:
        require("lib/arm64-v8a/libvideoplayer_bridge.so" in zip_file.namelist(),
                "Missing ARM64 Rust bridge")
    return {"application_id": app, "version_code": int(code), "version_name": version,
            "min_sdk": 33, "target_sdk": 36, "abi": "arm64-v8a"}


def require_unsigned(apk):
    with ZipFile(apk) as zip_file, Path(apk).open("rb") as file:
        require(not any(re.fullmatch(r"META-INF/[^/]+\.(SF|RSA|DSA|EC)", name, re.I)
                        for name in zip_file.namelist()), "APK already has a JAR signature")
        if zip_file.start_dir >= 16:
            file.seek(zip_file.start_dir - 16)
            require(file.read(16) != b"APK Sig Block 42", "APK already has an APK signing block")


def verify_signer(apksigner, apk, expected):
    expected = pin(expected)
    info = output(apksigner, "verify", "--verbose", "--print-certs", apk)
    require([digest.lower() for digest in CERT.findall(info)] == [expected], "APK signing certificate pin mismatch")
    require("Verified using v2 scheme (APK Signature Scheme v2): true" in info.splitlines(),
            "APK Signature Scheme v2 did not verify")
    return expected


def require_files(directory, expected):
    require({path.name for path in directory.iterdir()} == set(expected)
            and all((directory / name).is_file() and not (directory / name).is_symlink()
                    for name in expected), "Unexpected handoff files")


def write_json(directory, file, data):
    (directory / file).write_text(json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def make_build(directory, sdk):
    require_files(directory, (UNSIGNED, *SUPPORT))
    require_unsigned(directory / UNSIGNED)
    write_json(directory, BUILD, {
        "schema": 1, "source": context(),
        "apk": inspect_apk(sdk, directory / UNSIGNED),
        "sha256": {name: sha256(directory / name) for name in (UNSIGNED, *SUPPORT)},
        "toolchain": {"android_build_tools": "35.0.0", "ndk": "28.2.13676358",
                      "gradle": "8.14.8", "extractor_gradle": "9.9.2",
                      "newpipe_commit": "6ce85c1af05bbb854bae73f8936fd9f75bb8f9e1"},
    })


def read_build(directory, expected, signed=False):
    build = json.loads((directory / BUILD).read_text(encoding="utf-8"))
    require(build["schema"] == 1 and build["source"] == expected, "Build provenance does not match this run")
    hashes = build["sha256"]
    require(set(hashes) == {UNSIGNED, *SUPPORT} and all(HASH.fullmatch(item) for item in hashes.values()),
            "Invalid build checksum manifest")
    for name in SUPPORT if signed else (UNSIGNED, *SUPPORT):
        require(sha256(directory / name) == hashes[name], f"Build checksum mismatch for {name}")
    return build


def check_build(directory, sdk, expected):
    require_files(directory, BUILD_FILES)
    build = read_build(directory, expected)
    require_unsigned(directory / UNSIGNED)
    require(inspect_apk(sdk, directory / UNSIGNED) == build["apk"], "Unsigned APK metadata changed")
    return build


def checksums(directory):
    return "".join(f"{sha256(directory / name)}  {name}\n" for name in RELEASE_FILES if name != SUMS)


def make_release(directory, sdk, expected_pin, signed_apk, destination):
    build = check_build(directory, sdk, context())
    actual = verify_signer(sdk / "apksigner", signed_apk, expected_pin)
    require(inspect_apk(sdk, signed_apk) == build["apk"], "Signing changed APK metadata")
    destination.mkdir()
    shutil.copyfile(signed_apk, destination / SIGNED)
    for name in (*SUPPORT, BUILD):
        shutil.copyfile(directory / name, destination / name)
    write_json(destination, RELEASE, {"schema": 1, "source": build["source"], "apk": build["apk"],
                                      "sha256": sha256(destination / SIGNED),
                                      "certificate_sha256": actual,
                                      "provenance_sha256": sha256(destination / BUILD)})
    (destination / SUMS).write_text(checksums(destination), encoding="ascii")


def check_release(directory, sdk, expected_pin, expected):
    require_files(directory, RELEASE_FILES)
    require((directory / SUMS).read_text(encoding="ascii") == checksums(directory), "Release checksum mismatch")
    build = read_build(directory, expected, signed=True)
    record = json.loads((directory / RELEASE).read_text(encoding="utf-8"))
    actual = verify_signer(sdk / "apksigner", directory / SIGNED, expected_pin)
    require(record == {"schema": 1, "source": expected, "apk": build["apk"],
                       "sha256": sha256(directory / SIGNED), "certificate_sha256": actual,
                       "provenance_sha256": sha256(directory / BUILD)}, "Signed handoff metadata mismatch")
    require(inspect_apk(sdk, directory / SIGNED) == record["apk"], "Signed APK metadata changed")
    return record


def unpack(archive, destination, digest, files):
    require(0 < archive.stat().st_size <= MAX_ARCHIVE_BYTES and sha256(archive) == digest,
            "Artifact archive checksum mismatch")
    with ZipFile(archive) as file:
        entries = file.infolist()
        require(len(entries) == len(files) and {entry.filename for entry in entries} == set(files)
                and sum(entry.file_size for entry in entries) <= MAX_ARCHIVE_BYTES,
                "Unexpected artifact archive contents")
        destination.mkdir()
        for entry in entries:
            # The allowlist contains only flat names. Copy bytes without honoring ZIP file modes.
            with file.open(entry) as source, (destination / entry.filename).open("xb") as target:
                shutil.copyfileobj(source, target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("make-build", "check-build"))
    parser.add_argument("--sdk", required=True, type=Path)
    parser.add_argument("--directory", required=True, type=Path)
    args = parser.parse_args()
    if args.command == "make-build":
        make_build(args.directory, args.sdk)
    else:
        check_build(args.directory, args.sdk, context())
