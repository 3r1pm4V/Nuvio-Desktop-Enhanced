"""Read-only watcher of reviewed Git upstream refs; never checkout or execute remote code."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import urlsplit

SHA = re.compile(r"^[0-9a-f]{40}$")
NAME = re.compile(r"^[a-z0-9][a-z0-9._-]{0,79}$")
REF = re.compile(r"^refs/heads/[A-Za-z0-9][A-Za-z0-9._/-]{0,149}$")
HOSTS = {"github.com", "gitlab.com"}


def validate(source):
    if not isinstance(source, dict):
        raise ValueError("source entry must be an object")
    if not NAME.fullmatch(source.get("id", "")):
        raise ValueError("invalid source id")
    if source.get("kind") not in {"sdk_reference", "provider"}:
        raise ValueError("invalid source kind")
    if not SHA.fullmatch(source.get("approved_commit", "")):
        raise ValueError("invalid approved commit")
    if not source.get("license") or not source.get("license_url"):
        raise ValueError("license review reference required")
    url = urlsplit(source.get("repository", ""))
    if (url.scheme != "https" or url.netloc not in HOSTS or url.query or url.fragment
            or not re.fullmatch(r"/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+\.git", url.path)
            or any(part in {".", ".."} for part in url.path.split("/"))):
        raise ValueError("source must use an allowlisted public HTTPS git repository")
    ref = source.get("ref", "")
    if not REF.fullmatch(ref) or ".." in ref or "//" in ref or ref.endswith(("/", ".", ".lock")):
        raise ValueError("invalid explicit branch ref")
    return source


def latest_commit(source):
    # No checkout, submodules, credential helper, or execution of remote content.
    env = os.environ.copy()
    env.update(GIT_TERMINAL_PROMPT="0", GIT_CONFIG_NOSYSTEM="1",
               GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_COUNT="0",
               GIT_ALLOW_PROTOCOL="https")
    output = subprocess.run(
        ["git", "-c", "credential.helper=", "-c", "http.followRedirects=false",
         "ls-remote", "--exit-code", "--refs", source["repository"], source["ref"]],
        capture_output=True, text=True, timeout=25, check=True, env=env,
    ).stdout.strip().splitlines()
    if len(output) != 1:
        raise ValueError("unexpected ref response")
    sha, sep, ref = output[0].partition("\t")
    if not sep or ref != source["ref"] or not SHA.fullmatch(sha):
        raise ValueError("invalid ref response")
    return sha


def check(config, lookup=latest_commit):
    if config.get("schema") != 1 or not isinstance(config.get("sources"), list):
        raise ValueError("unsupported source registry")
    if len(config["sources"]) > 50:
        raise ValueError("too many sources")
    sources = [validate(source) for source in config["sources"]]
    if len({source["id"] for source in sources}) != len(sources):
        raise ValueError("duplicate source id")
    rows = []
    for source in sources:
        row = {key: source[key] for key in ("id", "kind", "approved_commit", "license")}
        try:
            latest = lookup(source)
            if not SHA.fullmatch(latest):
                raise ValueError("invalid commit")
            row["latest_commit"] = latest
            row["status"] = "unchanged" if latest == source["approved_commit"] else "review_required"
        except (OSError, ValueError, subprocess.SubprocessError):
            row["status"] = "check_failed"
        rows.append(row)
    return {"schema": 1, "sources": rows}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sources", default="providers/sources.json")
    parser.add_argument("--output", default="provider-upstream-report.json")
    args = parser.parse_args()
    report = check(json.loads(Path(args.sources).read_text(encoding="utf-8")))
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    for row in report["sources"]:
        print(f"{row['id']}: {row['status']}")
    return int(any(row["status"] == "check_failed" for row in report["sources"]))


if __name__ == "__main__":
    raise SystemExit(main())
