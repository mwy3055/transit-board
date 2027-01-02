"""Queue worker client and trusted GitHub Actions publisher. See docs/issue-worker.md."""

import argparse
import base64
import hashlib
import http.client
import io
import json
import os
import re
import subprocess
import sys
import time
import zipfile
from pathlib import Path
from urllib.parse import quote

REPO = "mwy3055/transit-board"
OWNER = REPO.split("/")[0]
BOT = "hsk-worker[bot]"
BOT_ID = 374702460
WORKFLOW = "issue-worker-publish.yml"
STATES = {"codex:" + s for s in ("queued", "running", "review", "blocked", "done")}
DIRECT = ("direct-release", "direct-commit", "direct-pr", "direct-comment")
OPERATIONS = ("claim", "note", "commit", "pr", "review", "no-change", "block", *DIRECT)


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def oid(value):
    return isinstance(value, str) and re.fullmatch("[0-9a-f]{40}", value)


def api(path, method="GET", data=None):
    # Request bodies go through stdin. Never echo tokens, event payloads or API bodies.
    args = [
        "gh",
        "api",
        "--hostname",
        "github.com",
        "--method",
        method,
        "-H",
        "X-GitHub-Api-Version: 2026-03-10",
        path,
    ]
    if data is not None:
        args.extend(["--input", "-"])
    result = subprocess.run(
        args, input=json.dumps(data).encode() if data is not None else b"", capture_output=True, timeout=90
    )
    if result.returncode:
        status = re.search(rb"HTTP (\d{3})", result.stderr)
        code = status[1].decode() if status else "unknown"
        raise ValueError(f"{method} {path} failed (HTTP {code}). Check GitHub before retrying.")
    return json.loads(result.stdout) if result.stdout.strip() else None


def repo(path, method="GET", **data):
    return api(f"repos/{REPO}/{path}", method, data or None)


def pages(path):
    page = 1
    while True:
        items = repo(f"{path}?per_page=100&page={page}")
        yield from items
        if len(items) < 100:
            return
        page += 1


def bot(user):
    return (
        isinstance(user, dict)
        and user.get("id") == BOT_ID
        and user.get("login") == BOT
        and user.get("type") == "Bot"
    )


def check_token():
    require(
        os.environ.get("GH_TOKEN") and os.environ.get("APP_SLUG") == "hsk-worker",
        "Expected an hsk-worker installation token",
    )
    access = api("installation/repositories?per_page=2")
    repos = access["repositories"]
    require(
        access["total_count"] == len(repos) == 1
        and repos[0]["full_name"] == REPO
        and str(repos[0]["id"]) == os.environ["GITHUB_REPOSITORY_ID"],
        "Token scope does not match this repository",
    )
    require(bot(api("users/" + quote(BOT))), "Unexpected bot account")


def validate_files(files):
    require(isinstance(files, list) and files, "No staged files")
    seen = set()
    for entry in files:
        require(
            set(entry) == {"path", "mode", "sha"}
            and oid(entry["sha"])
            and entry["mode"] in ("100644", "100755"),
            "Expected a regular Git blob",
        )
        path = entry["path"]
        parts = path.lower().split("/")
        require(
            not {"", ".", "..", ".git", ".gitmodules"}.intersection(parts)
            and parts[:2] != [".github", "workflows"]
            and "\\" not in path
            and not re.search(r"[\x00-\x1f\x7f]", path)
            and path not in seen,
            "Unsafe, duplicate or workflow path",
        )
        seen.add(path)
    for path in seen:
        require(
            not seen.intersection(str(p) for p in Path(path).parents), "A file cannot also be a directory"
        )


def git(*args):
    return subprocess.check_output(["git", *args], timeout=60)


def staged(head):
    require(git("rev-parse", "HEAD").decode().strip() == head, "Unexpected local HEAD")
    tree = git("write-tree").decode().strip()
    raw = git("diff-tree", "--no-commit-id", "--no-renames", "--no-abbrev", "-r", "--raw", "-z", head, tree)
    records = iter(raw.split(b"\0")[:-1])
    files = []
    for meta in records:
        _, mode, _, sha, status = meta.decode().split()
        require(status in ("A", "M"), "Only additions and modifications are supported")
        files.append({"mode": mode, "sha": sha, "path": next(records).decode()})
    validate_files(files)
    return tree, files


def upload(files):
    # These Git objects have no user attribution and create no refs or commits.
    for sha in dict.fromkeys(entry["sha"] for entry in files):
        encoded = base64.b64encode(git("cat-file", "blob", sha)).decode()
        result = repo("git/blobs", "POST", encoding="base64", content=encoded)
        require(result["sha"] == sha, "Uploaded blob differs from the staged version")


def branch_head(branch):
    ref = f"heads/{branch}"
    refs = repo(f"git/matching-refs/{ref}")
    return next((r["object"]["sha"] for r in refs if r["ref"] == f"refs/{ref}"), None)


def check_commit(sha, request):
    require(oid(sha), "Invalid commit SHA")

    # The new commit may not have a branch yet. Log its validated SHA and the
    # failed check, never commit contents, account details or API responses.
    def check(condition, field):
        require(condition, f"Commit {sha} failed {field} verification")

    commit = repo(f"commits/{sha}")
    check(isinstance(commit, dict) and commit.get("sha") == sha, "SHA")
    parents = commit.get("parents")
    check(
        isinstance(parents, list)
        and len(parents) == 1
        and isinstance(parents[0], dict)
        and parents[0].get("sha") == request["head"],
        "parent",
    )
    data = commit.get("commit")
    check(isinstance(data, dict), "metadata")
    tree = data.get("tree")
    check(isinstance(tree, dict) and tree.get("sha") == request["tree"], "tree")
    message = data.get("message")
    check(isinstance(message, str) and message.rstrip() == request["message"].rstrip(), "message")
    check(bot(commit.get("author")), "author identity")
    check(bot(commit.get("committer")), "committer identity")


def check_parent(branch, request, base):
    parent = request["head"]
    current = branch_head(branch)
    if current and current != parent:
        # A previous dispatch may already have published this exact commit.
        check_commit(current, request)
    if not current:
        require(parent == base and not request.get("pr"), "Cannot create a branch from this parent")
    return current


