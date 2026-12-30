"""Release a checked main revision in the same workflow. No tag-trigger dependency."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

REPO = "sc-i/syllaba"
# Artifact eligibility only. Publishing additionally requires a version bump and successful builds.
DISTRIBUTION_APPROVED = (
    os.getenv('GITHUB_REPOSITORY') == REPO and os.getenv('GITHUB_REF') == 'refs/heads/main'
    and os.getenv('GITHUB_REF_PROTECTED') == 'true'
    and os.getenv('GITHUB_EVENT_NAME') in ('push', 'workflow_dispatch')
)
MANIFEST = "app/src/main/AndroidManifest.xml"
PREFIX = "{http://schemas.android.com/apk/res/android}"
ASSETS = ("linux-x86_64.tar.gz", "macos-arm64.tar.gz", "android-input.json")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def semver(s):
    require(re.fullmatch(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)", s), "Invalid stable VERSION")
    return tuple(map(int, s.split(".")))


def metadata(version, manifest):
    semver(version)
    attrs = ET.fromstring(manifest).attrib
    require(attrs["package"] == "ru.stormcage.syllaba", "Unexpected Android package")
    require(version == attrs[PREFIX+"versionName"], "VERSION and versionName differ")
    code = int(attrs[PREFIX+"versionCode"])
    require(0 < code <= 2100000000, "Invalid versionCode")
    return code


def validate():
    version = Path("VERSION").read_text().strip()
    return version, metadata(version, Path(MANIFEST).read_bytes())


def bump(old, new):
    before, after = semver(old[0]), semver(new[0])
    require(after >= before and new[1] >= old[1], "Version regression")
    if after == before:
        require(new[1] == old[1], "Change VERSION together with versionCode")
        return False
    require(new[1] > old[1], "Increase Android versionCode")
    return True


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def prepare(directory, version, commit):
    files = [directory / f"syllaba-{version}-{suffix}" for suffix in ASSETS]
    for f in files:
        require(f.is_file() and not f.is_symlink() and f.stat().st_size, "Missing " + f.name)
    record = json.loads(files[-1].read_bytes())
    require(record.get("signing_eligible") is True and record.get("installable") is False and
            record.get("package") == "ru.stormcage.syllaba", "Not eligible for signing")
    require(record["commit"] == commit and record["version"] == version, "Different Android revision")
    require(re.fullmatch("[0-9a-f]{64}", record["unsigned_sha256"]), "Bad Android digest")
    sums = directory / "SHA256SUMS"
    require(not sums.is_symlink(), "Unsafe manifest")
    sums.write_text("".join(f"{digest(f)}  {f.name}\n" for f in files))
    return files + [sums]


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


class GitHub:
    def api(self, path, method="GET", **body):
        cmd = ["gh", "api", "--method", method, f"repos/{REPO}/{path}"]
        if body:
            cmd.extend(["--input", "-"])
        return json.loads(subprocess.check_output(cmd, input=json.dumps(body).encode() if body else None))

    def pages(self, path):
        for page in range(1, 1001):
            items = self.api(f"{path}?per_page=100&page={page}")
            yield from items
            if len(items) < 100:
                return
        raise ValueError("Too many pages")

    def tag(self, name):
        refs = self.api("git/matching-refs/tags/" + name)
        ref = next((r for r in refs if r["ref"] == "refs/tags/" + name), None)
        if not ref:
            return None
        obj = ref["object"]
        for _ in range(8):
            if obj["type"] == "commit":
                return obj["sha"]
            require(obj["type"] == "tag", "Unexpected tag target")
            obj = self.api("git/tags/" + obj["sha"])["object"]
        raise ValueError("Tag nesting")

    def create_tag(self, tag, sha):
        self.api("git/refs", "POST", ref="refs/tags/" + tag, sha=sha)

    def find(self, tag):
        found = [r for r in self.pages("releases") if r["tag_name"] == tag]
        require(len(found) <= 1, "Ambiguous release")
        return found[0] if found else None

    def draft(self, tag, sha, notes):
        return self.api("releases", "POST", tag_name=tag, target_commitish=sha,
                        name="Syllaba " + tag, draft=True, body=notes)

    def upload(self, tag, file):
        subprocess.run(["gh", "release", "upload", tag, str(file), "--repo", REPO], check=True)

    def publish(self, release):
        self.api(f"releases/{release['id']}", "PATCH", draft=False)


def assets_for(release):
    return {a["name"]: a.get("digest") for a in release["assets"] if a["state"] == "uploaded"}


def reconcile(api, version, commit, files, notes, *, draft_only=False, draft_id=None):
    tag = "v" + version
    marker = f"<!-- syllaba {commit} -->"
    target = api.tag(tag)
    require(target in (None, commit), "Conflicting tag, refusing to move it")
    release = api.find(tag)
    if draft_id is not None:
        require(release and release['id'] == draft_id and release['draft'] and not release['prerelease'], 'Draft changed')
    if release:
        require(target == commit and marker in (release.get("body") or ""), "Unmanaged release")
    if target is None:
        api.create_tag(tag, commit)
    require(api.tag(tag) == commit, "Tag changed")
    if not release:
        release = api.draft(tag, commit, marker + "\n\n" + notes)
    present = assets_for(release)
    expected = {p.name: "sha256:" + digest(p) for p in files}
    if not release["draft"]:
        # Published assets are final. Rebuilds can differ by timestamp or compiler.
        require(all(re.fullmatch("sha256:[0-9a-f]{64}", present.get(n) or "") for n in expected),
                "Published release incomplete")
        print(tag, "already published, unchanged")
        return
    require(set(present) <= set(expected), "Unexpected draft asset")
    for name in present:
        require(present[name] == expected[name], "Different draft asset, recover original artifacts")
    for p in files:
        if p.name not in present:
            api.upload(tag, p)
    ready = api.find(tag)
    require(ready and ready["id"] == release["id"] and ready["draft"] and
            assets_for(ready) == expected and len(ready["assets"]) == len(files), "Upload incomplete")
    require(api.tag(tag) == commit, "Tag changed during upload")
    if draft_only:
        print(tag, 'draft verified; awaiting signed APK')
        return
    api.publish(ready)
    require(not api.find(tag)["draft"], "Publication incomplete")


def plan():
    current = validate()
    rev = git("rev-parse", "HEAD")
    if not git("rev-list", "--parents", "-n", "1", rev).split()[1:]:
        return False
    base = os.environ.get("BASE_SHA") or git("rev-parse", "HEAD^1")
    if base == "0" * 40:
        return False
    require(re.fullmatch("[0-9a-f]{40}", base), "Invalid base commit")
    git("merge-base", "--is-ancestor", base, rev)
    old = git("show", base + ":VERSION")
    previous = old, metadata(old, git("show", base + ":" + MANIFEST))
    return bump(previous, current)


def publish():
    env = os.environ
    require(env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_REF") == "refs/heads/main"
            and env.get("GITHUB_REF_PROTECTED") == "true" and env.get("GITHUB_EVENT_NAME") in
            ("push", "workflow_dispatch"), "Protected main required")
    require(DISTRIBUTION_APPROVED, "Distribution blocked")
    commit = git("rev-parse", "HEAD")
    require(env["GITHUB_SHA"] == commit, "Wrong revision")
    if not plan():
        print("No version increase")
        return
    version, _ = validate()
    api = GitHub()
    require(api.api("compare/" + commit + "...main")["status"] == "identical", "Not on main")
    for tag in git("tag", "--list", "v*").splitlines():
        if re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
            require(semver(tag[1:]) <= semver(version), "A newer version already exists")
    files = prepare(Path("dist"), version, commit)
    notes = ("Исходники и архивы командной строки для Linux x86-64 и macOS arm64. "
             "Нужны Python 3.10+ и glibc 2.39 на Linux или macOS 15 на Apple Silicon. Контрольные суммы в SHA256SUMS.\n\n"
             "android-input.json содержит данные для проверки внешней подписи. "
             "Только подписанный APK пригоден для установки.\n\n"
             f"[Инструкция и лицензии](https://github.com/{REPO}/tree/v{version}#readme)")
    base = env.get("BASE_SHA") or git("rev-parse", "HEAD^1")
    changes = git("diff", "--shortstat", base, commit)
    reconcile(api, version, commit, files[:-1], notes + "\n\n" + changes + "\n"
              + f"[Изменения](https://github.com/{REPO}/compare/{base}...{commit})", draft_only=True)


if __name__ == "__main__":
    command, = sys.argv[1:]
    if command == "eligibility":
        print("approved=" + str(DISTRIBUTION_APPROVED).lower())
    elif command == "validate":
        print(*validate())
    elif command == "publish":
        publish()
    elif command == "plan":
        print("release=" + str(plan()).lower())
    else:
        raise SystemExit("Expected validate, plan or publish")
