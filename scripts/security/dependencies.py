"""Generate CycloneDX from the resolved Gradle graph and Cargo lock, and check public coordinates against OSV."""
import argparse
import json
from pathlib import Path
import re
import sys
import time
import tomllib
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
EXTRACTOR = "6ce85c1af05bbb854bae73f8936fd9f75bb8f9e1"
APP = "stream-tube"
NATIVE = "pkg:cargo/videoplayer-bridge@0.1.0"

def cargo_ref(name, version):
    return f"pkg:cargo/{name}@{version}"

def maven_ref(coordinate):
    group, name, version = coordinate.split(":")
    return f"pkg:maven/{group}/{name}@{quote(version, safe='')}"

def component(ref, name, version, **extra):
    return {"type": "library", "bom-ref": ref, "purl": ref, "name": name, "version": version, **extra}

def inventory(gradle, variant="debug", version=None):
    if ":app" not in gradle or not gradle[":app"]:
        raise ValueError("Missing application dependency graph")
    if version is None:
        config = (ROOT / "android/app/build.gradle.kts").read_text()
        match = re.search(r'^\s*versionName\s*=\s*"([^"]+)"\s*$', config, re.MULTILINE)
        if not match:
            raise ValueError("Missing application version in Gradle configuration")
        version = match.group(1)
    app_version = version
    components = {}
    edges = {}
    queries = []
    for key, children in gradle.items():
        ref = APP if key == ":app" else maven_ref(key)
        edges[ref] = {maven_ref(c) for c in children}
        if key == ":app":
            continue
        group, name, version = key.split(":")
        components[ref] = component(ref, name, version, group=group)
        queries.append((ref, {"package": {"ecosystem": "Maven", "name": group + ":" + name}, "version": version}))
        if group == "net.newpipe" or (group == "com.github.TeamNewPipe" and name == "nanojson"):
            commit = EXTRACTOR if group == "net.newpipe" else version
            queries.append((ref, {"commit": commit}))
    lock = tomllib.loads((ROOT / "rust/android-bridge/Cargo.lock").read_text())["package"]
    by_name = {}
    for pkg in lock:
        by_name.setdefault(pkg["name"], []).append(pkg["version"])
    for pkg in lock:
        name, version = pkg["name"], pkg["version"]
        ref = cargo_ref(name, version)
        components[ref] = component(ref, name, version)
        if "checksum" in pkg:
            components[ref]["hashes"] = [{"alg": "SHA-256", "content": pkg["checksum"]}]
            queries.append((ref, {"package": {"ecosystem": "crates.io", "name": name}, "version": version}))
        edges[ref] = set()
        for dep in pkg.get("dependencies", []):
            parts = dep.split()
            versions = by_name[parts[0]]
            if len(parts) == 1 and len(versions) != 1:
                raise ValueError("Ambiguous Cargo dependency")
            edges[ref].add(cargo_ref(parts[0], parts[1] if len(parts) > 1 else versions[0]))
    edges[APP].add(NATIVE)
    if set(components) != (set(edges) - {APP}) or any(edge not in components for links in edges.values() for edge in links):
        raise ValueError("Unresolved SBOM reference")
    bom = {
        "bomFormat": "CycloneDX", "specVersion": "1.5", "version": 1,
        "metadata": {"component": {"type": "application", "bom-ref": APP, "name": "com.jancoo2013.videoplayer", "version": app_version},
                     "properties": [{"name": "gradle.configuration", "value": f":app:{variant}RuntimeClasspath"},
                                    {"name": "cargo.scope", "value": "Complete bridge lockfile including host, build and target-conditional crates"},
                                    {"name": "newpipe.commit", "value": EXTRACTOR}]},
        "components": [components[k] for k in sorted(components)],
        "dependencies": [{"ref": k, "dependsOn": sorted(edges[k])} for k in sorted(edges)]}
    return bom, queries

def query_osv(batch):
    req = Request("https://api.osv.dev/v1/querybatch", data=json.dumps({"queries": batch}).encode(),
                  headers={"Content-Type": "application/json"})
    for attempt in range(3):
        try:
            with urlopen(req, timeout=40) as response:
                return json.load(response)["results"]
        except (HTTPError, URLError, TimeoutError):
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)

def scan(queries):
    hits = {}
    if not queries:
        raise ValueError("The advisory scan requires a nonempty inventory")
    for offset in range(0, len(queries), 75):
        pending = queries[offset:offset+75]
        pages = 0
        while pending:
            pages += 1
            if pages > 20:
                raise ValueError("OSV pagination did not finish")
            results = query_osv([q for _, q in pending])
            if len(results) != len(pending):
                raise ValueError("Incomplete OSV response")
            following = []
            for (ref, q), result in zip(pending, results):
                if not isinstance(result, dict) or not set(result) <= {"vulns", "next_page_token"}:
                    raise ValueError("OSV lookup failed: " + ref)
                for v in result.get("vulns", []):
                    hits.setdefault(ref, set()).add(v["id"])
                if result.get("next_page_token"):
                    following.append((ref, dict(q, page_token=result["next_page_token"])))
            pending = following
    return {ref: sorted(ids) for ref, ids in sorted(hits.items())}

if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("graph", type=Path)
    ap.add_argument("output", type=Path)
    ap.add_argument("--scan", action="store_true")
    ap.add_argument("--variant", choices=("debug", "release"), default="debug")
    ap.add_argument("--version", help="Override the application version from Gradle")
    args = ap.parse_args()
    bom, queries = inventory(json.loads(args.graph.read_text()), args.variant, args.version)
    args.output.write_text(json.dumps(bom, indent=2, ensure_ascii=False) + "\n")
    print(f"SBOM: {len(bom['components'])} components")
    if args.scan:
        findings = scan(queries)
        print(f"OSV: {len(queries)} version or source commit lookups; matches=" + json.dumps(findings, sort_keys=True))
        if findings:
            sys.exit("Review matching advisories for version and reachability")