def publish_commit(branch, request, base):
    parent = request["head"]
    current = check_parent(branch, request, base)
    if current and current != parent:
        return current
    base_tree = repo(f"git/commits/{parent}")["tree"]["sha"]
    files = request["files"]
    require(request["tree"] != base_tree, "Empty change")
    # A Git tree API entry can otherwise silently replace a directory with a blob.
    previous = repo(f"git/trees/{base_tree}?recursive=1")
    require(not previous["truncated"], "Cannot check every original path")
    modes = {e["path"]: e["mode"] for e in previous["tree"]}
    for entry in files:
        path = entry["path"]
        require(
            modes.get(path, "100644") in ("100644", "100755")
            and all(modes.get(str(p), "040000") == "040000" for p in Path(path).parents),
            "Cannot replace directories, links or submodules",
        )
    created = repo("git/trees", "POST", base_tree=base_tree, tree=[dict(f, type="blob") for f in files])
    require(created["sha"] == request["tree"], "Remote tree differs from the reviewed index")
    # GitHub's automatic signature can attribute the commit to web-flow.
    # Pin both Git identities to the verified app, never to dispatch inputs.
    identity = {"name": BOT, "email": f"{BOT_ID}+{BOT}@users.noreply.github.com"}
    commit = repo(
        "git/commits",
        "POST",
        message=request["message"],
        tree=created["sha"],
        parents=[parent],
        author=identity,
        committer=identity,
    )
    sha = commit.get("sha") if isinstance(commit, dict) else None
    check_commit(sha, request)
    if request["op"] == "direct-commit":
        direct_target(request)
    else:
        queue_event(request["issue"], request["event"], request)
        require(issue_state(request["issue"]) == {"codex:running"}, "Queue state changed")
    require(branch_head(branch) == current, "Branch moved during publication")
    if current:
        repo(f"git/refs/heads/{branch}", "PATCH", sha=sha, force=False)
    else:
        repo("git/refs", "POST", ref=f"refs/heads/{branch}", sha=sha)
    require(branch_head(branch) == sha, "Could not verify the published branch")
    return sha


def links_issue(body, issue):
    first = (body or "").partition("\n")[0].strip()
    return re.fullmatch(rf"Closes #{issue}|관련 이슈 #{issue}(?: · .*)?", first)


def claim_id(issue, event, run):
    require(re.fullmatch(r"[\w.:-]{1,128}", run), "Invalid run ID")
    return hashlib.sha256(f"{issue}:{event}:{run}".encode()).hexdigest()[:20]


# Guard common accidental disclosures before dispatch and again before writing.
# Review the meaning of the text and every attachment separately.
PRIVATE_TEXT = re.compile(
    r"(?i)github_pat_|gh[pousr]_[a-z0-9]{12,}|-----BEGIN [A-Z ]*PRIVATE KEY-----"
    r"|\b(?:authorization|password|gh_token|github_token|api[_-]?key)\s*[:=]\s*\S"
    r"|\bbearer\s+\S+|(?:^|\W)(?:/(?:home|Users|root|workspace|tmp|mnt)/|[a-z]:[\\/])"
    r"|-XX:|-Xmx\d|Traceback \(most recent call last\)"
    r"|(?:실행|세션|\brun|\bsession)[ _-]?id\s*[:=]\s*\S"
    r"|[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"
)


def check_public_text(text, request):
    require(
        not re.search(r"<!--\s*(?:issue-worker:|codex:comment\b)", text, re.I),
        "Leave recovery markers to the publisher",
    )
    # GitHub-hosted attachments use UUIDs. Comparison images can predate this head.
    public = re.sub(r"https://github\.com/user-attachments/assets/[0-9a-f-]{36}\b", "", text)
    require(not PRIVATE_TEXT.search(public), "Remove private details from public text")
    if request["op"] in ("pr", "direct-pr"):
        public = re.sub(
            rf"https://raw\.githubusercontent\.com/{REPO}/[0-9a-f]{{40}}/(?=docs/screenshots/)",
            "",
            public,
        )
    # Avoid publishing arbitrary object IDs, including trees from failed uploads.
    allowed = {request["main"]}
    if (
        request["op"] in ("pr", "direct-pr", "no-change", "direct-comment") and "head" in request
        or request["op"] == "note" and "pr" in request
    ):
        allowed.add(request["head"])
    require(
        all(sha in allowed for sha in re.findall(r"(?i)(?<![0-9a-f])[0-9a-f]{40}(?![0-9a-f])", public)),
        "Use short public commit references or verified base/head SHAs",
    )


def check_direct_fields(request):
    op = request["op"]
    fields = {"op", "main", "head"}
    if op == "direct-release":
        fields.update(("body", "digest", "blobs"))
        require(request.get("head") == request["main"] and request.get("body", "").strip(),
                "Expected current main and reviewed release notes")
        blobs = request.get("blobs")
        require(isinstance(blobs, list) and 1 <= len(blobs) <= 16 and all(map(oid, blobs))
                and re.fullmatch("[0-9a-f]{64}", request.get("digest", "")), "Invalid APK manifest")
    elif op == "direct-comment":
        fields.update(("issue", "body"))
        require("issue" in request, "Specify an issue or PR number")
    else:
        fields.update(("branch", "pr"))
        fields.update(("message", "files", "tree") if op == "direct-commit" else ("title", "body"))
        branch = request.get("branch", "")
        require(
            re.fullmatch(r"codex/[a-z0-9][a-z0-9_-]{0,99}", branch)
            and not re.match(r"codex/issue-[0-9]+(?:-|$)", branch)
            and (re.fullmatch(r"codex/interactive-[a-z0-9][a-z0-9_-]*", branch) or "pr" in request),
            "Use a separate codex/interactive-* branch or a specific non-queue Codex PR",
        )
    require(request.keys() <= fields, "Unexpected direct publication fields")


