"""Release metadata must match the source even if two builds share a dictionary."""

from contextlib import redirect_stdout
from hashlib import sha256
import io
from pathlib import Path
import plistlib
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile

if __package__:
    from . import verify_bundle as check
else:
    import verify_bundle as check


class ReleaseChecks(unittest.TestCase):
    def test_launcher_and_selection_need_complete_intent_filters(self):
        app = ET.parse(check.MAIN / "AndroidManifest.xml").find("application")
        launcher = app.find("activity-alias")
        lookup = app.find("activity")
        self.assertTrue(check.accepts(launcher, "MAIN", "LAUNCHER"))
        self.assertTrue(check.accepts(lookup, "PROCESS_TEXT", "DEFAULT", "text/plain"))
        self.assertFalse(check.accepts(lookup, "PROCESS_TEXT", "DEFAULT", "text/html"))
        first = launcher.find("intent-filter")
        category = first.find("category")
        first.remove(category)
        ET.SubElement(launcher, "intent-filter").append(category)
        self.assertFalse(check.accepts(launcher, "MAIN", "LAUNCHER"))

    def package(self, *, folder="Payload/", extension="ipa", privacy=None, **changes):
        version, build = check.ios_versions()
        info = {
            "CFBundleIdentifier": check.PACKAGE,
            "CFBundleExecutable": "IzohliLugat",
            "CFBundleShortVersionString": version,
            "CFBundleVersion": build,
            "MinimumOSVersion": "15.0",
            "UIDeviceFamily": [1, 2],
            "CFBundleSupportedPlatforms": ["iPhoneOS"],
        }
        info.update(changes)
        if privacy is None:
            privacy = (check.ROOT / "ios/IzohliLugat/PrivacyInfo.xcprivacy").read_bytes()
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / ("Test." + extension)
            with zipfile.ZipFile(path, "w") as package:
                root = folder + "IzohliLugat.app/"
                package.writestr(root + "Info.plist", plistlib.dumps(info, fmt=plistlib.FMT_BINARY))
                package.writestr(root + "PrivacyInfo.xcprivacy", privacy)
                package.writestr(root + "dictionary.sqlite", b"same book")
                package.writestr(root + "IzohliLugat", b"test executable")
            with redirect_stdout(io.StringIO()):
                check.check_ios(path, sha256(b"same book").digest())

    def test_device_and_simulator_packages(self):
        self.package()
        self.package(folder="", extension="zip", CFBundleSupportedPlatforms=["iPhoneSimulator"])
        with self.assertRaisesRegex(SystemExit, "device build"):
            self.package(CFBundleSupportedPlatforms=["iPhoneSimulator"])
        with self.assertRaisesRegex(SystemExit, "Payload"):
            self.package(folder="")

    def test_same_dictionary_cannot_hide_the_wrong_app_or_version(self):
        for field, value in [
            ("CFBundleIdentifier", "another.app"), ("CFBundleVersion", "0"),
            ("CFBundleShortVersionString", "0.0"), ("MinimumOSVersion", "17.0"),
            ("UIDeviceFamily", [1]),
        ]:
            with self.subTest(field=field), self.assertRaisesRegex(SystemExit, field):
                self.package(**{field: value})

    def test_privacy_manifest_must_match_the_source(self):
        with self.assertRaisesRegex(SystemExit, "privacy manifest"):
            self.package(privacy=plistlib.dumps({"NSPrivacyTracking": True}))
        with self.assertRaisesRegex(SystemExit, "Invalid property list"):
            self.package(privacy=b"invalid")
