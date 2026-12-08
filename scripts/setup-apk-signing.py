#!/usr/bin/env python3
"""Generate a disposable PKCS12 fixture for the signing tests."""
import base64
import hashlib
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile

ALIAS = "videoplayer"


def generate():
    password = secrets.token_hex(32)
    env = dict(os.environ, VIDEOPLAYER_KEY_PASSWORD=password)
    with tempfile.TemporaryDirectory(prefix="videoplayer-new-key-") as directory:
        key = Path(directory) / "key.p12"
        subprocess.run(["keytool", "-genkeypair", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "3072",
                        "-validity", "2", "-dname", "CN=Videoplayer Disposable Test", "-storetype", "PKCS12",
                        "-storepass:env", "VIDEOPLAYER_KEY_PASSWORD", "-keypass:env", "VIDEOPLAYER_KEY_PASSWORD",
                        "-keystore", str(key), "-noprompt"], env=env, check=True, stdout=subprocess.DEVNULL)
        cert = subprocess.check_output(["keytool", "-exportcert", "-alias", ALIAS, "-storetype", "PKCS12",
                                        "-keystore", str(key), "-storepass:env", "VIDEOPLAYER_KEY_PASSWORD"], env=env)
        return {"password": password, "keystore_b64": base64.b64encode(key.read_bytes()).decode("ascii"),
                "certificate_sha256": hashlib.sha256(cert).hexdigest()}


if __name__ == "__main__":
    sys.exit("This helper generates disposable test keys only.")