def prepare_request(request):
    request = request.copy()
    op = request["op"]
    require(op in OPERATIONS, "Unknown issue-worker operation")
    if op in DIRECT:
        check_direct_fields(request)
    else:
        require("branch" not in request, "Queue branches are determined by issue number")
        require("issue" in request and "event" in request, "Expected queue issue and event")
    for field in ("issue", "event", "pr"):
        if field in request:
            value = request[field]
            require(type(value) is int and (value != 0 if field == "event" else value > 0),
                    "Invalid issue, event or PR number")
    require(oid(request["main"]), "Invalid main SHA")
    needs_head = op in ("pr", "review", "no-change", "commit", "direct-commit", "direct-pr")
    if needs_head or "pr" in request or "head" in request:
        require(oid(request.get("head")), "Expected a full parent or PR head SHA")
    if op in ("no-change", "review"):
        require("pr" in request, "Expected a PR number")
    if request.get("ready"):
        require(op == "pr" and "pr" in request, "Only an existing PR can be promoted")
    if "run" in request:
        require(op == "claim" and "claim_id" not in request, "Unexpected run ID")
        request["claim_id"] = claim_id(request["issue"], request["event"], request.pop("run"))
    if op == "claim":
        require(re.fullmatch(r"[0-9a-f]{20}", request.get("claim_id", "")), "Missing claim ID")
        require(("pr" in request) == ("head" in request), "Include both PR and head for a recheck")
    for field in ("title", "body", "message"):
        if field in request:
            check_public_text(request[field], request)
    if op in ("note", "block", "no-change", "pr", "direct-pr", "direct-comment"):
        require(request.get("body", "").strip(), "Missing reviewed text")
    if op in ("pr", "direct-pr"):
        require(request.get("title", "").strip(), "Missing PR title")
    if op == "pr":
        require(
            links_issue(request["body"], request["issue"])
            if "pr" in request
            else request["body"].splitlines()[0] == f"Closes #{request['issue']}",
            "PR body must start with the matching Closes line",
        )
    if op in ("commit", "direct-commit"):
        require(oid(request["tree"]) and request.get("message", "").strip(), "Invalid commit")
        validate_files(request["files"])
    return request


def issue_state(number):
    issue = repo(f"issues/{number}")
    require(issue["state"] == "open" and "pull_request" not in issue, "Expected an open issue")
    return STATES.intersection(label["name"] for label in issue["labels"])


def transition(number, source, target):
    states = issue_state(number)
    require(source in states and states <= {source, target}, "Unexpected queue state")
    path = f"issues/{number}/labels"
    if target not in states:
        require(repo(f"labels/{quote(target)}")["name"] == target, "Missing queue label")
        repo(path, "POST", labels=[target])
    require(issue_state(number) == {source, target}, "Could not verify target label")
    repo(f"{path}/{quote(source)}", "DELETE")
    require(issue_state(number) == {target}, "Could not verify label transition")


def find_comment(number, marker):
    matches = [c for c in pages(f"issues/{number}/comments") if bot(c["user"]) and c["body"].endswith(marker)]
    require(len(matches) <= 1, "Ambiguous bot comments")
    return matches[0] if matches else None


def comment_once(number, marker, text):
    body = f"{text.rstrip()}\n\n{marker}"
    existing = find_comment(number, marker)
    if not existing:
        posted = repo(f"issues/{number}/comments", "POST", body=body)
        require(bot(posted["user"]), "Unexpected comment author")
        existing = repo(f"issues/comments/{posted['id']}")
        require(bot(existing["user"]), "Could not verify the comment author")
    require(existing["body"] == body, "Conflicting comment for this event")
    return existing["html_url"]


def current_pr(issue, branch, request):
    prs = repo(f"pulls?state=open&head={quote(OWNER + ':' + branch, safe='')}")
    require(len(prs) <= 1, "Multiple open PRs for this branch")
    if not prs:
        require("pr" not in request, "The expected PR is no longer open")
        return None
    pr = prs[0]
    require(
        pr["base"]["ref"] == "main"
        and pr["head"]["ref"] == branch
        and (pr["head"]["repo"] or {}).get("full_name") == REPO
        and (bot(pr["user"]) or pr["user"]["login"] == OWNER)
        and links_issue(pr["body"], issue),
        "Unexpected PR owner, repository, base, branch or issue link",
    )
    require(
        pr["number"] == request.get("pr")
        or (request["op"] == "pr" and "pr" not in request and bot(pr["user"])),
        "Specify the existing PR explicitly",
    )
    if request["op"] != "commit":
        require(pr["head"]["sha"] == request["head"], "PR head changed")
    return pr


def owner_requested(pr):
    return any(user["login"] == OWNER for user in pr["requested_reviewers"])


def ensure_owner_review(pr):
    # Legacy PRs can be authored by the owner, who cannot review their own PR.
    if not bot(pr["user"]) or owner_requested(pr):
        return
    number, head = pr["number"], pr["head"]["sha"]
    # GitHub removes a reviewer from the pending list once they submit a review.
    if any(
        (review["user"] or {}).get("login") == OWNER
        and review["commit_id"] == head
        and review["state"] in ("APPROVED", "CHANGES_REQUESTED")
        for review in pages(f"pulls/{number}/reviews")
    ):
        return
    updated = repo(f"pulls/{number}/requested_reviewers", "POST", reviewers=[OWNER])
    require(
        updated["number"] == number
        and updated["head"]["sha"] == head
        and updated["state"] == "open"
        and not updated["draft"]
        and owner_requested(updated),
        "Could not verify the owner review request",
    )


