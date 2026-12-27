import io
from contextlib import redirect_stdout
from pathlib import Path
from subprocess import CompletedProcess
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import check_apk_legal as legal


NETWORK = '''E: network-security-config (line=1)
    E: base-config (line=2)
      A: cleartextTrafficPermitted=false
        E: trust-anchors (line=3)
            E: certificates (line=4)
              A: src="system" (Raw: "system")'''
BADGING = '''application-label:'Waltz of Empires'
application-label-ru:'Waltz of Empires'
launchable-activity: name='example.MainActivity' label='' icon=''
  uses-feature-not-required: name='android.hardware.camera'
'''
RESOURCES = '''    resource 0x7f0d0001 xml/play_friends_network
      () (file) res/pH.xml type=XML
    resource 0x7f0d0002 xml/other
      () (file) res/other.xml type=XML
'''
PERMISSIONS = ["android.permission.INTERNET", "android.permission.CAMERA", legal.PLAY_RECEIVER_PERMISSION]


def manifest(package=legal.PLAY_PACKAGE, app_attrs="", app_nodes="", permissions=PERMISSIONS, camera="false"):
    return f'''N: android=http://schemas.android.com/apk/res/android (line=2)
  E: manifest (line=2)
    A: package="{package}" (Raw: "{package}")
{''.join('      E: uses-permission (line=10)\n        A: android:name(0x01010003)="' + perm + '"\n' for perm in permissions)}
      E: permission (line=18)
        A: android:name(0x01010003)="{legal.PLAY_RECEIVER_PERMISSION}"
        A: android:protectionLevel(0x01010009)=0x00000002
      E: uses-feature (line=22)
        A: android:name(0x01010003)="android.hardware.camera"
        A: android:required(0x0101028e)={camera}
      E: application (line=24)
        A: {legal.ANDROID_NS}usesCleartextTraffic(0x010104ec)=false
        A: {legal.ANDROID_NS}networkSecurityConfig(0x01010527)=@0x7f0d0001
{app_attrs}{app_nodes}'''


class PlayPolicyTest(unittest.TestCase):
    def inspect(self, compiled_manifest=None, badging=BADGING, resources=RESOURCES, **configs):
        outputs = {"AndroidManifest.xml": compiled_manifest or manifest(), "res/pH.xml": NETWORK, **configs}

        def aapt_run(args, **_):
            self.assertEqual(args[1:3], ["dump", "xmltree"])
            self.assertEqual(args[-2], "--file")
            return CompletedProcess(args, 0, stdout=outputs[args[-1]])

        with patch.object(legal, "failures", []) as failures, patch.object(legal.subprocess, "run", aapt_run), redirect_stdout(io.StringIO()):
            legal.check_play_friends(Path("aapt2"), Path("fixture.apk"), badging, PERMISSIONS, resources)
            return set(failures)

    def test_valid_compiled_manifest_and_referenced_resource(self):
        self.assertEqual(self.inspect(), set())

    def test_qa_package_and_label_are_rejected(self):
        failures = self.inspect(manifest(package="com.waltzofempires.q23playqa"), BADGING.replace("Waltz of Empires", "Waltz · Play 3"))
        self.assertEqual(failures, {"Play package com.waltzofempires", "Play app labels Waltz of Empires in English and Russian"})

    def test_extra_permission_required_camera_and_debug_flags_are_rejected(self):
        compiled = manifest(app_attrs="        A: android:debuggable(0x0101000f)=true\n",
                            app_nodes='          E: profileable (line=26)\n            A: android:shell=true\n',
                            permissions=PERMISSIONS + ["android.permission.ACCESS_FINE_LOCATION"], camera="true")
        self.assertEqual(self.inspect(compiled), {
            "only Play INTERNET, CAMERA and its own signature receiver permission", "camera hardware is optional",
            "Play app is non-debuggable with profiling disabled",
        })

    def test_rejects_other_trust_sources_overrides_or_cleartext(self):
        for config in (NETWORK.replace('src="system"', 'src="user"'), NETWORK.replace("cleartextTrafficPermitted=false", "cleartextTrafficPermitted=true"),
                       NETWORK + "\n    E: domain-config (line=5)", NETWORK + "\n    E: debug-overrides (line=5)"):
            with self.subTest(config=config):
                self.assertEqual(self.inspect(**{"res/pH.xml": config}), {
                    "Play network configuration blocks HTTP and trusts only system roots in every qualifier",
                })

    def test_checks_every_file_of_the_active_resource(self):
        qualified = RESOURCES.replace("    resource 0x7f0d0002", "      (v28) (file) res/unsafe.xml type=XML\n    resource 0x7f0d0002")
        self.assertEqual(self.inspect(resources=qualified, **{"res/unsafe.xml": NETWORK.replace('src="system"', 'src="user"')}), {
            "Play network configuration blocks HTTP and trusts only system roots in every qualifier",
        })


class SoundtrackNoticeTest(unittest.TestCase):
    def inspect(self, omit=None, change=None):
        archive = io.BytesIO()
        with ZipFile(archive, "w") as apk:
            for name in legal.SOUNDTRACK_NOTICES:
                if name == omit:
                    continue
                content = (legal.SOUNDTRACK_NOTICE_DIR / name).read_bytes()
                if name == change:
                    content += b"\n"
                apk.writestr(f"assets/composeResources/waltz/files/licenses/{name}", content)
        with ZipFile(archive) as apk, patch.object(legal, "failures", []) as failures, redirect_stdout(io.StringIO()):
            legal.check_soundtrack_notices(apk)
        return failures

    def test_accepts_both_original_texts(self):
        self.assertEqual(self.inspect(), [])

    def test_rejects_a_missing_or_changed_text(self):
        for name in legal.SOUNDTRACK_NOTICES:
            with self.subTest(name=name):
                expected = [f"APK ships the unmodified historical soundtrack text ({name})"]
                self.assertEqual(self.inspect(omit=name), expected)
                self.assertEqual(self.inspect(change=name), expected)


if __name__ == "__main__":
    unittest.main()
