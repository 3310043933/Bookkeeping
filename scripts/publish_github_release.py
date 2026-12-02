"""Publish verified APK assets via a draft, without overwriting existing releases."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

ASSETS = ("SimpleLedger.apk", "SimpleLedger.apk.sha256", "SIGNING_CERTIFICATE.txt", "RELEASE_DATA.json")


def prepare_metadata(directory, badging, commit, run_number, run_attempt, notes_template):
    directory = Path(directory)
    match = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if not match or match[1] != "com.example.foodledger":
        raise ValueError("APK package is not SimpleLedger")
    if re.search(r"^application-debuggable", badging, re.M):
        raise ValueError("Refusing to publish a debuggable APK")
    if not re.fullmatch(r"[0-9a-fA-F]{40}", commit):
        raise ValueError("Invalid source commit")
    if int(run_number) < 1 or int(run_attempt) < 1 or int(match[2]) != 100000 + int(run_number):
        raise ValueError("APK versionCode does not match this build")
    tag = f"build-{int(run_number)}-{int(run_attempt)}"
    data = {"tag": tag, "name": f"简记账 v{match[3]} · 构建 #{int(run_number)}",
            "applicationId": match[1], "versionName": match[3], "versionCode": int(match[2]),
            "commit": commit, "prerelease": False, "assets": list(ASSETS)}
    (directory / "RELEASE_DATA.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    digest = hashlib.sha256((directory / "SimpleLedger.apk").read_bytes()).hexdigest()
    (directory / "SimpleLedger.apk.sha256").write_text(f"{digest}  SimpleLedger.apk\n", encoding="utf-8")
    (directory / "RELEASE_NOTES.md").write_text(
        notes_template + f"\n\n版本：{match[3]}\n构建编号：{run_number}\n源码提交：{commit}\n", encoding="utf-8")
    return data


def publish(directory, repository, tag, commit, run=subprocess.run):
    directory = Path(directory)
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("Invalid GitHub repository")
    if not re.fullmatch(r"build-\d+-\d+", tag) or not re.fullmatch(r"[0-9a-fA-F]{40}", commit):
        raise ValueError("Invalid release tag or commit")
    for name in (*ASSETS, "RELEASE_NOTES.md"):
        if not (directory / name).is_file() or (directory / name).stat().st_size == 0:
            raise ValueError(f"Missing or empty release file: {name}")
    metadata = json.loads((directory / "RELEASE_DATA.json").read_text(encoding="utf-8"))
    if metadata.get("tag") != tag or metadata.get("commit") != commit or metadata.get("applicationId") != "com.example.foodledger" or metadata.get("assets") != list(ASSETS):
        raise ValueError("Release metadata does not match the requested build")
    if metadata.get("prerelease") is not False:
        raise ValueError("Unexpected release type")
    checksum = (directory / "SimpleLedger.apk.sha256").read_text(encoding="utf-8").split()
    expected = hashlib.sha256((directory / "SimpleLedger.apk").read_bytes()).hexdigest()
    if checksum != [expected, "SimpleLedger.apk"]:
        raise ValueError("APK checksum mismatch")
    certificate = (directory / "SIGNING_CERTIFICATE.txt").read_text(encoding="utf-8")
    if not re.search(r"certificate SHA-256 digest: [0-9a-fA-F]{64}", certificate):
        raise ValueError("Signing certificate fingerprint is missing")

    def gh(stage, arguments):
        result = run(["gh", "release", *arguments, "--repo", repository], capture_output=True, text=True)
        if result.returncode:
            raise RuntimeError(f"{stage} failed. No existing public release was overwritten. "
                               f"If a draft was created, inspect it in Releases. {result.stderr.strip()}")

    gh("Draft creation", ["create", tag, "--draft", "--latest=false", "--target", commit,
                           "--title", metadata["name"], "--notes-file", str(directory / "RELEASE_NOTES.md")])
    gh("Asset upload", ["upload", tag, *(str(directory / name) for name in ASSETS)])
    gh("Publication", ["edit", tag, "--draft=false", "--latest"])
    return f"https://github.com/{repository}/releases/latest/download/SimpleLedger.apk"


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    metadata = commands.add_parser("metadata")
    metadata.add_argument("--directory", required=True)
    metadata.add_argument("--build-tools", required=True)
    metadata.add_argument("--commit", required=True)
    metadata.add_argument("--run-number", required=True, type=int)
    metadata.add_argument("--run-attempt", required=True, type=int)
    metadata.add_argument("--notes-template", default=".github/release-notes.md")
    release = commands.add_parser("publish")
    release.add_argument("--directory", required=True)
    release.add_argument("--repository", required=True)
    release.add_argument("--tag", required=True)
    release.add_argument("--commit", required=True)
    args = parser.parse_args()
    if args.command == "metadata":
        tool = Path(args.build_tools) / ("aapt2.exe" if os.name == "nt" else "aapt2")
        badging = subprocess.run([str(tool), "dump", "badging", str(Path(args.directory) / "SimpleLedger.apk")], check=True, capture_output=True, text=True).stdout
        data = prepare_metadata(args.directory, badging, args.commit, args.run_number, args.run_attempt, Path(args.notes_template).read_text(encoding="utf-8"))
        if os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
                output.write(f"tag={data['tag']}\n")
        print(f"Prepared {data['tag']}")
    else:
        print(publish(args.directory, args.repository, args.tag, args.commit))


if __name__ == "__main__":
    main()