def direct_target(request):
    """Bind an interactive change to an isolated branch or an explicit existing PR."""
    branch = request["branch"]
    current = branch_head(branch)
    prs = repo(f"pulls?state=all&head={quote(OWNER + ':' + branch, safe='')}")
    require(len(prs) <= 1, "Ambiguous interactive branch history")
    if prs:
        pr = prs[0]
        require(
            pr["state"] == "open"
            and pr["base"]["ref"] == "main"
            and pr["head"]["ref"] == branch
            and (pr["head"]["repo"] or {}).get("full_name") == REPO
            and pr["head"]["sha"] == current
            and (bot(pr["user"]) or pr["user"]["login"] == OWNER),
            "Unexpected interactive PR",
        )
        require(
            pr["number"] == request.get("pr")
            or (request["op"] == "direct-pr" and "pr" not in request and bot(pr["user"])),
            "Specify the matching PR explicitly",
        )
        if request["op"] == "direct-pr":
            require(bot(pr["user"]) and not pr["draft"], "Only edit a ready bot PR")
    else:
        require("pr" not in request, "Missing interactive PR")
        pr = None
    if request["op"] == "direct-pr":
        require(current == request["head"], "Interactive PR head changed")
    if current and (not pr or request["op"] == "direct-pr"):
        commit = repo(f"commits/{current}")
        require(
            commit["sha"] == current and bot(commit["author"]) and bot(commit["committer"]),
            "Unverified interactive branch owner",
        )
    return pr


def direct_comment_marker(request):
    key = f"{request['issue']}:{request.get('head', '')}:{request['body'].rstrip()}"
    digest = hashlib.sha256(key.encode()).hexdigest()[:20]
    return f"<!-- codex:comment id={digest} -->"


def check_comment_target(request):
    number = request["issue"]
    target = repo(f"issues/{number}")
    require(target["number"] == number and not target["locked"], "Unexpected or locked target")
    if "pull_request" in target:
        pr = repo(f"pulls/{number}")
        require(pr["number"] == number and request.get("head") == pr["head"]["sha"], "Specify the current PR head")
    else:
        require("head" not in request, "Expected a PR")


# Base64 and JSON must fit in the Cloud proxy's request budget.
CHUNK = 4 * 1024 * 1024
CERT = "ad9fc9083c5c2da870f947a318571187ae9e6b6b72265d156c5135ef3ae1630e"


def chunks(data):
    for offset in range(0, len(data), CHUNK):
        yield data[offset:offset + CHUNK]


def blob_id(data):
    return hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()


def inspect_apk(data, head):
    # Use the same immutable input bytes for inspection and transfer. Do not
    # pass signing or GitHub credentials to Android tools.
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    require(sdk, "Set ANDROID_HOME for release verification")
    tools = Path(sdk) / "build-tools" / "36.0.0"
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "HOME") if k in os.environ}
    with os.fdopen(os.memfd_create("release.apk"), "wb") as apk:
        apk.write(data)
        apk.flush()
        fd = apk.fileno()
        path = f"/proc/self/fd/{fd}"

        def run(tool, *args):
            return subprocess.run(
                [tools / tool, *args], pass_fds=(fd,), env=env, check=True,
                timeout=60, capture_output=True, text=True,
            ).stdout

        certs = run("apksigner", "verify", "--verbose", "--print-certs", path)
        require(re.findall(r"^Signer #\d+ certificate SHA-256 digest: (\w+)$", certs, re.M) == [CERT]
                and "Verified using v2 scheme (APK Signature Scheme v2): true" in certs,
                "Expected the Transit Board release signature")
        info = run("aapt", "dump", "badging", path)
        match = re.match(
            r"package: name='com\.hsk\.transitboard' versionCode='([1-9]\d*)' versionName='(\d+\.\d+\.\d+)'",
            info,
        )
        require(match and "application-debuggable" not in info and "sdkVersion:'23'" in info.splitlines(),
                "Unexpected APK identity or build type")
        xml = run("aapt", "dump", "xmltree", path, "AndroidManifest.xml")
        require("io.github.hsk.updater.compose.InstallReceiver" in xml and REPO in xml
                and not re.search("LocalReadback|SeoulKeyProvider|localtransition", xml),
                "Unexpected release manifest")
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        metadata = archive.read("META-INF/version-control-info.textproto").decode()
        require(re.findall(r'revision: "([^"]+)"', metadata) == [head], "APK revision mismatch")
    return "v" + match[2], "com.hsk.transitboard-" + match[1] + ".apk"


def release_target(request, data):
    require(hashlib.sha256(data).hexdigest() == request["digest"]
            and [blob_id(part) for part in chunks(data)] == request["blobs"], "APK content mismatch")
    tag, name = inspect_apk(data, request["main"])
    latest = repo("releases/latest")
    old = latest["tag_name"]
    require(re.fullmatch(r"v\d+\.\d+\.\d+", old)
            and tuple(map(int, tag[1:].split("."))) > tuple(map(int, old[1:].split("."))),
            "Expected a newer stable version")
    codes = [int(m[1]) for asset in latest["assets"]
             if (m := re.fullmatch(r"com\.hsk\.transitboard-(\d+)\.apk", asset["name"]))]
    require(len(codes) == 1 and int(name.split("-")[-1][:-4]) > codes[0], "Expected a higher versionCode")
    require(not repo(f"git/matching-refs/tags/{tag}"), "Tag already exists or is ambiguous")
    require(not any(r["tag_name"] == tag for r in pages("releases")), "Already exists; inspect release drafts")
    require(branch_head("main") == request["main"], "Stale release revision")
    return tag, name


def verify_release(release, request, tag, name, draft):
    require(bot(release["author"]) and release["tag_name"] == tag and release["draft"] is draft
            and release["target_commitish"] == request["main"] and not release["prerelease"]
            and release["body"] == request["body"] and release["name"] == "Transit Board " + tag[1:],
            "Unexpected release or author")
    if name:
        assets = release["assets"]
        require(len(assets) == 1 and bot(assets[0]["uploader"]) and assets[0]["state"] == "uploaded"
                and assets[0]["name"] == name and assets[0]["digest"] == "sha256:" + request["digest"],
                "Unexpected APK, digest or uploader")
    else:
        require(not release["assets"], "Expected an empty draft")


def verify_latest(request, tag, name):
    release = repo("releases/latest")
    verify_release(release, request, tag, name, False)
    ref = repo(f"git/ref/tags/{tag}")["object"]
    require(ref["type"] == "commit" and ref["sha"] == request["main"], "Unexpected release tag")
    return release["html_url"]


