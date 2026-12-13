"""Prepare the signed APKs, update manifests, and notes for one GitHub Release."""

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


def section(markdown: str, heading: str) -> str:
    pattern = rf"^## {re.escape(heading)}[ \t]*\n(.*?)(?=^## |\Z)"
    matches = re.findall(pattern, markdown, re.MULTILINE | re.DOTALL)
    if len(matches) != 1 or not matches[0].strip():
        raise ValueError(f"Expected one non-empty '## {heading}' section.")
    return matches[0].strip()


def release_notes(changes_path: Path) -> str:
    changes = changes_path.read_text(encoding="utf-8-sig")
    chinese = section(changes, "更新内容")
    english = section(changes, "What's new")
    if not re.search(r"[\u4e00-\u9fff]", chinese) or not re.search(r"[a-zA-Z]{2,}", english):
        raise ValueError("Provide release changes in both Chinese and English.")

    properties = (ROOT / "gradle.properties").read_text(encoding="utf-8")
    repo = re.search(r"^dualremoteUpdateRepository=([\w.-]+/[\w.-]+)$", properties, re.MULTILINE)
    if not repo:
        raise ValueError("Set dualremoteUpdateRepository in gradle.properties.")
    guides = f"https://github.com/{repo[1]}/blob/main/docs"
    description = section((ROOT / "README.md").read_text(encoding="utf-8"), "项目说明")
    return (
        f"## 更新内容\n\n{chinese}\n\n"
        f"## What's new\n\n{english}\n\n"
        f"[中文使用教程]({guides}/guide.md) · [English user guide]({guides}/guide.en.md)\n\n"
        f"## 项目说明 / About this project\n\n{description}\n"
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("--notes-file", type=Path, help="Bilingual changes (default: docs/releases/<tag>.md).")
    args = parser.parse_args()
    if not SEGMENT.fullmatch(args.tag):
        parser.error("Use a tag of up to 80 letters, digits, dots, underscores or hyphens.")

    changes_path = args.notes_file or ROOT / "docs" / "releases" / f"{args.tag}.md"
    try:
        notes = release_notes(changes_path)
    except (OSError, ValueError) as error:
        parser.error(str(error))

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
    (destination / "release-notes.md").write_text(notes, encoding="utf-8")
    print(destination)


if __name__ == "__main__":
    main()
