# 이슈 작업을 hsk-worker로 게시하기

[issue-worker](../.agents/skills/issue-worker/SKILL.md)가 승인된 이슈를 처리할 때 쓰는 절차다. 별도 스케줄을 만들지 않는다. 대기열 승인, 작업 격리, 테스트, 화면 비교와 복구 조건은 기존 작업 지침을 따른다.

## 누가 어떤 작업을 하는가

- Codex Cloud의 저장소 소유자 연결은 GitHub를 조회하고, 검토한 파일을 Git blob으로 전송하고, [게시 워크플로](../.github/workflows/issue-worker-publish.yml)를 `main`에서 호출한다. Actions 실행자에는 소유자가 표시된다. blob에는 작성자가 없고 이 단계에서는 커밋이나 브랜치가 생기지 않는다.
- Actions는 소유자가 직접 요청한 최초 실행에서만 `hsk-worker` 환경을 사용한다. 지정된 `main` 커밋의 게시 스크립트만 읽는다. 이슈 브랜치의 코드를 실행하지 않는다. 공식 액션이 `HSK_WORKER_CLIENT_ID`와 `HSK_WORKER_PRIVATE_KEY`로 이 저장소 전용 설치 토큰을 발급하고 작업 종료 시 폐기한다. 개인키와 토큰은 Codex로 돌아오지 않는다.
- `hsk-worker[bot]`이 댓글·라벨·커밋·작업 브랜치·PR을 처리한다. 기존 PR 작성자는 유지된다. 리뷰 이후 사람이 PR을 닫거나 병합했을 때는 기존 [라벨 동기화](../.github/workflows/issue-worker-reviews.yml)가 계속 동작한다.

## 실행 전

1. Python 3.11 이상, Git, GitHub CLI가 필요하다. `gh api user --jq .login`이 `mwy3055`인지 확인한다. 소유자 연결에는 Actions 실행과 Git blob 업로드 권한이 필요하다. 앱에는 Contents, Issues, Pull requests 쓰기 권한이 필요하다. 앱 인증만 확인하려면 **Verify hsk-worker**를 사용한다.
2. `publisher`는 검증한 최신 원격 `main`의 [scripts/issue_worker.py](../scripts/issue_worker.py) 절대 경로다. 작업 브랜치 밖의 신뢰할 수 있는 복사본에서 실행한다. 저장소 접근은 `mwy3055/transit-board`로 고정된다. 실행 전 현재 원격 파일과 일치하는지 대조한다.
3. `issue`는 승인된 이슈 번호, `event`는 해당 이슈의 최신 `codex:queued` 라벨 등록 이벤트 ID다. 이슈 이벤트를 끝까지 확인해 등록자와 승인 범위를 검증한다. 중단 후에도 같은 이벤트를 사용한다. `run`은 작업 인수 시 정한 고유 실행 ID다.
4. 본문 파일과 변경 내용을 검토한다. 요청은 공개될 수 있다. 토큰, 키, 비공개 정보, 미검토 파일을 포함하지 않는다. 파일 내용은 브랜치를 갱신하기 전에 GitHub에 업로드되므로 게시 도중 실패해도 SHA로 접근할 수 있다.

## 새 작업

아래 예시는 각 단계의 승인을 확인한 후 하나씩 실행한다. 각 명령에 `--plan`을 붙이면 게시나 업로드 없이 요청을 점검한다. 이 옵션은 원격 `main`을 조회하며 앱 인증이나 실제 쓰기 성공까지 보장하지 않는다.

```bash
python3 -I -B "$publisher" claim "$issue" --event "$event" --run "$run"
```

봇의 인수 댓글과 `codex:running`을 확인한다. 댓글에 적힌 기준 SHA를 `parent`로 삼아 새 작업 공간을 준비한다. 작업 후 테스트한 파일만 스테이징하고 `git diff --cached`와 바이너리 내용을 검토한다. 아래 명령은 그 작업 공간에서 실행한다.