def publish_release(request):
    data = bytearray()
    for sha in request["blobs"]:
        blob = repo(f"git/blobs/{sha}")
        require(blob["encoding"] == "base64" and 0 < blob["size"] <= CHUNK, "Invalid APK chunk")
        part = base64.b64decode(blob["content"])
        require(len(part) == blob["size"] and blob_id(part) == sha, "APK chunk mismatch")
        data.extend(part)
    tag, name = release_target(request, data)
    draft = repo("releases", "POST", tag_name=tag, target_commitish=request["main"],
                 name="Transit Board " + tag[1:], body=request["body"], draft=True, prerelease=False)
    verify_release(draft, request, tag, None, True)
    path = f"releases/{int(draft['id'])}"
    # Never forward the installation token to a supplied URL or redirect.
    conn = http.client.HTTPSConnection("uploads.github.com", timeout=90)
    try:
        conn.request("POST", f"/repos/{REPO}/{path}/assets?name={name}", body=data,
                     headers={"Authorization": "Bearer " + os.environ["GH_TOKEN"],
                              "Content-Type": "application/vnd.android.package-archive"})
        require(conn.getresponse().status == 201, "APK upload not confirmed; inspect the draft")
    finally:
        conn.close()
    verify_release(repo(path), request, tag, name, True)
    require(branch_head("main") == request["main"] and not repo(f"git/matching-refs/tags/{tag}"),
            "Main or tag changed; inspect the draft")
    repo(path, "PATCH", draft=False, make_latest="true")
    return verify_latest(request, tag, name)


def publish_direct(request):
    if request["op"] == "direct-release":
        return publish_release(request)
    if request["op"] == "direct-comment":
        check_comment_target(request)
        return comment_once(request["issue"], direct_comment_marker(request), request["body"])
    pr = direct_target(request)
    if request["op"] == "direct-commit":
        return publish_commit(request["branch"], request, request["main"])
    return publish_pr(request["branch"], request, pr)


def publish_pr(branch, request, pr):
    desired = {"title": request["title"], "body": request["body"]}
    direct = request["op"] == "direct-pr"
    require(branch_head(branch) == request["head"], "PR branch moved")
    if not pr:
        pr = repo("pulls", "POST", head=branch, base="main", draft=False, **desired)
        require(bot(pr["user"]), "Unexpected new PR author")
    number = pr["number"]
    if not direct:
        require(
            pr["body"].splitlines()[0] == desired["body"].splitlines()[0], "Preserve the existing PR issue link"
        )
    if pr["draft"]:
        require(
            request.get("ready") is True and number == request.get("pr"),
            "Draft promotion requires explicit approval",
        )
    if any(pr[k] != v for k, v in desired.items()):
        require(number == request.get("pr"), "Conflicting PR already exists")
        if not direct:
            require(issue_state(request["issue"]) == {"codex:running"}, "Cannot edit a PR in review")
        repo(f"pulls/{number}", "PATCH", **desired)
    if pr["draft"]:
        query = """mutation($id: ID!) {
          markPullRequestReadyForReview(input: {pullRequestId: $id}) {
            pullRequest { isDraft }
          }
        }"""
        response = api("graphql", "POST", {"query": query, "variables": {"id": pr["node_id"]}})
        require(not response.get("errors"), "Draft promotion failed")
    expected = dict(request, pr=number)
    actual = direct_target(expected) if direct else current_pr(request["issue"], branch, expected)
    require(
        not actual["draft"] and all(actual[k] == v for k, v in desired.items()),
        "Could not verify PR contents or review readiness",
    )
    ensure_owner_review(actual)
    return actual["html_url"]


def queue_history(issue):
    changes = []
    invalidated = False
    for item in pages(f"issues/{issue}/events"):
        if item["event"] in ("closed", "reopened", "renamed", "transferred"):
            invalidated = True
        if item["event"] in ("labeled", "unlabeled") and item["label"]["name"] in STATES:
            changes.append(item)
    return changes, invalidated


def unchanged_owner_issue(number):
    # Label changes and comments also change updated_at. Check the body edit
    # timestamp separately from title changes in the issue event history.
    query = """query($owner: String!, $name: String!, $number: Int!) {
      repository(owner: $owner, name: $name) {
        owner { id login }
        issue(number: $number) {
          author { ... on User { id login } }
          lastEditedAt
        }
      }
    }"""
    variables = {"owner": OWNER, "name": REPO.split("/")[1], "number": number}
    result = api("graphql", "POST", {"query": query, "variables": variables})
    require(not result.get("errors"), "Could not verify the original issue")
    repository = result["data"]["repository"]
    owner, issue = repository["owner"], repository["issue"]
    return bool(
        owner["id"] and owner["login"] == OWNER and issue
        and issue["author"] == owner and issue["lastEditedAt"] is None
    )


def review_requests(pr, head):
    """GitHub returns reviews in chronological order. Comments do not revoke votes."""
    latest = {}
    for review in pages(f"pulls/{pr}/reviews"):
        user = review["user"]
        if user and user["type"] == "User" and review["state"] in (
            "APPROVED", "CHANGES_REQUESTED", "DISMISSED"
        ):
            latest[user["id"]] = review
    for review in latest.values():
        if review["state"] != "CHANGES_REQUESTED" or review["commit_id"] != head:
            continue
        login = review["user"]["login"]
        if login != OWNER:
            access = repo("collaborators/" + quote(login, safe="") + "/permission")
            if access["permission"] not in ("admin", "maintain", "write"):
                continue
        yield review


def pending_changes():
    candidates = []
    for pr in pages("pulls"):
        branch = pr["head"]["ref"]
        match = re.fullmatch(r"codex/issue-([1-9][0-9]*)", branch)
        if not match or not bot(pr["user"]) or pr["draft"] or pr["base"]["ref"] != "main":
            continue
        issue = int(match[1])
        if (pr["head"]["repo"] or {}).get("full_name") != REPO or not links_issue(pr["body"], issue):
            continue
        number, head = pr["number"], pr["head"]["sha"]
        for review in review_requests(number, head):
            event = -review["id"]
            if find_comment(issue, f"<!-- issue-worker:claim issue={issue} event={event} -->"):
                continue  # Reconcile unfinished claims separately before choosing work.
            item = repo(f"issues/{issue}")
            states = STATES.intersection(label["name"] for label in item["labels"])
            if item["state"] != "open" or "pull_request" in item or states != {"codex:review"}:
                continue
            candidates.append(dict(issue=issue, pr=number, head=head, event=event,
                                   submitted_at=review["submitted_at"]))
    return sorted(candidates, key=lambda r: (r["submitted_at"], r["pr"], -r["event"]))


