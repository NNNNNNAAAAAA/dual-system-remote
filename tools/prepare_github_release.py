"""Prepare both signed APKs and their update manifests for one GitHub Release."""

import argparse
import hashlib
import json
import re
import shutil
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SEGMENT = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
APPS = (
    ("app", "org.dualremote.android", "dualremote", "DualSystemRemote"),
    ("agent", "org.dualremote.agent", "dualremote-tv", "DualSystemRemote-TV-Assistant"),
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    args = parser.parse_args()
    if not SEGMENT.fullmatch(args.tag):
        parser.error("Use a tag of up to 80 letters, digits, dots, underscores or hyphens.")

    destination = ROOT / "dist" / "github" / args.tag
    destination.mkdir(parents=True, exist_ok=True)
    for module, app_id, channel, label in APPS:
        output = ROOT / module / "build" / "outputs" / "apk" / "debug"
        metadata = json.loads((output / "output-metadata.json").read_text(encoding="utf-8"))
        if metadata["applicationId"] != app_id or len(metadata["elements"]) != 1:
            parser.error(f"Expected a single {app_id} APK.")
        element = metadata["elements"][0]
        version = element["versionName"]
        code = element["versionCode"]
        if not SEGMENT.fullmatch(version) or code <= 0:
            parser.error(f"Invalid version for {app_id}.")
        apk = output / element["outputFile"]
        size = apk.stat().st_size
        if not 0 < size <= 256 * 1024 * 1024:
            parser.error(f"APK exceeds the updater's size limit for {app_id}.")
        with apk.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()

        shutil.copyfile(apk, destination / f"{label}-{version}.apk")
        manifest = {
            "schema": 1,
            "package_name": app_id,
            "version_code": code,
            "version_name": version,
            "size_bytes": size,
            "sha256": digest,
            "apk_path": f"/{channel}/release-{code}-{digest}.apk",
            "github_tag": args.tag,
        }
        (destination / f"{channel}-update.json").write_text(
            json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
        )
    print(destination)


if __name__ == "__main__":
    main()
