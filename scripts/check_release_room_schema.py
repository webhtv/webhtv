"""Block Android release candidates that go backwards across update channels."""

import json
from pathlib import Path
import re
import subprocess


DATABASE = "app/src/main/java/com/fongmi/android/tv/db/AppDatabase.java"
SCHEMAS = "app/schemas/com.fongmi.android.tv.db.AppDatabase"
TAG = re.compile(r"v\d+\.\d+\.\d+-(beta-)?(\d{12})")


def latest_releases(tags):
    newest = {}
    for tag in tags:
        match = TAG.fullmatch(tag)
        if match:
            channel, timestamp = match.groups()
            if channel not in newest or timestamp > newest[channel][-12:]:
                newest[channel] = tag
    return newest.values()


def read_schema(ref=None):
    def read(path):
        if ref is None:
            return Path(path).read_text(encoding="utf-8")
        return subprocess.check_output(["git", "show", f"{ref}:{path}"], text=True)

    version = int(re.search(r"public static final int VERSION\s*=\s*(\d+);", read(DATABASE))[1])
    schema = json.loads(read(f"{SCHEMAS}/{version}.json"))["database"]
    if version != schema["version"] or not schema["identityHash"]:
        raise ValueError(f"Invalid Room schema for {ref or 'candidate'}: {version}")
    return version, schema["identityHash"]


def check_compatibility(candidate, released, tag):
    version, identity = candidate
    previous, previous_identity = released
    if version < previous:
        raise ValueError(f"Room downgrade from {tag}: {previous} -> {version}")
    if version == previous and identity != previous_identity:
        raise ValueError(f"Room identity mismatch with {tag} at version {version}")


if __name__ == "__main__":
    current = read_schema()
    releases = subprocess.check_output(["git", "tag", "--list", "v*"], text=True)
    for release in latest_releases(releases.splitlines()):
        check_compatibility(current, read_schema(release), release)
    print(f"database_version={current[0]}")