def review_event(issue, event, request):
    # Negative IDs keep review approvals distinct from issue label events.
    key = f"issue={issue} event={event}"
    claim = find_comment(issue, f"<!-- issue-worker:claim {key} -->")
    if claim:
        _, _, number, head = read_claim(claim["body"], issue, event)
    else:
        require(request["op"] == "claim" and "pr" in request, "Expected a review claim")
        number, head = request["pr"], request["head"]
    require(number and head and request.get("pr", number) == number, "Review PR changed")
    branch = f"codex/issue-{issue}"
    current = head if request["op"] == "claim" else branch_head(branch)
    pr = current_pr(issue, branch, dict(op="claim", pr=number, head=current))
    if current != head:
        commit = repo(f"commits/{current}")
        require(bot(commit["author"]) and bot(commit["committer"])
                and [p["sha"] for p in commit["parents"]] == [head],
                "Unexpected revision after review")
    require(bot(pr["user"]) and not pr["draft"], "Expected a ready worker PR")
    review = next((r for r in review_requests(number, head) if r["id"] == -event), None)
    require(review, "Stale or unauthorized change request")
    changes, _ = queue_history(issue)
    require(not any(c["created_at"] >= review["submitted_at"] and
                    (c["label"]["name"] in ("codex:queued", "codex:blocked", "codex:done")
                     or not bot(c["actor"])) for c in changes), "Queue changed since review")
    for op, target in (("review", issue), ("no-change", number), ("block", issue)):
        if find_comment(target, f"<!-- issue-worker:{op} {key} -->"):
            require(request["op"] == op, "Review already processed")
    return {"actor": review["user"], "created_at": review["submitted_at"]}


def queue_event(issue, event, request=None):
    if event < 0:
        return review_event(issue, event, request)
    changes, invalidated = queue_history(issue)
    latest = None
    for item in changes:
        if item["event"] == "labeled" and item["label"]["name"] == "codex:queued":
            latest = item
    require(latest and latest["id"] == event, "Stale or missing queue event")
    actor = latest["actor"]
    if bot(actor):
        require(
            changes[0]["id"] == event and not invalidated and unchanged_owner_issue(issue),
            "Automatic approval no longer valid. Ask a maintainer to requeue the issue.",
        )
        return latest
    require(actor and actor["type"] == "User", "Missing human queue approval")
    if actor["login"] != OWNER:
        access = repo("collaborators/" + quote(actor["login"], safe="") + "/permission")
        require(access["permission"] in ("admin", "maintain", "write"), "Untrusted queue actor")
    return latest


def read_claim(body, issue, event):
    """Read the public recovery record. Only called for a verified bot comment."""
    suffix = f"\n\n<!-- issue-worker:claim issue={issue} event={event} -->"
    require(body.endswith(suffix), "Unexpected claim marker")
    text = body.removesuffix(suffix)
    source = re.search(
        r"\n\n<!-- issue-worker:source id=([a-f0-9]{20}) base=([a-f0-9]{40})"
        r"(?: pr=([1-9][0-9]*) head=([a-f0-9]{40}))? -->\Z",
        text,
    )
    if source:
        identifier, base, number, head = source.groups()
    else:
        # Recover old claims in place. Never copy their original text to a new comment.
        old = re.fullmatch(
            rf"\d{{4}}-\d\d-\d\dT\d\d:\d\d:\d\dZ · 이슈 #{issue} · run ([\w.:-]+)"
            rf" · base ([a-f0-9]{{40}}) · codex/issue-{issue}"
            rf"(?:\n\nhttps://github\.com/{REPO}/pull/([1-9][0-9]*) · head ([a-f0-9]{{40}}))?",
            text,
        )
        require(old, "Cannot verify the original claim")
        run, base, number, head = old.groups()
        identifier = claim_id(issue, event, run)
    return identifier, base, int(number) if number else None, head


def claim_context(request):
    issue, event, op = request["issue"], request["event"], request["op"]
    latest = queue_event(issue, event, request)
    if op == "claim" and "pr" in request:
        require(not bot(latest["actor"]), "PR rechecks require a human requeue")
    states = issue_state(issue)
    key = f"issue={issue} event={event}"
    claim_marker = f"<!-- issue-worker:claim {key} -->"
    claim = find_comment(issue, claim_marker)
    base = request["main"]
    if claim:
        identifier, base, original_pr, original_head = read_claim(claim["body"], issue, event)
        if op == "claim":
            require(
                request["claim_id"] == identifier
                and request.get("pr") == original_pr
                and request.get("head") == original_head,
                "Conflicting claim for this event",
            )
        elif original_pr and (op not in ("note", "block") or "pr" in request):
            require(request.get("pr") == original_pr, "Preserve the requeued PR")
        if op == "no-change":
            require(original_head == request["head"], "No-change requires the original requeue head")
    else:
        require(op == "claim", "No matching bot claim")
    return latest, states, claim, base


