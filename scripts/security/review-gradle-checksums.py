"""Check the Gradle baseline structure and corroborate selected pins at source repositories."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
from pathlib import Path
import re
from urllib.error import HTTPError, URLError
from urllib.request import urlopen
from time import sleep
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "android/gradle/verification-metadata.xml"
EXTRACTOR = ROOT / "scripts/security/newpipe-verification-metadata.xml"
NS = {"v": "https://schema.gradle.org/dependency-verification"}
GOOGLE = "https://dl.google.com/dl/android/maven2"
CENTRAL = "https://repo.maven.apache.org/maven2"
JITPACK = "https://jitpack.io"
REVIEW = {
    ("com.android.tools.build", "gradle"): GOOGLE,
    ("com.android.tools.build", "aapt2"): GOOGLE,
    ("androidx.media3", "media3-datasource-okhttp"): GOOGLE,
    ("androidx.media3", "media3-exoplayer"): GOOGLE,
    ("org.jetbrains.kotlin", "kotlin-gradle-plugin"): CENTRAL,
    ("org.robolectric", "robolectric"): CENTRAL,
    ("org.jsoup", "jsoup"): CENTRAL,
    ("org.mozilla", "rhino"): CENTRAL,
    ("org.mozilla", "rhino-engine"): CENTRAL,
    ("com.github.TeamNewPipe", "nanojson"): JITPACK,
}


def read_pins(path):
    doc = ET.parse(path)
    config = doc.find("v:configuration", NS)
    if len(config) != 2 or config.findtext("v:verify-metadata", namespaces=NS) != "true":
        raise ValueError(f"Unexpected verification rules in {path.name}")
    pins = {}
    for component in doc.findall(".//v:component", NS):
        coord = tuple(component.attrib[k] for k in ("group", "name", "version"))
        for artifact in component:
            key = (*coord, artifact.attrib["name"])
            value = artifact.find("v:sha256", NS)
            if len(artifact) != 1 or value is None or len(value) or not re.fullmatch("[0-9a-f]{64}", value.attrib["value"]):
                raise ValueError(f"Unexpected pin or exception for {key}")
            if key in pins:
                raise ValueError(f"Duplicate pin for {key}")
            pins[key] = value.attrib["value"]
    if not pins:
        raise ValueError(f"No pins in {path.name}")
    return pins


def corroborate(item):
    (group, name, version, filename), (repo, expected) = item
    suffix = f"{group.replace('.', '/')}/{name}/{version}/{filename}"
    mirrors = (repo, "https://maven-central.storage-download.googleapis.com/maven2",
               "https://repo1.maven.org/maven2") if repo == CENTRAL else (repo,)
    for attempt in range(3):
        for mirror in mirrors:
            url = f"{mirror}/{suffix}"
            try:
                with urlopen(url, timeout=60) as artifact:
                    actual = hashlib.file_digest(artifact, "sha256").hexdigest()
            except HTTPError as exc:
                if exc.code not in (429, 500, 502, 503, 504):
                    raise
                last_error = exc
                print(f"Transient HTTP {exc.code}: {url}", flush=True)
                continue
            except (URLError, TimeoutError) as exc:
                last_error = exc
                print(f"Transient connection failure: {url}: {exc}", flush=True)
                continue
            if actual != expected:
                raise ValueError(f"Source repository checksum mismatch for {group}:{name}:{version}/{filename}")
            return
        if attempt < 2:
            sleep(30 * (attempt + 1))
    raise RuntimeError(f"Unable to corroborate pinned artifact {suffix}") from last_error


if __name__ == "__main__":
    app, upstream = read_pins(ANDROID), read_pins(EXTRACTOR)
    common = app.keys() & upstream.keys()
    if not common or any(app[key] != upstream[key] for key in common):
        raise SystemExit("The app and extractor Gradle baselines disagree")
    reviewed = {}
    for key, digest in (app | upstream).items():
        group, name, version, filename = key
        repo = REVIEW.get((group, name))
        if group == "com.google.guava" and name == "guava" and filename == f"guava-{version}.jar" and version.endswith("-android"):
            repo = CENTRAL
        if repo and filename.endswith((".jar", ".aar")):
            reviewed[key] = (repo, digest)
    with ThreadPoolExecutor(max_workers=3) as fetches:
        list(fetches.map(corroborate, reviewed.items()))
    print(f"Gradle pin review: {len(app)} app, {len(upstream)} extractor, {len(common)} matching in both; "
          f"{len(reviewed)} critical binaries corroborated at source repositories.")
