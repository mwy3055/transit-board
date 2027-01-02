"""Offline contract tests. The simulated GitHub rejects unexpected calls."""

import base64
import json
import os
import unittest
from pathlib import Path
from unittest.mock import patch

import issue_worker as worker

MAIN, OLD_TREE, BLOB, TREE, HEAD = (letter * 40 for letter in "abcde")
BOT = {"id": 374702460, "login": "hsk-worker[bot]", "type": "Bot"}
BOT_IDENTITY = {"name": "hsk-worker[bot]", "email": "374702460+hsk-worker[bot]@users.noreply.github.com"}
WEB_FLOW = {"id": 19864447, "login": "web-flow", "type": "User"}
OWNER = {"id": 42, "login": "mwy3055", "type": "User"}
ISSUE = {"issue": 7, "event": 80, "main": MAIN}
CLAIM = dict(ISSUE, op="claim", run="abc.12")
RUN = "00000000-0000-4000-8000-000000000001"
FILE = {"path": "app/a.kt", "sha": BLOB, "mode": "100644"}
COMMIT = dict(ISSUE, op="commit", message="Implement #7", head=MAIN, files=[FILE], tree=TREE)
PR = dict(ISSUE, op="pr", head=HEAD, title="변경 사항", body="Closes #7\n\n## 문제\n내용")
REVIEW = dict(ISSUE, op="review", head=HEAD, pr=11)
TOPIC = "codex/interactive-testing"
DIRECT_COMMIT = dict(
    op="direct-commit", main=MAIN, branch=TOPIC, message=COMMIT["message"], head=MAIN, files=[FILE], tree=TREE
)
DIRECT_PR = dict(op="direct-pr", main=MAIN, branch=TOPIC, head=HEAD, title="변경 사항", body="검토 요청")
DIRECT_COMMENT = dict(op="direct-comment", main=MAIN, issue=7, body="검증을 완료했습니다.")