```bash
python3 -I -B "$publisher" commit "$issue" --event "$event" --head "$parent" --message "$message"
```

앱은 부모 트리와 검토한 blob으로 트리를 조립한다. 스테이징한 트리와 SHA가 일치하고 커밋의 작성자와 커미터가 봇일 때만 `codex/issue-N`을 만들거나 fast-forward한다. 일반 파일 추가·수정만 지원한다. 삭제·이름 변경·심볼릭 링크·워크플로 변경은 중단한다. 파일 목록과 본문 등 요청 메타데이터는 UTF-8 기준 65,000바이트 이내여야 한다. 이미지 등 파일 본문은 이 한도에 포함되지 않는다.

로컬 HEAD와 인덱스는 그대로다. 출력된 원격 커밋의 전체 SHA를 `head`에 넣고 검증한다. 추가 수정 시 이 SHA로 새 작업 공간을 준비한다. PR 본문 첫 줄은 `Closes #N`을 쓴다. 브랜치에 추가한 스크린샷은 커밋 SHA가 고정된 경로로 확인한다.

```bash
python3 -I -B "$publisher" pr "$issue" --event "$event" --head "$head" --title "$title" --body-file "$description"
```

생성된 PR 번호를 `pr`에 넣는다. 실제 PR의 작성자, 브랜치, SHA, 테스트 결과, 본문과 검토 준비 상태를 확인한 다음에만 아래 명령으로 이슈에 링크를 남기고 `codex:review`로 전환한다.

```bash
python3 -I -B "$publisher" review "$issue" --event "$event" --pr "$pr" --head "$head"
```

## 기존 PR과 중단된 작업

| 상황 | 호출 방법 |
| --- | --- |
| 관리자가 재등록한 PR | `claim`에 `--pr "$pr" --head "$head"`를 추가한다. `commit`과 `pr`에도 `--pr "$pr"`를 전달하고 매번 검증한 현재 SHA를 사용한다. 기존 PR 본문의 첫 줄을 보존한다. |
| 작업자가 만든 초안 | 승인과 준비 상태를 확인한 경우에만 기존 PR의 `pr` 명령에 `--ready`를 추가한다. |
| 추가 수정이 필요 없는 재검토 | `no-change "$issue" --event "$event" --pr "$pr" --head "$head" --body-file "$summary"`로 검토한 SHA와 근거를 남긴다. 중복 확인 표시는 자동으로 붙는다. 이 명령이 리뷰 상태 전환까지 처리한다. |
| 진행 상황, 복구 기록 | `note "$issue" --event "$event" --body-file "$checkpoint"`로 이슈에 추가한다. PR에 남길 때만 `--pr "$pr" --head "$head"`를 붙인다. |
| 사람의 조치가 필요한 장애 | `block "$issue" --event "$event" --body-file "$reason"`으로 사유를 기록하고 `codex:blocked`로 전환한다. 일시 중단 시에는 `note`를 쓰고 진행 상태를 유지한다. |

한 번에 한 요청만 보낸다. 각 명령은 GitHub API가 반환한 정확한 실행 ID를 출력하고 결과를 기다린다. 실패하거나 연결이 끊기면 해당 실행과 실제 GitHub 상태를 먼저 확인한다. 기존 실행을 다시 돌리지 않는다. 아직 진행 중이면 기다리고, 이미 완료한 변경은 건너뛴다. 부분 전환은 같은 이벤트·본문·기준 SHA로 검증한 후 미완료 단계만 복구한다. 봇 인증이나 소유권이 불명확하면 별도 계정으로 게시하지 않고 중단한다.

## 로컬 검증

```bash
python3 -B -m unittest discover -s scripts -p 'test_issue_worker.py' -v
```

이 테스트는 GitHub API를 모의하며 실제 게시 요청을 보내지 않는다.
