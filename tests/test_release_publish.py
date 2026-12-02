import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest

script = Path(__file__).resolve().parents[1] / "scripts" / "publish_github_release.py"
spec = importlib.util.spec_from_file_location("publisher", script)
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)


class ReleasePublicationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        (self.directory / "SimpleLedger.apk").write_bytes(b"synthetic-test-apk")
        (self.directory / "SIGNING_CERTIFICATE.txt").write_text("Signer #1 certificate SHA-256 digest: " + "a" * 64, encoding="utf-8")
        self.commit = "b" * 40
        self.badging = "package: name='com.example.foodledger' versionCode='100007' versionName='3.12'"
        self.metadata = publisher.prepare_metadata(self.directory, self.badging, self.commit, 7, 1, "Release notes")
        self.calls = []

    def run_gh(self, command, **kwargs):
        self.calls.append(command)
        return subprocess.CompletedProcess(command, 0, "", "")

    def publish(self, runner=None):
        return publisher.publish(self.directory, "owner/repo", "build-7-1", self.commit, run=runner or self.run_gh)

    def test_success_uploads_all_assets_before_marking_latest(self):
        url = self.publish()
        self.assertEqual([c[2] for c in self.calls], ["create", "upload", "edit"])
        self.assertIn("--draft", self.calls[0])
        self.assertIn("--latest=false", self.calls[0])
        self.assertNotIn("--clobber", self.calls[1])
        for name in publisher.ASSETS:
            self.assertIn(str(self.directory / name), self.calls[1])
        self.assertIn("--draft=false", self.calls[2])
        self.assertIn("--latest", self.calls[2])
        self.assertTrue(url.endswith("/releases/latest/download/SimpleLedger.apk"))

    def test_existing_release_or_creation_failure_stops_without_upload(self):
        def fail(command, **kwargs):
            self.calls.append(command)
            return subprocess.CompletedProcess(command, 1, "", "release already exists")
        with self.assertRaisesRegex(RuntimeError, "Draft creation"):
            self.publish(fail)
        self.assertEqual(len(self.calls), 1)

    def test_upload_failure_keeps_draft_and_does_not_publish(self):
        def fail_upload(command, **kwargs):
            self.calls.append(command)
            return subprocess.CompletedProcess(command, int(command[2] == "upload"), "", "upload failed")
        with self.assertRaisesRegex(RuntimeError, "Asset upload"):
            self.publish(fail_upload)
        self.assertEqual([c[2] for c in self.calls], ["create", "upload"])

    def test_publication_failure_leaves_uploaded_draft_without_deleting_it(self):
        def fail_edit(command, **kwargs):
            self.calls.append(command)
            return subprocess.CompletedProcess(command, int(command[2] == "edit"), "", "publication failed")
        with self.assertRaisesRegex(RuntimeError, "Publication"):
            self.publish(fail_edit)
        self.assertEqual([c[2] for c in self.calls], ["create", "upload", "edit"])

    def test_wrong_source_commit_is_rejected_before_network_calls(self):
        with self.assertRaisesRegex(ValueError, "metadata"):
            publisher.publish(self.directory, "owner/repo", "build-7-1", "c" * 40, run=self.run_gh)
        self.assertEqual(self.calls, [])

    def test_modified_apk_is_rejected_before_network_calls(self):
        (self.directory / "SimpleLedger.apk").write_bytes(b"tampered")
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.publish()
        self.assertEqual(self.calls, [])

    def test_missing_certificate_rejected_before_network_calls(self):
        (self.directory / "SIGNING_CERTIFICATE.txt").unlink()
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.publish()
        self.assertEqual(self.calls, [])

    def test_metadata_tracks_actual_apk_version_and_retry_tag(self):
        data = publisher.prepare_metadata(self.directory, self.badging, self.commit, 7, 2, "Notes")
        self.assertEqual(data["tag"], "build-7-2")
        self.assertEqual(data["versionName"], "3.12")
        self.assertEqual(data["versionCode"], 100007)
        self.assertIn("3.12", data["name"])
        self.assertEqual(json.loads((self.directory / "RELEASE_DATA.json").read_text(encoding="utf-8")), data)

    def test_wrong_package_debug_build_and_wrong_version_code_rejected(self):
        for badging in [self.badging.replace("com.example.foodledger", "another.app"), self.badging + "\napplication-debuggable", self.badging.replace("100007", "32")]:
            with self.assertRaises(ValueError):
                publisher.prepare_metadata(self.directory, badging, self.commit, 7, 1, "Notes")


if __name__ == "__main__":
    unittest.main()