def publish(request):
    request = prepare_request(request)
    if request["op"] in DIRECT:
        return publish_direct(request)
    issue, event, op = request["issue"], request["event"], request["op"]
    branch = f"codex/issue-{issue}"
    latest, states, claim, base = claim_context(request)
    key = f"issue={issue} event={event}"
    if op == "claim":
        source_state = "codex:review" if event < 0 else "codex:queued"
        require(
            states in ({source_state}, {source_state, "codex:running"}, {"codex:running"}),
            "Issue is not queued",
        )
        require(claim or states == {source_state}, "Another worker owns this issue")
        pr = current_pr(issue, branch, request)
        source = f"id={request['claim_id']} base={base}"
        if pr:
            require(latest["created_at"] > pr["created_at"], "Need a requeue after PR creation")
            details = f"이슈 #{issue}에 연결된 PR #{pr['number']} 재검토를 시작합니다."
            source += f" pr={pr['number']} head={request['head']}"
        else:
            require(not branch_head(branch), "Work branch already exists")
            details = f"이슈 #{issue} 작업을 시작합니다."
        if claim:
            url = claim["html_url"]
        else:
            body = f"{details}\n\n<!-- issue-worker:source {source} -->"
            url = comment_once(issue, f"<!-- issue-worker:claim {key} -->", body)
        if source_state in states:
            transition(issue, source_state, "codex:running")
        return url

    target = {"block": "codex:blocked", "review": "codex:review", "no-change": "codex:review"}.get(op)
    recovering_draft = op == "pr" and request.get("ready") is True and states == {"codex:review"}
    finishing = target and states in ({target}, {"codex:running", target})
    require(states == {"codex:running"} or finishing or recovering_draft, "Issue is not owned by this run")

    marker = f"<!-- issue-worker:{op} {key} -->"
    if op == "block" or (op == "note" and "pr" not in request):
        number, body = issue, request["body"]
    else:
        pr = current_pr(issue, branch, request)
        if op == "commit":
            return publish_commit(branch, request, base)
        if op == "pr":
            return publish_pr(branch, request, pr)
        require(pr and not pr["draft"], "Expected a ready PR")
        if op == "review":
            # Recover an interruption between creating the PR and requesting review.
            if states == {"codex:running"}:
                ensure_owner_review(pr)
            number, body = issue, f"검토 준비 완료 · {pr['html_url']} · {request['head']}"
        else:
            number, body = pr["number"], request["body"]
    if op == "note":
        digest = hashlib.sha256(body.encode()).hexdigest()[:20]
        marker = f"<!-- issue-worker:note {key} id={digest} -->"
    if states != {"codex:running"}:
        require(find_comment(number, marker), "State changed before this operation")
    url = comment_once(number, marker, body)
    if target and "codex:running" in states:
        queue_event(issue, event, request)
        if op != "block":
            require(not current_pr(issue, branch, request)["draft"], "PR returned to draft")
        transition(issue, "codex:running", target)
    return url


def owner_event(name):
    env = os.environ
    require(
        env["GITHUB_REPOSITORY"] == REPO
        and env["GITHUB_REF"] == "refs/heads/main"
        and env["GITHUB_EVENT_NAME"] == name
        and env["GITHUB_RUN_ATTEMPT"] == "1"
        and env["GITHUB_ACTOR_ID"] == env["GITHUB_REPOSITORY_OWNER_ID"]
        and env["GITHUB_TRIGGERING_ACTOR"] == OWNER,
        "Expected the original owner event on main",
    )
    return json.loads(Path(env["GITHUB_EVENT_PATH"]).read_bytes())


def queue_opened():
    """Only the issues.opened workflow may add the first queue label."""
    event = owner_event("issues")
    env = os.environ
    opened = event["issue"]
    number = opened["number"]

    def is_owner(user):
        return (
            user["type"] == "User" and user["login"] == OWNER
            and str(user["id"]) == env["GITHUB_REPOSITORY_OWNER_ID"]
        )

    require(
        event["action"] == "opened" and event["repository"]["full_name"] == REPO
        and str(event["repository"]["id"]) == env["GITHUB_REPOSITORY_ID"]
        and is_owner(event["sender"]) and is_owner(opened["user"])
        and type(number) is int and number > 0 and "pull_request" not in opened,
        "Expected a new issue opened by the repository owner",
    )
    check_token()
    require(repo("branches/main")["commit"]["sha"] == env["GITHUB_SHA"], "Stale publisher revision")
    changes, invalidated = queue_history(number)
    if changes or invalidated or not unchanged_owner_issue(number):
        return "Skipped an existing or changed issue"
    label = "codex:queued"
    require(repo(f"labels/{quote(label)}")["name"] == label, "Missing queue label")
    current = repo(f"issues/{number}")
    require(
        current["id"] == opened["id"] and current["number"] == number
        and "pull_request" not in current and is_owner(current["user"]),
        "Opened issue identity changed",
    )
    for issue in (opened, current):
        classified = any(value["name"] in STATES for value in issue["labels"])
        if issue["state"] != "open" or issue["locked"] or classified:
            return "Skipped a closed, locked or already classified issue"
    if current["title"] != opened["title"] or (current["body"] or "") != (opened["body"] or ""):
        return "Skipped a changed issue"

    # POST adds a single label without replacing unrelated labels.
    repo(f"issues/{number}/labels", "POST", labels=[label])
    changes, invalidated = queue_history(number)
    require(
        len(changes) == 1 and not invalidated and changes[0]["event"] == "labeled"
        and changes[0]["label"]["name"] == label and bot(changes[0]["actor"])
        and issue_state(number) == {label},
        "Could not verify the initial bot queue event. Inspect the issue before taking further action.",
    )
    return f"Queued issue #{number}"


def apply():
    env = os.environ
    event = owner_event("workflow_dispatch")
    request = json.loads(event["inputs"]["request"])
    check_token()
    require(
        request["main"] == env["GITHUB_SHA"] == repo("branches/main")["commit"]["sha"],
        "Stale publisher revision",
    )
    print(publish(request))


def wait_for_run(run, revision):
    end = time.monotonic() + 420
    while time.monotonic() < end:
        info = repo(f"actions/runs/{run}")
        require(
            info["head_sha"] == revision
            and info["head_branch"] == "main"
            and info["event"] == "workflow_dispatch"
            and info["actor"]["login"] == OWNER
            and info["path"] == f".github/workflows/{WORKFLOW}"
            and info["run_attempt"] == 1,
            "Unexpected publisher run",
        )
        if info["status"] == "completed":
            require(info["conclusion"] == "success", "Publication did not succeed")
            jobs = repo(f"actions/runs/{run}/jobs")["jobs"]
            require(
                len(jobs) == 1
                and jobs[0]["conclusion"] == "success"
                and any(
                    s["name"] == "Publish as hsk-worker" and s["conclusion"] == "success"
                    for s in jobs[0]["steps"]
                ),
                "Publisher was skipped",
            )
            return
        time.sleep(5)
    raise ValueError("Run still pending. Verify its outcome before taking further action.")


