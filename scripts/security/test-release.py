"""Exercise unsigned release checks with synthetic inputs."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import dependencies
import release

COMMIT = "1" * 40


class ReleaseGates(unittest.TestCase):
    def test_unpack_rejects_tamper_and_unexpected_entries(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            archive = root / "blob.zip"
            with ZipFile(archive, "w") as file:
                file.writestr("file.json", "{}")
            digest = release.sha256(archive)
            release.unpack(archive, root / "ok", digest, ("file.json",))
            with archive.open("ab") as file:
                file.write(b"modified")
            with self.assertRaises(ValueError):
                release.unpack(archive, root / "wrong-digest", digest, ("file.json",))
            with ZipFile(archive, "w") as file:
                file.writestr("../unexpected", "modified")
            with self.assertRaises(ValueError):
                release.unpack(archive, root / "wrong-name", release.sha256(archive), ("file.json",))

    def test_empty_or_failed_advisory_response_is_fatal(self):
        queries = [("dependency", {"commit": COMMIT})]
        for failed in ([], [{"error": "unavailable"}]):
            with patch.object(dependencies, "query_osv", return_value=failed), self.assertRaises(ValueError):
                dependencies.scan(queries)
        with patch.object(dependencies, "query_osv", side_effect=TimeoutError), self.assertRaises(TimeoutError):
            dependencies.scan(queries)


if __name__ == "__main__":
    unittest.main(verbosity=2)
