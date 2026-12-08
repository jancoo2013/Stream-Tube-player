"""Run from android/ after assembling the selected variant."""
import argparse
import xml.etree.ElementTree as ET
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("variant", nargs="?", choices=("debug", "release"), default="debug")
variant = parser.parse_args().variant
files = list(Path("app/build/intermediates/merged_manifests").glob(f"{variant}/**/AndroidManifest.xml"))
if len(files) != 1:
    raise SystemExit(f"Expected one merged {variant} manifest, found {len(files)}")
root = ET.parse(files[0]).getroot()
a = "{http://schemas.android.com/apk/res/android}"
app = root.find("application")
assert app.get(a + "allowBackup") == "false" and app.get(a + "usesCleartextTraffic") == "false"
if variant == "release":
    assert root.get("package") == "com.jancoo2013.videoplayer"
    assert app.get(a + "debuggable", "false") == "false"
    assert app.get(a + "testOnly", "false") == "false"
permissions = sorted(x.get(a + "name") for x in root if x.tag.startswith("uses-permission"))
print("MERGED_PERMISSIONS=" + ",".join(permissions))
expected_permissions = {
    "android.permission.ACCESS_NETWORK_STATE", "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK", "android.permission.INTERNET",
    "android.permission.WAKE_LOCK", "com.jancoo2013.videoplayer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
assert set(permissions) == expected_permissions, permissions
internal_permission = root.find("permission[@" + a + "name='com.jancoo2013.videoplayer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION']")
assert internal_permission is not None and internal_permission.get(a + "protectionLevel") == "signature"
for x in app:
    if x.tag not in {"service", "provider", "activity", "activity-alias", "receiver"}:
        continue
    name = x.get(a + "name")
    exported = x.get(a + "exported") == "true"
    permission = x.get(a + "permission", "")
    print(f"MERGED_COMPONENT={x.tag} {name} exported={exported} permission={permission}")
    if exported and name != "com.jancoo2013.extractorlab.YoutubeActivity":
        assert name == "androidx.profileinstaller.ProfileInstallReceiver" and permission == "android.permission.DUMP", name