def dispatch(request, plan=False, apk=None):
    request = prepare_request(request)
    payload = json.dumps(request, ensure_ascii=False, separators=(",", ":"))
    require(len(payload.encode()) <= 65000, "Request too large for workflow_dispatch")
    if request["op"] == "direct-release":
        tag, name = release_target(request, apk)
        if plan:
            print("Plan only:", tag, name, len(apk), "bytes")
            return
    if plan:
        print("Plan only:", request["op"], request.get("branch") or request["issue"])
        return
    require(api("user")["login"] == OWNER, "Only the repository owner may dispatch")
    workflow = repo(f"actions/workflows/{WORKFLOW}")
    require(workflow["state"] == "active", "Publisher is not enabled")
    source = repo(f"contents/scripts/issue_worker.py?ref={request['main']}")
    require(
        base64.b64decode(source["content"]) == Path(__file__).read_bytes(),
        "Use the trusted publisher at the current main SHA",
    )
    # Check interactive targets before sending any public workflow inputs.
    if request["op"] == "direct-comment":
        check_comment_target(request)
    elif request["op"] in ("direct-commit", "direct-pr"):
        direct_target(request)
    if request["op"] in ("commit", "direct-commit"):
        # Recheck the target before even uploading unreferenced blobs.
        if request["op"] == "direct-commit":
            branch, base = request["branch"], request["main"]
        else:
            _, states, _, base = claim_context(request)
            require(states == {"codex:running"}, "Issue is no longer running")
            branch = f"codex/issue-{request['issue']}"
            current_pr(request["issue"], branch, request)
        current = check_parent(branch, request, base)
        if current and current != request["head"]:
            print(f"Already published https://github.com/{REPO}/commit/{current}")
            return
        upload(request["files"])
    if request["op"] == "direct-release":
        for part, sha in zip(chunks(apk), request["blobs"], strict=True):
            result = repo("git/blobs", "POST", encoding="base64", content=base64.b64encode(part).decode())
            require(result["sha"] == sha, "Uploaded APK chunk mismatch")
    # API 2026-03-10 returns the exact run ID. Never guess by listing recent runs.
    response = repo(
        f"actions/workflows/{WORKFLOW}/dispatches", "POST", ref="main", inputs={"request": payload}
    )
    require(response and response.get("workflow_run_id"), "Unconfirmed dispatch. Check Actions.")
    run = response["workflow_run_id"]
    print(f"https://github.com/{REPO}/actions/runs/{run}", flush=True)
    wait_for_run(run, request["main"])
    if request["op"] == "direct-release":
        print(verify_latest(request, tag, name))
        return
    if request["op"] in ("commit", "direct-commit"):
        sha = branch_head(branch)
        require(sha, "Work branch not found")
        check_commit(sha, request)
        print(f"https://github.com/{REPO}/commit/{sha}")
    elif request["op"] == "pr":
        pr = current_pr(request["issue"], f"codex/issue-{request['issue']}", request)
        require(pr and not pr["draft"], "PR not verified")
        print(pr["html_url"])
    elif request["op"] == "direct-pr":
        pr = direct_target(request)
        require(pr and all(pr[k] == request[k] for k in ("title", "body")), "Interactive PR not verified")
        print(pr["html_url"])
    elif request["op"] == "direct-comment":
        marker = direct_comment_marker(request)
        posted = find_comment(request["issue"], marker)
        require(posted and posted["body"] == request["body"].rstrip() + "\n\n" + marker, "Comment not verified")
        print(posted["html_url"])


def main():
    if sys.argv[1:] == ["--pending-changes"]:
        print(json.dumps(pending_changes()))
        return
    if sys.argv[1:] == ["--queue-opened"]:
        print(queue_opened())
        return
    if sys.argv[1:] == ["--apply"]:
        apply()
        return
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("op", choices=OPERATIONS)
    parser.add_argument("issue", nargs="?", type=int, help="queue issue or direct-comment target")
    parser.add_argument("--apk", type=Path, help="signed production APK for direct-release")
    parser.add_argument("--event", type=int, help="required for queue operations")
    parser.add_argument("--branch", help="interactive publication branch")
    parser.add_argument("--run", help="worker run ID for the original claim")
    parser.add_argument("--pr", type=int, help="existing PR number")
    parser.add_argument("--head", help="reviewed parent or PR head (full SHA)")
    parser.add_argument("--message", help="commit message")
    parser.add_argument("--title", help="PR title")
    parser.add_argument("--body-file", type=Path, help="file with approved Markdown")
    parser.add_argument("--ready", action="store_true", default=None, help="promote a verified worker draft")
    parser.add_argument("--plan", action="store_true", help="check locally without publishing")
    args = vars(parser.parse_args())
    plan = args.pop("plan")
    apk_path = args.pop("apk")
    require((args["op"] == "direct-release") == bool(apk_path), "Use --apk only with direct-release")
    body = args.pop("body_file")
    request = {k: v for k, v in args.items() if v is not None}
    if body:
        request["body"] = body.read_text(encoding="utf-8").rstrip()
    if request["op"] in ("commit", "direct-commit"):
        require(oid(request.get("head")), "Expected full parent SHA")
        request["tree"], request["files"] = staged(request["head"])
    request["main"] = repo("branches/main")["commit"]["sha"]
    if apk_path:
        require(0 < apk_path.stat().st_size <= 16 * CHUNK, "Expected APK up to 64 MiB")
        apk = apk_path.read_bytes()
        request.update(blobs=[blob_id(part) for part in chunks(apk)], digest=hashlib.sha256(apk).hexdigest())
        dispatch(request, plan, apk)
    else:
        dispatch(request, plan)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError, zipfile.BadZipFile, http.client.HTTPException) as exc:
        # Include our fixed diagnostics, never raw HTTP/event data or credentials.
        reason = str(exc) if type(exc) is ValueError else type(exc).__name__
        sys.exit(f"Publication stopped. Reconcile before retrying. {reason}")
