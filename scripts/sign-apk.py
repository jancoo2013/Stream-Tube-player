#!/usr/bin/env python3
"""Sign an unsigned, aligned APK and emit it only after certificate verification."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

from security.release import pin, require_unsigned, verify_signer

ALIAS = "videoplayer"
PASSWORD_ENV = "VIDEOPLAYER_KEY_PASSWORD"


def unique_fields(items):
    result = dict(items)
    if len(items) != len(result):
        raise ValueError("Duplicate signing bundle fields")
    return result


def sign(apksigner, source, destination, bundle, expected):
    expected = pin(expected)
    if not bundle or len(bundle) > 48_000:
        raise ValueError("Missing or oversized signing bundle")
    data = json.loads(bundle, object_pairs_hook=unique_fields)
    if not isinstance(data, dict) or set(data) != {"password", "keystore_b64", "certificate_sha256"}:
        raise ValueError("Invalid signing bundle fields")
    password = data["password"]
    if not isinstance(password, str) or not re.fullmatch(r"[0-9a-f]{64}", password):
        raise ValueError("Invalid signing bundle password format")
    if not isinstance(data["certificate_sha256"], str) or pin(data["certificate_sha256"]) != expected:
        raise ValueError("Signing bundle certificate claim does not match the configured pin")
    if not isinstance(data["keystore_b64"], str):
        raise ValueError("Invalid signing bundle payload")
    raw = base64.b64decode(data["keystore_b64"], validate=True)
    if not 0 < len(raw) < 32_000:
        raise ValueError("Invalid keystore size")

    destination = Path(destination).resolve()
    source = Path(source).resolve()
    if source == destination or destination.exists():
        raise ValueError("Refusing to overwrite input or an existing output")
    require_unsigned(source)

    # Give keytool and apksigner the password only for key operations, without the bundle.
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG") if k in os.environ}
    env[PASSWORD_ENV] = password
    with tempfile.TemporaryDirectory(prefix="videoplayer-key-", dir=os.environ.get("RUNNER_TEMP")) as secret_dir:
        key = Path(secret_dir) / "key.p12"
        with os.fdopen(os.open(key, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as file:
            file.write(raw)
        cert = subprocess.run(["keytool", "-exportcert", "-alias", ALIAS, "-storetype", "PKCS12",
                               "-keystore", str(key), "-storepass:env", PASSWORD_ENV],
                              env=env, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        if cert.returncode or hashlib.sha256(cert.stdout).hexdigest() != expected:
            raise ValueError("Keystore certificate pin mismatch or unreadable keystore")

        with tempfile.TemporaryDirectory(prefix=".sign-", dir=destination.parent) as output_dir:
            candidate = Path(output_dir) / "candidate.apk"
            result = subprocess.run([apksigner, "sign", "--ks", str(key), "--ks-type", "PKCS12",
                                     "--ks-key-alias", ALIAS, "--ks-pass", f"env:{PASSWORD_ENV}",
                                     "--key-pass", f"env:{PASSWORD_ENV}",
                                     "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
                                     "--v3-signing-enabled", "false", "--v4-signing-enabled", "false",
                                     "--out", str(candidate), str(source)],
                                    env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if result.returncode:
                raise ValueError("APK signing failed")
            verify_signer(apksigner, candidate, expected)
            candidate.replace(destination)
    return expected


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit("Usage: sign-apk.py APKSIGNER INPUT.apk OUTPUT.apk")
    try:
        fingerprint = sign(*sys.argv[1:], os.environ.pop("VIDEOPLAYER_SIGNING_BUNDLE", ""),
                           os.environ.get("VIDEOPLAYER_SIGNER_SHA256", ""))
    except Exception:
        sys.exit("Stable signing failed. Check the bundle, certificate pin and unsigned APK.")
    print("Verified persistent certificate SHA-256:", fingerprint)