class PublisherTests(unittest.TestCase):
    def setUp(self):
        self.branch = "codex/issue-7"
        self.comments = {7: [], 11: []}
        self.events = [
            {
                "id": 80,
                "event": "labeled",
                "label": {"name": "codex:queued"},
                "created_at": "2026-02-10T00:00:00Z",
                "actor": OWNER,
            }
        ]
        self.labels = {"codex:queued", "priority:high"}
        self.issue = {"number": 7, "state": "open", "locked": False}
        self.last_edit = None
        self.pr = None
        self.reviews = []
        self.head = None
        self.created_commit = {"sha": HEAD}
        self.commit = {
            "sha": HEAD,
            "author": BOT,
            "committer": BOT,
            "parents": [{"sha": MAIN}],
            "commit": {
                "tree": {"sha": TREE},
                "message": COMMIT["message"],
                "verification": {"verified": False, "reason": "unsigned"},
            },
        }
        self.old_files = []
        self.changes = []
        self.mock_api = self.enterContext(patch.object(worker, "api", side_effect=self.api))

    def api(self, path, method="GET", data=None):
        if path == "graphql" and method == "POST":
            if data["query"].startswith("query"):
                self.assertEqual(data["variables"], {"owner": "mwy3055", "name": "transit-board", "number": 7})
                self.assertIn("lastEditedAt", data["query"])
                issue = {"author": self.issue.get("user"), "lastEditedAt": self.last_edit}
                return {"data": {"repository": {"owner": OWNER, "issue": issue}}}
            self.assertEqual(data["variables"]["id"], "PR_11")
            self.pr["draft"] = False
            return {}
        self.assertTrue(path.startswith("repos/mwy3055/transit-board/"))
        path = path.removeprefix("repos/mwy3055/transit-board/")
        if method != "GET":
            self.changes.append((method, path))
        if path == "pulls?per_page=100&page=1":
            return [self.pr]
        if path == "collaborators/reader/permission":
            return {"permission": "read"}
        if path == "branches/main":
            return {"commit": {"sha": MAIN}}
        if path.startswith("issues/7/events?per_page=100&page="):
            start = (int(path.split("=")[-1]) - 1) * 100
            return self.events[start:start + 100]
        if path == "issues/7":
            return dict(self.issue, labels=[{"name": label} for label in self.labels])
        if path == "issues/11":
            return {"number": 11, "locked": False, "pull_request": {}}
        if path == "pulls/11" and method == "GET":
            return self.pr
        if path.startswith("labels/"):
            return {"name": path[7:].replace("%3A", ":")}
        if path == "issues/7/labels" and method == "POST":
            if "codex:queued" in data["labels"]:
                self.assertEqual(data, {"labels": ["codex:queued"]})
                self.events.append(dict(self.initial_event, actor=self.label_actor))
            self.labels.update(data["labels"])
            return
        if path.startswith("issues/7/labels/") and method == "DELETE":
            self.assertGreater(len(self.labels & worker.STATES), 1)
            self.labels.remove(path.split("/")[-1].replace("%3A", ":"))
            return
        for number in (7, 11):
            if path == f"issues/{number}/comments?per_page=100&page=1":
                return self.comments[number]
            if path == f"issues/{number}/comments" and method == "POST":
                key = number * 100 + len(self.comments[number])
                comment = dict(data, id=key, user=BOT, html_url=f"comment/{key}")
                self.comments[number].append(comment)
                return comment
        if path.startswith("issues/comments/"):
            key = int(path.split("/")[-1])
            return self.comments[key // 100][key % 100]
        if path == f"git/matching-refs/heads/{self.branch}":
            return [{"ref": "refs/heads/" + self.branch, "object": {"sha": self.head}}] if self.head else []
        if path == f"git/commits/{MAIN}":
            return {"tree": {"sha": OLD_TREE}}
        if path == f"git/trees/{OLD_TREE}?recursive=1":
            return {"tree": self.old_files, "truncated": False}
        if path == "git/trees" and method == "POST":
            self.assertEqual(data, {"base_tree": OLD_TREE, "tree": [dict(FILE, type="blob")]})
            return {"sha": TREE}
        if path == "git/commits" and method == "POST":
            self.assertEqual(
                data,
                {
                    "tree": TREE,
                    "parents": [MAIN],
                    "message": COMMIT["message"],
                    "author": BOT_IDENTITY,
                    "committer": BOT_IDENTITY,
                },
            )
            return self.created_commit
        if path == f"commits/{HEAD}":
            return self.commit
        if path == "git/refs" and method == "POST":
            self.assertIsNone(self.head)
            self.assertEqual(data, {"sha": HEAD, "ref": "refs/heads/" + self.branch})
            self.head = HEAD
            return
        if path == f"git/refs/heads/{self.branch}" and method == "PATCH":
            self.assertEqual(data, {"sha": HEAD, "force": False})
            self.head = HEAD
            if self.pr:
                self.pr["head"]["sha"] = HEAD
            return
        if path == "pulls?state=open&head=mwy3055%3Acodex%2Fissue-7":
            return [self.pr] if self.pr else []
        if path == "pulls?state=all&head=mwy3055%3A" + self.branch.replace("/", "%2F"):
            return [self.pr] if self.pr else []
        if path == "pulls" and method == "POST":
            self.assertIsNone(self.pr)
            self.assertEqual((data["head"], data["base"], data["draft"]), (self.branch, "main", False))
            self.existing_pr(BOT, self.head)
            self.pr.update(title=data["title"], body=data["body"])
            return self.pr
        if path == "pulls/11" and method == "PATCH":
            self.assertEqual(set(data), {"title", "body"})
            self.pr.update(data)
            return self.pr
        if path == "pulls/11/reviews?per_page=100&page=1" and method == "GET":
            return self.reviews[:100]
        if path == "pulls/11/reviews?per_page=100&page=2" and method == "GET":
            return self.reviews[100:]
        if path == "pulls/11/requested_reviewers" and method == "POST":
            self.assertEqual(data, {"reviewers": ["mwy3055"]})
            self.assertEqual(self.pr["user"], BOT)
            self.assertFalse(self.pr["draft"])
            self.pr["requested_reviewers"].append(OWNER)
            return self.pr
        self.fail(f"Unexpected API call {method} {path}")

    def requested(self):
        self.existing_pr(BOT)
        self.labels = {"codex:review", "priority:low"}
        self.reviews = [dict(user=OWNER, commit_id=MAIN, state="CHANGES_REQUESTED",
                             id=97, submitted_at="2026-02-11T00:00:00Z")]
        return dict(CLAIM, event=-97, pr=11, head=MAIN)

    def test_review_claim_and_no_change_are_not_repeated(self):
        claim = self.requested()
        self.reviews = [{"user": None}] * 100 + self.reviews + [dict(user=OWNER, state="COMMENTED")]
        self.assertEqual(worker.pending_changes()[0]["event"], -97)
        worker.publish(claim)
        self.assertEqual(self.labels, {"codex:running", "priority:low"})
        worker.publish(dict(REVIEW, op="no-change", head=MAIN, event=-97, body="확인 완료"))
        self.assertEqual(self.labels, {"codex:review", "priority:low"})
        self.assertEqual(worker.pending_changes(), [])
        with self.assertRaises(ValueError):
            worker.publish(claim)

    def test_review_commit_and_handoff(self):
        worker.publish(self.requested())
        worker.publish(dict(COMMIT, pr=11, event=-97))
        worker.publish(dict(REVIEW, event=-97))
        self.assertEqual(self.labels, {"codex:review", "priority:low"})
        self.assertEqual(self.pr["requested_reviewers"], [OWNER])
        self.assertEqual(worker.pending_changes(), [])

    def test_revoked_stale_or_untrusted_review(self):
        for change in (dict(state="APPROVED"), dict(state="DISMISSED"), dict(commit_id=HEAD),
                       dict(user=BOT), dict(user=dict(OWNER, login="reader"))):
            claim = self.requested()
            self.reviews.append(dict(self.reviews[0], **change))
            if "user" in change:
                self.reviews.pop(0)
            self.assertEqual(worker.pending_changes(), [])
            with self.assertRaises(ValueError):
                worker.publish(claim)
            self.assertFalse(self.changes)

    def test_review_refuses_wrong_target_or_state(self):
        claim = self.requested()
        for field, value in (("draft", True), ("user", OWNER), ("body", "Closes #8")):
            self.existing_pr(BOT)
            self.pr[field] = value
            self.assertEqual(worker.pending_changes(), [])
            with self.assertRaises(ValueError):
                worker.publish(claim)
        self.existing_pr(BOT)
        self.labels = {"codex:blocked"}
        with self.assertRaises(ValueError):
            worker.publish(claim)
        self.assertFalse(self.changes)

    def existing_pr(self, author=OWNER, sha=MAIN):
        self.head = sha
        self.pr = {
            "number": 11,
            "node_id": "PR_11",
            "title": "Old",
            "body": "관련 이슈 #7 · 기존 작업",
            "user": author,
            "state": "open",
            "requested_reviewers": [],
            "draft": False,
            "created_at": "2026-02-01T00:00:00Z",
            "head": {"repo": {"full_name": worker.REPO}, "sha": sha, "ref": self.branch},
            "base": {"ref": "main"},
            "html_url": "https://github.com/mwy3055/transit-board/pull/11",
        }

    def new_owner_issue(self):
        self.initial_event = self.events.pop()
        self.label_actor = BOT
        self.labels.remove("codex:queued")
        self.issue.update(id=1234, user=OWNER, title="새 이슈", body="요청 사항")
        self.opened = {
            "repository": {"id": 123, "full_name": worker.REPO},
            "issue": dict(self.issue, labels=[{"name": "priority:high"}]),
            "action": "opened",
            "sender": OWNER,
        }
        self.enterContext(patch.dict(
            os.environ, GITHUB_REPOSITORY=worker.REPO, GITHUB_REPOSITORY_ID="123",
            GITHUB_REF="refs/heads/main", GITHUB_EVENT_NAME="issues", GITHUB_RUN_ATTEMPT="1",
            GITHUB_ACTOR_ID="42", GITHUB_REPOSITORY_OWNER_ID="42", GITHUB_TRIGGERING_ACTOR="mwy3055",
            GITHUB_SHA=MAIN, GITHUB_EVENT_PATH="event",
        ))
        self.enterContext(patch.object(Path, "read_bytes", side_effect=lambda: json.dumps(self.opened).encode()))
        self.token = self.enterContext(patch.object(worker, "check_token"))

    def test_owner_opening_queues_once_and_allows_normal_worker_lifecycle(self):
        self.new_owner_issue()
        with patch("sys.argv", ["issue_worker.py", "--queue-opened"]), patch("builtins.print") as log:
            worker.main()
        log.assert_called_once_with("Queued issue #7")
        self.token.assert_called_once()
        worker.queue_opened()
        self.assertEqual(self.changes, [("POST", "issues/7/labels")])
        self.assertEqual(self.labels, {"codex:queued", "priority:high"})
        worker.publish(CLAIM)
        self.events.extend([
            dict(self.initial_event, id=81, actor=BOT, label={"name": "codex:running"}),
            dict(self.initial_event, id=82, actor=BOT, event="unlabeled"),
        ])
        worker.publish(COMMIT)
        worker.publish(PR)
        worker.publish(REVIEW)
        self.assertEqual(self.labels, {"codex:review", "priority:high"})

    def test_opening_requires_original_owner_issue_event_and_main(self):
        self.new_owner_issue()
        for change in (
            {"GITHUB_REF": "refs/heads/topic"}, {"GITHUB_ACTOR_ID": "7"},
            {"GITHUB_TRIGGERING_ACTOR": "another"}, {"GITHUB_EVENT_NAME": "workflow_dispatch"},
            {"GITHUB_RUN_ATTEMPT": "2"}, {"GITHUB_REPOSITORY_ID": "999"},
            {"GITHUB_REPOSITORY": "other/transit-board"},
        ):
            with self.subTest(change=change), patch.dict(os.environ, change), self.assertRaises(ValueError):
                worker.queue_opened()
        for change in (
            {"action": "reopened"}, {"action": "edited"}, {"sender": dict(OWNER, id=1)},
            {"issue": dict(self.opened["issue"], user=dict(OWNER, id=1))},
            {"issue": dict(self.opened["issue"], user=dict(OWNER, type="Bot"))},
            {"issue": dict(self.opened["issue"], pull_request={})},
        ):
            with self.subTest(change=change), patch.dict(self.opened, change), self.assertRaises(ValueError):
                worker.queue_opened()
        self.token.assert_not_called()
        with patch.dict(os.environ, GITHUB_SHA=HEAD), self.assertRaisesRegex(ValueError, "Stale"):
            worker.queue_opened()
        self.token.side_effect = ValueError("Wrong app")
        with self.assertRaisesRegex(ValueError, "Wrong app"):
            worker.queue_opened()
        self.assertEqual(self.changes, [])

    def test_never_replace_explicit_state_or_restore_removed_labels(self):
        self.new_owner_issue()
        for label in worker.STATES:
            with self.subTest(label=label), patch.object(self, "labels", {label}):
                worker.queue_opened()
            removed = dict(self.initial_event, event="unlabeled", label={"name": label})
            with patch.object(self, "events", [{"event": "assigned"}] * 100 + [removed]):
                worker.queue_opened()
        self.assertEqual(self.changes, [])

    def test_skips_locked_closed_edited_or_replaced_issue(self):
        self.new_owner_issue()
        for change in ({"locked": True}, {"state": "closed"}, {"body": "changed"}, {"title": "changed"}):
            with self.subTest(change=change), patch.dict(self.issue, change):
                worker.queue_opened()
        with patch.dict(self.issue, id=999), self.assertRaises(ValueError):
            worker.queue_opened()
        self.last_edit = "2026-02-10T01:00:00Z"
        worker.queue_opened()
        self.assertEqual(self.changes, [])

    def test_rechecks_bot_identity_after_label_and_before_claim(self):
        self.new_owner_issue()
        self.label_actor = dict(BOT, id=1)
        with self.assertRaisesRegex(ValueError, "initial bot"):
            worker.queue_opened()
        with self.assertRaisesRegex(ValueError, "human queue"):
            worker.publish(CLAIM)
        self.assertEqual(self.changes, [("POST", "issues/7/labels")])

    def test_approval_checks_fail_closed_on_partial_graphql_errors(self):
        self.new_owner_issue()
        with patch.object(worker, "api", return_value={"errors": [{"message": "unavailable"}]}):
            with self.assertRaisesRegex(ValueError, "original issue"):
                worker.unchanged_owner_issue(7)
        self.assertEqual(self.changes, [])

    def test_edit_after_claim_stops_auto_approved_work_before_commit(self):
        self.new_owner_issue()
        self.opened["issue"]["body"] = None
        self.issue["body"] = ""
        worker.queue_opened()
        worker.publish(CLAIM)
        before = list(self.changes)
        self.last_edit = "2026-02-10T01:00:00Z"
        with self.assertRaisesRegex(ValueError, "Automatic approval"):
            worker.publish(COMMIT)
        self.assertEqual(self.changes, before)
        self.assertIsNone(self.head)

    def test_bot_approval_only_covers_the_unchanged_first_owner_request(self):
        self.new_owner_issue()
        worker.queue_opened()
        queued = self.events[0]
        for event in ("closed", "reopened", "transferred", "renamed"):
            with patch.object(self, "events", [queued, {"event": event}]), self.assertRaises(ValueError):
                worker.publish(CLAIM)
        with patch.dict(self.issue, user=dict(OWNER, id=2)), self.assertRaises(ValueError):
            worker.publish(CLAIM)
        with self.assertRaisesRegex(ValueError, "human requeue"):
            worker.publish(dict(CLAIM, pr=11, head=HEAD))
        with patch.object(self, "events", [dict(queued, id=79), queued]), self.assertRaises(ValueError):
            worker.publish(CLAIM)
        self.last_edit = "2026-02-10T01:00:00Z"
        with self.assertRaisesRegex(ValueError, "Automatic approval"):
            worker.publish(CLAIM)
        self.assertEqual(self.changes, [("POST", "issues/7/labels")])
        self.events.append(dict(queued, actor=OWNER, id=81))
        worker.publish(dict(CLAIM, event=81))
        self.assertIn("codex:running", self.labels)

    def test_interactive_commit_pr_and_update_use_bot_and_preserve_queue(self):
        self.branch = TOPIC
        for operation in (DIRECT_COMMIT, DIRECT_PR, dict(DIRECT_PR, pr=11, body="검증 완료")):
            result = worker.publish(operation)
            before = list(self.changes)
            self.assertEqual(worker.publish(operation), result)
            self.assertEqual(self.changes, before)
        self.assertEqual(self.head, HEAD)
        self.assertEqual(self.pr["user"], BOT)
        self.assertEqual(self.pr["requested_reviewers"], [OWNER])
        self.assertEqual(self.pr["body"], "검증 완료")
        self.assertEqual(self.labels, {"codex:queued", "priority:high"})
        self.assertFalse(any(path.startswith("issues/") for _, path in self.changes))

    def test_interactive_followup_on_owner_pr_preserves_original_authorship(self):
        self.branch = "codex/old-pr"
        self.existing_pr(OWNER)
        followup = dict(DIRECT_COMMIT, branch=self.branch, pr=11)
        self.assertEqual(worker.publish(followup), HEAD)
        self.assertEqual(self.pr["user"], OWNER)
        with self.assertRaisesRegex(ValueError, "ready bot PR"):
            worker.publish(dict(DIRECT_PR, branch=self.branch, pr=11))
        self.assertNotIn(("PATCH", "pulls/11"), self.changes)

    def test_interactive_rejects_personal_commit_identity_and_moved_heads(self):
        self.branch = TOPIC
        self.commit["committer"] = OWNER
        with self.assertRaisesRegex(ValueError, "committer identity"):
            worker.publish(DIRECT_COMMIT)
        self.assertIsNone(self.head)
        self.head = HEAD
        with self.assertRaisesRegex(ValueError, "branch owner"):
            worker.publish(DIRECT_PR)
        with self.assertRaisesRegex(ValueError, "head changed"):
            worker.publish(dict(DIRECT_PR, head=MAIN))
        self.assertNotIn(("POST", "pulls"), self.changes)

    def test_interactive_cannot_write_to_queue_or_unverified_branches(self):
        for request in (
            dict(DIRECT_COMMIT, branch="main"),
            dict(DIRECT_COMMIT, branch="codex/issue-7", pr=11),
            dict(DIRECT_PR, branch="codex/issue-7", pr=11),
            dict(DIRECT_PR, branch="codex/other"),
            dict(DIRECT_PR, event=1),
            dict(DIRECT_COMMENT, event=1),
            dict(DIRECT_COMMENT, body="실행 " + RUN),
            dict(DIRECT_COMMENT, body="내용\n\n<!-- issue-worker:claim issue=7 event=80 -->"),
            dict(DIRECT_COMMENT, body=worker.direct_comment_marker(DIRECT_COMMENT)),
            dict(DIRECT_COMMENT, issue=0),
            dict(DIRECT_COMMIT, files=[FILE | {"path": ".github/workflows/bad.yml"}]),
            dict(COMMIT, branch=TOPIC),
            dict(CLAIM, event=None),
        ):
            with self.subTest(op=request["op"]), self.assertRaises(ValueError):
                worker.publish(request)
        self.mock_api.assert_not_called()
        self.branch = TOPIC
        self.existing_pr(BOT)
        with self.assertRaisesRegex(ValueError, "Specify"):
            worker.publish(DIRECT_COMMIT)
        self.pr["head"]["repo"] = {"full_name": "fork/repo"}
        with self.assertRaisesRegex(ValueError, "Unexpected"):
            worker.publish(dict(DIRECT_COMMIT, pr=11))
        self.assertEqual(self.changes, [])

    def test_interactive_comments_verify_author_and_pr_head_and_are_idempotent(self):
        self.existing_pr(BOT, HEAD)
        self.comments[7].append({"user": OWNER, "body": worker.direct_comment_marker(DIRECT_COMMENT)})
        for request in (DIRECT_COMMENT, dict(DIRECT_COMMENT, issue=11, head=HEAD)):
            link = worker.publish(request)
            self.assertEqual(worker.publish(request), link)
            self.assertEqual(self.comments[request["issue"]][-1]["user"], BOT)
        for request in (
            dict(DIRECT_COMMENT, issue=11),
            dict(DIRECT_COMMENT, issue=11, head=MAIN),
            dict(DIRECT_COMMENT, head=HEAD),
        ):
            with self.assertRaises(ValueError):
                worker.publish(request)
        self.assertEqual(self.changes, [("POST", "issues/7/comments"), ("POST", "issues/11/comments")])

    def test_new_work_and_retries(self):
        for request in (CLAIM, COMMIT, PR, REVIEW):
            result = worker.publish(request)
            before = list(self.changes)
            self.assertEqual(worker.publish(request), result)
            self.assertEqual(self.changes, before)
        self.assertEqual(self.head, HEAD)
        self.assertEqual(self.pr["user"], BOT)
        self.assertEqual(self.pr["requested_reviewers"], [OWNER])
        self.assertEqual(self.changes.count(("POST", "pulls/11/requested_reviewers")), 1)
        self.assertEqual(self.labels, {"priority:high", "codex:review"})
        self.assertEqual(len(self.comments[7]), 2)

    def test_recheck_preserves_existing_pr_and_promotes_only_on_request(self):
        self.existing_pr()
        worker.publish(dict(CLAIM, pr=11, head=MAIN))
        worker.publish(dict(COMMIT, pr=11))
        self.pr["draft"] = True
        update = dict(PR, pr=11, body=self.pr["body"] + "\n\n변경 사항")
        with self.assertRaisesRegex(ValueError, "Preserve"):
            worker.publish(dict(PR, pr=11))
        with self.assertRaisesRegex(ValueError, "explicit"):
            worker.publish(update)
        self.assertEqual(self.pr["title"], "Old")
        worker.publish(dict(update, ready=True))
        self.assertEqual(self.pr["user"], OWNER)
        self.assertEqual(self.pr["requested_reviewers"], [])
        self.assertFalse(self.pr["draft"])
        self.assertEqual(self.pr["head"]["sha"], HEAD)
        self.assertNotIn(("POST", "pulls"), self.changes)

    def test_no_change_recheck_is_idempotent_and_ignores_spoofed_marker(self):
        self.existing_pr()
        worker.publish(dict(CLAIM, pr=11, head=MAIN))
        marker = "<!-- issue-worker:no-change issue=7 event=80 -->"
        self.comments[11].append({"user": OWNER, "body": marker})
        check = dict(REVIEW, op="no-change", head=MAIN, body="검토 완료")
        for _ in range(2):
            worker.publish(check)
        self.assertEqual([c["user"] for c in self.comments[11]], [OWNER, BOT])
        self.assertTrue(self.comments[11][1]["body"].endswith(marker))
        self.assertEqual(self.labels, {"priority:high", "codex:review"})

    def test_review_stage_only_allows_explicit_draft_recovery(self):
        self.existing_pr(BOT)
        worker.publish(dict(CLAIM, pr=11, head=MAIN))
        self.labels = {"codex:review"}
        self.pr["draft"] = True
        ready = dict(PR, head=MAIN, pr=11, ready=True, title="Old", body=self.pr["body"])
        with self.assertRaisesRegex(ValueError, "Cannot edit"):
            worker.publish(dict(ready, title="Changed"))
        worker.publish(ready)
        self.assertFalse(self.pr["draft"])
        self.assertEqual(self.pr["requested_reviewers"], [OWNER])
        self.assertNotIn(("PATCH", "pulls/11"), self.changes)

    def test_recovery_requests_only_owner_without_replacing_other_reviewers(self):
        self.existing_pr(BOT, HEAD)
        worker.publish(dict(CLAIM, pr=11, head=HEAD))
        other = {"login": "other"}
        self.pr["requested_reviewers"] = [other]
        self.reviews = [
            {"user": OWNER, "commit_id": MAIN, "state": "APPROVED"},
            {"user": OWNER, "commit_id": HEAD, "state": "DISMISSED"},
            {"user": other, "commit_id": HEAD, "state": "APPROVED"},
        ]
        worker.publish(dict(REVIEW, reviewers=["other"]))
        self.assertEqual(self.pr["requested_reviewers"], [other, OWNER])
        self.assertIn("codex:review", self.labels)

    def test_already_reviewed_head_does_not_notify_owner_again(self):
        self.existing_pr(BOT, HEAD)
        worker.publish(dict(CLAIM, pr=11, head=HEAD))
        self.reviews = [{"user": None}] * 100
        for state in ("CHANGES_REQUESTED", "APPROVED"):
            self.reviews[100:] = [{"user": OWNER, "commit_id": HEAD, "state": state}]
            worker.publish(dict(PR, pr=11, body=self.pr["body"]))
        worker.publish(REVIEW)
        self.assertNotIn(("POST", "pulls/11/requested_reviewers"), self.changes)
        self.assertIn("codex:review", self.labels)

    def test_review_request_must_still_match_ready_head(self):
        self.existing_pr(BOT, HEAD)
        for change in ({"head": {"sha": MAIN}}, {"draft": True}, {"state": "closed"}, {"number": 12}):
            response = self.pr | {"requested_reviewers": [OWNER]} | change
            with (
                self.subTest(change=change),
                patch.object(worker, "repo", return_value=response),
                patch.object(worker, "pages", return_value=[]),
                self.assertRaisesRegex(ValueError, "review request"),
            ):
                worker.ensure_owner_review(self.pr)

    def test_unconfirmed_request_stops_before_handoff_and_reuses_existing_pr(self):
        worker.publish(CLAIM)
        worker.publish(COMMIT)

        def unconfirmed(path, method="GET", data=None):
            if path.endswith("/requested_reviewers"):
                return self.pr
            return self.api(path, method, data)

        with patch.object(worker, "api", side_effect=unconfirmed):
            for request in (PR, REVIEW):
                with self.assertRaisesRegex(ValueError, "owner review request"):
                    worker.publish(request)
                self.assertIn("codex:running", self.labels)
                self.assertEqual(len(self.comments[7]), 1)
        worker.publish(PR)
        worker.publish(REVIEW)
        self.assertEqual(self.changes.count(("POST", "pulls")), 1)
        self.assertEqual(self.pr["requested_reviewers"], [OWNER])

    def test_recover_partial_claim_checkpoint_and_blocker(self):
        worker.publish(CLAIM)
        self.labels.add("codex:queued")
        worker.publish(dict(CLAIM, main=TREE))
        self.assertIn(f"base={MAIN}", self.comments[7][0]["body"])
        note = dict(ISSUE, op="note", body="checkpoint")
        worker.publish(note)
        worker.publish(note)
        worker.publish(dict(ISSUE, op="block", body="required check failed"))
        self.assertEqual(len(self.comments[7]), 3)
        self.assertEqual(self.labels, {"priority:high", "codex:blocked"})

    def test_claim_is_concise_and_distinguishes_different_runs_without_exposing_ids(self):
        claim = dict(CLAIM, run=RUN)
        worker.publish(claim)
        body = self.comments[7][0]["body"]
        self.assertEqual(body.split("\n\n")[0], "이슈 #7 작업을 시작합니다.")
        self.assertNotIn(RUN, body)
        self.assertNotIn("codex/issue-", body)
        self.assertNotIn("UTC", body)
        self.assertEqual(worker.read_claim(body, 7, 80)[1:], (MAIN, None, None))
        before = list(self.changes)
        worker.publish(claim)
        with self.assertRaisesRegex(ValueError, "Conflicting claim"):
            worker.publish(CLAIM)
        self.assertEqual(before, self.changes)

    def test_legacy_recheck_claim_recovers_without_reposting_private_details(self):
        self.existing_pr(BOT, HEAD)
        old = (
            f"2026-02-10T10:30:00Z · 이슈 #7 · run {RUN} · base {MAIN} · codex/issue-7\n\n"
            f"{self.pr['html_url']} · head {HEAD}\n\n<!-- issue-worker:claim issue=7 event=80 -->"
        )
        self.comments[7].append({"user": BOT, "body": old, "html_url": "old-link"})
        claim = dict(CLAIM, run=RUN, pr=11, head=HEAD, main=TREE)
        self.assertEqual(worker.publish(claim), "old-link")
        self.assertEqual(self.comments[7][0]["body"], old)
        self.assertEqual(len(self.comments[7]), 1)
        self.assertEqual(worker.claim_context(REVIEW)[3], MAIN)
        with self.assertRaisesRegex(ValueError, "Preserve"):
            worker.publish(dict(REVIEW, pr=12))
        with self.assertRaisesRegex(ValueError, "original requeue head"):
            worker.publish(dict(REVIEW, op="no-change", head=MAIN, body="OK"))
        worker.publish(dict(REVIEW, op="no-change", body="검토 완료"))
        self.assertNotIn(RUN, self.comments[11][0]["body"])
        self.assertIn("codex:review", self.labels)

    def test_malformed_recovery_record_cannot_change_original_head(self):
        self.existing_pr(BOT, HEAD)
        worker.publish(dict(CLAIM, pr=11, head=HEAD))
        comment = self.comments[7][0]
        self.assertIn("PR #11", comment["body"])
        self.assertNotIn(CLAIM["run"], comment["body"])
        self.assertEqual(worker.read_claim(comment["body"], 7, 80)[1:], (MAIN, 11, HEAD))
        comment["body"] = comment["body"].replace("head=" + HEAD, "head=invalid")
        before = list(self.changes)
        with self.assertRaisesRegex(ValueError, "original claim"):
            worker.publish(REVIEW)
        self.assertEqual(before, self.changes)

    def test_private_text_stops_before_any_writes_without_echoing_input(self):
        for text in (
            "실행 " + RUN, RUN + "입니다", "실행 ID: 1234", "<!-- " + RUN + " -->",
            "/workspace/local", r"C:\Users\test",
            "-XX:ReservedCodeCacheSize=512m", "GH_TOKEN=fake", "Authorization: Bearer test",
            "Traceback (most recent call last)", "미게시 트리 " + TREE,
        ):
            for request in (
                dict(ISSUE, op="note", body=text),
                dict(ISSUE, op="block", body=text),
                dict(REVIEW, op="no-change", body=text),
                dict(PR, title=text),
                dict(PR, body="Closes #7\n\n" + text),
                dict(COMMIT, message=text),
            ):
                with self.subTest(op=request["op"], text=text), self.assertRaisesRegex(ValueError, "public") as err:
                    worker.publish(request)
                self.assertNotIn(text, str(err.exception))
        self.mock_api.assert_not_called()

    def test_public_commit_references_and_reviewed_screenshots_are_allowed(self):
        body = (
            f"Closes #7\n\n{MAIN} → {HEAD}\n"
            f"![Before](https://raw.githubusercontent.com/{worker.REPO}/{BLOB}/docs/screenshots/before.png)\n"
            f"![After](https://github.com/user-attachments/assets/{RUN})"
        )
        self.assertEqual(worker.prepare_request(dict(PR, body=body))["body"], body)

    def test_reject_invalid_or_stale_requests_before_mutation(self):
        for request in (
            dict(CLAIM, issue=-1),
            dict(CLAIM, event=1),
            dict(CLAIM, op="merge"),
            dict(COMMIT, head="main"),
            dict(PR, body="Closes #8"),
            REVIEW,
            COMMIT,
        ):
            with self.subTest(op=request["op"]), self.assertRaises(ValueError):
                worker.publish(request)
        self.events[0]["actor"] = BOT
        with self.assertRaises(ValueError):
            worker.publish(CLAIM)
        self.assertEqual(self.changes, [])

    def test_other_branch_fork_stale_head_or_unlinked_pr(self):
        for key in ("branch", "repo", "sha", "body"):
            self.existing_pr()
            if key == "body":
                self.pr["body"] = "Closes #17"
            else:
                self.pr["head"][{"branch": "ref"}.get(key, key)] = {
                    "branch": "main",
                    "repo": {"full_name": "fork/repo"},
                    "sha": HEAD,
                }[key]
            with self.subTest(case=key), self.assertRaises(ValueError):
                worker.publish(dict(CLAIM, head=MAIN, pr=11))
        self.assertEqual(self.changes, [])

    def test_reject_unsafe_trees(self):
        worker.publish(CLAIM)
        for path in ("../x", ".github/workflows/prod.yml", "a/.git/file", "/tmp/x", "a\\b", ".gitmodules"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                worker.publish(dict(COMMIT, files=[dict(FILE, path=path)]))
        for change in ({"mode": "120000"}, {"sha": None}, {"content": "x"}):
            with self.assertRaises(ValueError):
                worker.publish(dict(COMMIT, files=[FILE | change]))
        self.old_files = [{"path": FILE["path"], "mode": "040000"}]
        with self.assertRaisesRegex(ValueError, "directories"):
            worker.publish(COMMIT)
        self.assertNotIn(("POST", "git/trees"), self.changes)

    def test_commit_identity_is_fixed_even_if_the_dispatch_supplies_other_names(self):
        worker.publish(CLAIM)
        forged = {"name": "Other", "email": "other@example.invalid"}
        self.assertEqual(worker.publish(dict(COMMIT, author=forged, committer=forged)), HEAD)
        self.assertEqual(self.head, HEAD)

    def test_wrong_commit_author_never_updates_ref(self):
        worker.publish(CLAIM)
        self.commit["author"] = OWNER
        with self.assertRaisesRegex(ValueError, "author identity"):
            worker.publish(COMMIT)
        self.assertIsNone(self.head)

    def test_signed_web_flow_committer_cannot_update_existing_pr_or_pass_recovery(self):
        self.existing_pr()
        worker.publish(dict(CLAIM, pr=11, head=MAIN))
        self.commit["committer"] = WEB_FLOW
        self.commit["commit"]["verification"] = {"verified": True, "reason": "valid"}
        with self.assertRaisesRegex(ValueError, f"{HEAD} failed committer identity"):
            worker.publish(dict(COMMIT, pr=11))
        self.assertEqual(self.head, MAIN)
        self.assertNotIn(("PATCH", "git/refs/heads/codex/issue-7"), self.changes)
        self.head = self.pr["head"]["sha"] = HEAD
        before = list(self.changes)
        with self.assertRaisesRegex(ValueError, "committer identity"):
            worker.publish(dict(COMMIT, pr=11))
        self.assertEqual(self.changes, before)

    def test_commit_errors_identify_the_sha_and_field_without_echoing_the_response(self):
        worker.publish(CLAIM)
        original = self.commit
        data = original["commit"]
        for field, change in (
            ("SHA", {"sha": BLOB}),
            ("parent", {"parents": [{"sha": BLOB}]}),
            ("parent", {"parents": [{"sha": MAIN}, {"sha": BLOB}]}),
            ("metadata", {"commit": None}),
            ("tree", {"commit": data | {"tree": {"sha": OLD_TREE}}}),
            ("message", {"commit": data | {"message": "do not echo this"}}),
            ("author identity", {"author": None}),
            ("author identity", {"author": BOT | {"id": OWNER["id"]}}),
            ("committer identity", {"committer": None}),
            ("committer identity", {"committer": BOT | {"login": "other[bot]"}}),
            ("committer identity", {"committer": BOT | {"type": "User"}}),
        ):
            with self.subTest(field=field):
                self.commit = original | change
                with self.assertRaises(ValueError) as error:
                    worker.publish(COMMIT)
                self.assertEqual(str(error.exception), f"Commit {HEAD} failed {field} verification")
                self.assertIsNone(self.head)

    def test_invalid_commit_sha_is_never_interpolated_into_logs_or_api_paths(self):
        worker.publish(CLAIM)
        for response in (None, {}, {"sha": "not-a-sha\n::warning::untrusted"}):
            with self.subTest(response=response):
                self.created_commit = response
                with self.assertRaisesRegex(ValueError, "^Invalid commit SHA$"):
                    worker.publish(COMMIT)
                self.assertIsNone(self.head)
                self.assertTrue(self.mock_api.call_args.args[0].endswith("/git/commits"))

    def test_never_publish_when_branch_moves(self):
        worker.publish(CLAIM)
        with patch.object(worker, "branch_head", side_effect=[None, BLOB]):
            with self.assertRaisesRegex(ValueError, "moved"):
                worker.publish(COMMIT)
        self.assertIsNone(self.head)

    def test_stale_or_closed_recheck_must_not_open_new_pr(self):
        self.existing_pr()
        worker.publish(dict(CLAIM, pr=11, head=MAIN))
        self.pr = None
        before = list(self.changes)
        for request in (COMMIT, PR, dict(PR, pr=11), dict(REVIEW, op="no-change", body="checked")):
            with self.assertRaises(ValueError):
                worker.publish(request)
        self.assertEqual(self.changes, before)

    def test_old_claim_not_usable_after_new_event(self):
        worker.publish(CLAIM)
        self.events.append(dict(self.events[0], id=81))
        before = list(self.changes)
        with self.assertRaisesRegex(ValueError, "Stale"):
            worker.publish(COMMIT)
        with self.assertRaisesRegex(ValueError, "No matching"):
            worker.publish(dict(COMMIT, event=81))
        self.assertEqual(self.changes, before)

    def test_existing_marker_on_next_page(self):
        marker = "<!-- issue-worker:no-change issue=7 event=80 -->"
        before = [{"body": "earlier", "user": OWNER}] * 100
        posted = {"body": "ok\n\n" + marker, "user": BOT, "html_url": "link"}
        with patch.object(worker, "repo", side_effect=[before, [posted]]) as read:
            self.assertEqual(worker.comment_once(11, marker, "ok"), "link")
            read.assert_called_with("issues/11/comments?per_page=100&page=2")


class ClientTests(unittest.TestCase):
    def test_interactive_cli_plan_and_queue_arguments(self):
        commands = [
            ["direct-commit", "--branch", TOPIC, "--head", MAIN, "--message", "change"],
            ["direct-pr", "--branch", TOPIC, "--head", HEAD, "--title", "PR", "--body-file", "body"],
            ["direct-comment", "11", "--head", HEAD, "--body-file", "body"],
            ["claim", "7", "--event", "80", "--run", RUN],
        ]
        with (
            patch.object(worker, "repo", return_value={"commit": {"sha": MAIN}}) as read,
            patch.object(worker, "staged", return_value=(TREE, [FILE])),
            patch.object(Path, "read_text", return_value="내용"),
            patch("builtins.print"),
        ):
            for args in commands:
                with self.subTest(args=args), patch("sys.argv", ["worker", *args, "--plan"]):
                    worker.main()
            self.assertEqual(read.call_count, len(commands))
            self.assertTrue(all(c.args == ("branches/main",) for c in read.call_args_list))

    def test_interactive_owner_client_only_dispatches_and_requires_verified_bot_result(self):
        source = base64.b64encode(Path(worker.__file__).read_bytes()).decode()
        marker = worker.direct_comment_marker(DIRECT_COMMENT)
        for author in (BOT, OWNER):
            posted = dict(user=author, body=DIRECT_COMMENT["body"] + "\n\n" + marker, html_url="comment/1")
            target = {"number": 7, "locked": False}
            responses = [OWNER, {"state": "active"}, {"content": source}, target, {"workflow_run_id": 77}, [posted]]
            with (
                patch.object(worker, "api", side_effect=responses) as api,
                patch.object(worker, "wait_for_run"),
                patch("builtins.print") as output,
            ):
                if author == BOT:
                    worker.dispatch(DIRECT_COMMENT)
                    output.assert_called_with("comment/1")
                else:
                    with self.assertRaisesRegex(ValueError, "not verified"):
                        worker.dispatch(DIRECT_COMMENT)
                writes = [c.args[0] for c in api.call_args_list if len(c.args) > 1 and c.args[1] != "GET"]
                self.assertEqual(writes, [f"repos/{worker.REPO}/actions/workflows/{worker.WORKFLOW}/dispatches"])

    def test_interactive_stale_or_locked_target_stops_before_dispatch(self):
        source = base64.b64encode(Path(worker.__file__).read_bytes()).decode()
        for request, reads, error in (
            (DIRECT_COMMENT, [{"number": 7, "locked": True}], "locked"),
            (dict(DIRECT_COMMENT, head=HEAD), [
                {"number": 7, "locked": False, "pull_request": {}},
                {"number": 7, "head": {"sha": MAIN}},
            ], "current PR head"),
            (DIRECT_PR, [[], []], "PR head changed"),
        ):
            replies = [OWNER, {"state": "active"}, {"content": source}, *reads]
            with self.subTest(error=error), patch.object(worker, "api", side_effect=replies) as api:
                with self.assertRaisesRegex(ValueError, error):
                    worker.dispatch(request)
                self.assertTrue(all(len(c.args) == 1 or c.args[1] == "GET" for c in api.call_args_list))

    def test_interactive_denied_dispatch_never_falls_back(self):
        with patch.object(worker, "api", return_value=BOT) as api:
            for request in (DIRECT_COMMIT, DIRECT_PR, DIRECT_COMMENT):
                with self.assertRaisesRegex(ValueError, "Only the repository owner"):
                    worker.dispatch(request)
            self.assertEqual([c.args for c in api.call_args_list], [("user",)] * 3)

    def test_apply_runs_only_a_fresh_owner_dispatch_on_main(self):
        env = dict(
            GITHUB_REPOSITORY=worker.REPO,
            GITHUB_REF="refs/heads/main",
            GITHUB_EVENT_NAME="workflow_dispatch",
            GITHUB_RUN_ATTEMPT="1",
            GITHUB_ACTOR_ID="42",
            GITHUB_REPOSITORY_OWNER_ID="42",
            GITHUB_TRIGGERING_ACTOR="mwy3055",
            GITHUB_SHA=MAIN,
            GITHUB_EVENT_PATH="event",
        )
        event = json.dumps({"inputs": {"request": json.dumps(CLAIM)}}).encode()
        with (
            patch.object(Path, "read_bytes", return_value=event),
            patch.object(worker, "check_token"),
            patch.object(worker, "repo", return_value={"commit": {"sha": MAIN}}),
            patch.object(worker, "publish") as publish,
            patch("builtins.print"),
        ):
            for change in (
                {"GITHUB_REF": "refs/heads/topic"},
                {"GITHUB_ACTOR_ID": "9"},
                {"GITHUB_TRIGGERING_ACTOR": "guest"},
                {"GITHUB_EVENT_NAME": "pull_request"},
                {"GITHUB_RUN_ATTEMPT": "2"},
                {"GITHUB_SHA": HEAD},
            ):
                with patch.dict(os.environ, env | change), self.assertRaises(ValueError):
                    worker.apply()
            publish.assert_not_called()
            with patch.dict(os.environ, env):
                worker.apply()
            publish.assert_called_once_with(CLAIM)

    def test_reject_delete_and_empty_index(self):
        deletion = f":100644 000000 {BLOB} {'0' * 40} D\0app/a.kt\0".encode()
        for diff in (b"", deletion):
            with (
                patch.object(worker, "git", side_effect=[MAIN.encode(), TREE.encode(), diff]),
                self.assertRaises(ValueError),
            ):
                worker.staged(MAIN)

    def test_plan_makes_no_writes(self):
        with patch.object(worker, "api") as api, patch("builtins.print"):
            worker.dispatch(COMMIT, plan=True)
            api.assert_not_called()

    def test_dispatch_sends_only_the_event_specific_claim_id(self):
        source = base64.b64encode(Path(worker.__file__).read_bytes()).decode()
        responses = [OWNER, {"state": "active"}, {"content": source}, {"workflow_run_id": 77}]
        with (
            patch.object(worker, "api", side_effect=responses) as api,
            patch.object(worker, "wait_for_run"),
            patch("builtins.print"),
        ):
            worker.dispatch(dict(CLAIM, run=RUN))
        payload = api.call_args.args[2]["inputs"]["request"]
        self.assertNotIn(RUN, payload)
        sent = json.loads(payload)
        self.assertNotIn("run", sent)
        self.assertEqual(sent["claim_id"], worker.claim_id(7, 80, RUN))
        self.assertNotEqual(sent["claim_id"], worker.claim_id(7, 81, RUN))
        self.assertEqual(worker.prepare_request(sent), sent)

    def test_private_comment_never_reaches_dispatch(self):
        with patch.object(worker, "api") as api, self.assertRaisesRegex(ValueError, "private"):
            worker.dispatch(dict(ISSUE, op="note", body="실행 " + RUN))
        api.assert_not_called()

    def test_installation_is_restricted_to_one_repo_and_bot(self):
        access = {"total_count": 1, "repositories": [{"id": 123, "full_name": worker.REPO}]}
        with patch.dict(os.environ, GH_TOKEN="mock", APP_SLUG="hsk-worker", GITHUB_REPOSITORY_ID="123"):
            with patch.object(worker, "api", side_effect=[access, BOT]):
                worker.check_token()
            with patch.object(worker, "api", side_effect=[access, OWNER]), self.assertRaises(ValueError):
                worker.check_token()
            with (
                patch.object(worker, "api", return_value=dict(access, total_count=2)),
                self.assertRaises(ValueError),
            ):
                worker.check_token()

    def test_dispatch_uses_owner_auth_only_for_blobs_and_exact_run(self):
        source = base64.b64encode(Path(worker.__file__).read_bytes()).decode()
        calls = []

        def api(path, method="GET", data=None):
            if method == "GET":
                if path == "user":
                    return OWNER
                if "/actions/workflows/" in path:
                    return {"state": "active"}
                if "/contents/" in path:
                    return {"content": source}
                self.fail(path)
            calls.append((method, path))
            if path.endswith("/git/blobs"):
                self.assertEqual(base64.b64decode(data["content"]), b"\x89PNG\x00")
                return {"sha": BLOB}
            self.assertEqual(data["ref"], "main")
            self.assertEqual(json.loads(data["inputs"]["request"]), COMMIT)
            return {"workflow_run_id": 77}

        context = (None, {"codex:running"}, {}, MAIN)
        with (
            patch.object(worker, "api", side_effect=api),
            patch("builtins.print"),
            patch.object(worker, "claim_context", return_value=context),
            patch.object(worker, "current_pr", return_value=None),
            patch.object(worker, "branch_head", return_value=None),
            patch.object(worker, "git", return_value=b"\x89PNG\x00"),
            patch.object(worker, "wait_for_run", side_effect=ValueError("failed")) as wait,
        ):
            with self.assertRaisesRegex(ValueError, "failed"):
                worker.dispatch(COMMIT)
            wait.assert_called_once_with(77, MAIN)
        self.assertEqual(
            calls,
            [
                ("POST", "repos/mwy3055/transit-board/git/blobs"),
                ("POST", "repos/mwy3055/transit-board/actions/workflows/issue-worker-publish.yml/dispatches"),
            ],
        )

    def test_skipped_failed_or_mismatched_run_is_not_success(self):
        info = {
            "status": "completed",
            "conclusion": "success",
            "head_branch": "main",
            "head_sha": MAIN,
            "run_attempt": 1,
            "event": "workflow_dispatch",
            "path": ".github/workflows/issue-worker-publish.yml",
            "actor": OWNER,
        }
        jobs = {
            "jobs": [
                {
                    "conclusion": "success",
                    "steps": [{"name": "Publish as hsk-worker", "conclusion": "success"}],
                }
            ]
        }
        with patch.object(worker, "repo", side_effect=[info, jobs]):
            worker.wait_for_run(77, MAIN)
        for change in ({"head_sha": HEAD}, {"conclusion": "failure"}, {"run_attempt": 2}, {}):
            with patch.object(
                worker, "repo", side_effect=[info | change, {"jobs": [{"conclusion": "skipped"}]}]
            ):
                with self.assertRaises(ValueError):
                    worker.wait_for_run(77, MAIN)


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.data = b"123456"
        self.tag = "v1.0.5"
        self.name = "com.hsk.transitboard-6.apk"
        self.request = dict(op="direct-release", main=MAIN, head=MAIN, body="개선 사항",
                            digest=worker.hashlib.sha256(self.data).hexdigest(),
                            blobs=[worker.blob_id(self.data)])
        self.asset = dict(name=self.name, uploader=BOT, state="uploaded", digest="sha256:" + self.request["digest"])
        self.draft = dict(id=42, tag_name=self.tag, author=BOT, target_commitish=MAIN, body="개선 사항",
                          name="Transit Board 1.0.5", draft=True, prerelease=False, assets=[])
        self.old = dict(tag_name="v1.0.4", assets=[dict(name="com.hsk.transitboard-5.apk")])
        self.public = False
        self.repo = self.enterContext(patch.object(worker, "repo", side_effect=self.github))
        self.inspect = self.enterContext(patch.object(worker, "inspect_apk", return_value=(self.tag, self.name)))
        self.http = self.enterContext(patch.object(worker.http.client, "HTTPSConnection"))
        self.conn = self.http.return_value
        self.conn.getresponse.return_value.status = 201
        self.enterContext(patch.dict(os.environ, GH_TOKEN="test"))

    def github(self, path, method="GET", **kwargs):
        if method == "GET":
            if path == "git/blobs/" + self.request["blobs"][0]:
                return dict(size=len(self.data), content=base64.b64encode(self.data), encoding="base64")
            if path == "releases/latest":
                return self.draft | dict(draft=False, assets=[self.asset], html_url="published") if self.public else self.old
            if path == "git/matching-refs/heads/main":
                return [{"ref": "refs/heads/main", "object": {"sha": MAIN}}]
            if path == "git/matching-refs/tags/" + self.tag or path == "releases?per_page=100&page=1":
                return []
            if path == "releases/42":
                return self.draft | dict(assets=[self.asset])
            if path == "git/ref/tags/" + self.tag:
                return {"object": {"type": "commit", "sha": MAIN}}
        if path == "releases" and method == "POST":
            self.assertTrue(kwargs["draft"])
            self.assertEqual(kwargs["target_commitish"], MAIN)
            return self.draft
        if path == "releases/42" and method == "PATCH":
            self.assertEqual(kwargs, dict(draft=False, make_latest="true"))
            self.public = True
            return {}
        self.fail((method, path))

    def test_bot_release(self):
        self.assertEqual(worker.publish(self.request), "published")
        self.http.assert_called_once_with("uploads.github.com", timeout=90)
        self.assertEqual(self.conn.request.call_args.args,
                         ("POST", f"/repos/{worker.REPO}/releases/42/assets?name={self.name}"))
        self.assertEqual(self.conn.request.call_args.kwargs["body"], self.data)

    def test_plan_reads_only(self):
        with patch("builtins.print"), patch.object(worker, "api") as api:
            worker.dispatch(self.request, plan=True, apk=self.data)
            api.assert_not_called()
        self.assertTrue(all(len(call.args) == 1 for call in self.repo.call_args_list))
        self.http.assert_not_called()

    def test_bad_manifests(self):
        for change in (dict(head=HEAD), dict(body=""), dict(blobs=[]), dict(blobs=[BLOB] * 17),
                       dict(digest="bad"), dict(branch=TOPIC), dict(issue=2), dict(body=RUN)):
            with self.subTest(change=change), self.assertRaises(ValueError):
                worker.publish(self.request | change)
        self.repo.assert_not_called()

    def test_content_mismatch(self):
        with self.assertRaisesRegex(ValueError, "content mismatch"):
            worker.publish(self.request | dict(digest="0" * 64))
        self.inspect.assert_not_called()

    def test_downgrade(self):
        for tag, name in (("v1.0.4", self.name), (self.tag, "com.hsk.transitboard-5.apk")):
            self.inspect.return_value = (tag, name)
            with self.assertRaises(ValueError):
                worker.publish(self.request)
        self.http.assert_not_called()

    def test_unknown_author(self):
        self.draft["author"] = OWNER
        with self.assertRaises(ValueError):
            worker.publish(self.request)
        self.http.assert_not_called()

    def test_failed_upload(self):
        self.conn.getresponse.return_value.status = 401
        with self.assertRaises(ValueError):
            worker.publish(self.request)
        self.assertFalse(self.public)

    def test_bad_attachment_never_published(self):
        for change in (dict(uploader=OWNER), dict(digest="bad"), dict(name="debug.apk"), dict(state="starter")):
            with self.subTest(change=change), patch.dict(self.asset, change), self.assertRaises(ValueError):
                worker.publish(self.request)
            self.assertFalse(self.public)

    def test_chunk_roundtrip(self):
        with patch.object(worker, "CHUNK", 4):
            parts = list(worker.chunks(self.data))
            self.assertEqual(parts, [b"1234", b"56"])
            self.request["blobs"] = list(map(worker.blob_id, parts))
            original = self.github

            def serve(path, *args, **kwargs):
                for part in parts:
                    if path == "git/blobs/" + worker.blob_id(part):
                        return dict(size=len(part), encoding="base64", content=base64.b64encode(part))
                return original(path, *args, **kwargs)

            self.repo.side_effect = serve
            worker.publish(self.request)
            self.inspect.assert_called_once_with(self.data, MAIN)


if __name__ == "__main__":
    unittest.main()
