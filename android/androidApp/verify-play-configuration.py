#!/usr/bin/env python3
"""Check the release build wired for Google Play before running Gradle."""

import argparse
from pathlib import Path
import xml.etree.ElementTree as ET


def launcher_labels(resources):
    return [
        (xml.parent.name, label.text)
        for xml in sorted(resources.glob("values*/*.xml"))
        for label in ET.parse(xml).findall("./string[@name='app_name']")
    ]


def check(project):
    app = project / "android" / "androidApp"
    gradle = (app / "build.gradle.kts").read_text()
    assert 'create("playFriends")' in gradle, "Google Play Friends build is missing"
    assert 'create("playQa")' in gradle, "Isolated QA build is missing"
    assert 'applicationId = "com.waltzofempires"' in gradle, "Play application ID changed"
    assert 'applicationIdSuffix = ".q23playqa"' in gradle, "QA package may collide with Play"

    android = "{http://schemas.android.com/apk/res/android}"
    manifest = ET.parse(app / "src/play/AndroidManifest.xml").getroot()
    application = manifest.find("application")
    main = ET.parse(app / "src/main/AndroidManifest.xml").getroot().find("application")
    assert main.get(android + "label") == "@string/app_name"
    assert application.get(android + "label") is None, "Play must use the standard label resource"
    for source_set in ("online", "play", "playFriends"):
        assert not launcher_labels(app / "src" / source_set / "res"), f"{source_set} overrides the published name"
    for source_set, english, russian in (
        ("main", "Waltz of Empires", "Waltz of Empires"),
        ("friends", "Waltz of Empires · Unified Test", "Waltz of Empires · Общий тест"),
        ("playQa", "Waltz · Play QA", "Waltz · Play QA"),
    ):
        labels = launcher_labels(app / "src" / source_set / "res")
        assert len(labels) == 2 and dict(labels) == {
            "values": english,
            "values-ru": russian,
        }, f"Unexpected {source_set} launcher label"
    assert application.get(android + "usesCleartextTraffic") == "false"
    assert application.get(android + "allowBackup") == "true"
    assert application.get(android + "fullBackupContent") == "@xml/play_backup"
    assert application.get(android + "dataExtractionRules") == "@xml/play_data_extraction"
    assert any(
        item.get(android + "name") == "android.permission.INTERNET"
        for item in manifest.findall("uses-permission")
    )
    allowed = {("file", "saves"), ("sharedpref", "greatpowers.xml")}
    legacy_backup = ET.parse(app / "src/play/res/xml/play_backup.xml").getroot()
    modern_backup = ET.parse(app / "src/play/res/xml/play_data_extraction.xml").getroot()
    for section in [legacy_backup, modern_backup.find("cloud-backup"), modern_backup.find("device-transfer")]:
        assert {(entry.get("domain"), entry.get("path")) for entry in section} == allowed
        assert all(entry.tag == "include" for entry in section)
    play_network = ET.parse(app / "src/playFriends/res/xml/play_friends_network.xml").getroot()
    assert not play_network.findall("domain-config"), "Unexpected production trust override"
    assert [c.get("src") for c in play_network.findall(".//certificates")] == ["system"]
    for config in play_network:
        assert config.get("cleartextTrafficPermitted") == "false"

    qa_network = ET.parse(app / "src/playQa/res/xml/play_friends_network.xml").getroot()
    local = qa_network.find("domain-config")
    assert local is not None and local.get("cleartextTrafficPermitted") == "false"
    domain = local.find("domain")
    assert domain is not None and domain.text == "localhost"
    assert domain.get("includeSubdomains") == "false"
    assert [c.get("src") for c in local.findall(".//certificates")] == ["@raw/play_qa_ca"]
    print("Play Friends configuration passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project", type=Path, help="Waltz source root")
    check(parser.parse_args().project)
