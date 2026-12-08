"""Check tracked worktree paths and common credential formats without printing matches."""
from pathlib import Path
import re
import subprocess
import sys

forbidden = {".jks", ".keystore", ".p12", ".pfx"}
pattern = re.compile(rb"-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----|gh[pousr]_[a-zA-Z0-9]{36,}|github_pat_[A-Za-z0-9_]{45,}|AIza[0-9A-Za-z_-]{35}|AKIA[A-Z0-9]{16}")
files = subprocess.check_output(["git", "ls-files", "-z"]).decode().split("\0")
bad = []
for name in filter(None, files):
    p = Path(name)
    if p.suffix.lower() in forbidden or p.name in {"signing-bundle.json", "keystore.properties"} or pattern.search(p.read_bytes()):
        bad.append(name)
if bad:
    sys.exit("Review potential credentials in " + ", ".join(bad))
print("No matching credential formats or signing-key paths in the tracked snapshot")
