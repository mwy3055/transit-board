# 모든 Codex 작업을 hsk-worker로 게시하기

[저장소 지침](../AGENTS.md)에 따라 예약 실행, 대화형 개발, 기존 PR 보완을 포함한 모든 Codex 게시에 적용한다. [issue-worker](../.agents/skills/issue-worker/SKILL.md)가 승인된 이슈를 처리할 때는 대기열 절차를 사용한다. 사용자가 대화에서 별도로 요청한 작업에는 아래 대화형 명령을 사용한다. 게시 권한이나 지원 명령이 없으면 로컬 변경을 보존하고 중단한다. 개인 계정으로 대신 올리거나 로컬 Git 작성자만 바꾸지 않는다.

## 누가 어떤 작업을 하는가

- Codex Cloud의 저장소 소유자 연결은 GitHub를 조회하고, 검토한 파일을 Git blob으로 전송하고, [게시 워크플로](../.github/workflows/issue-worker-publish.yml)를 `main`에서 호출한다. Actions 실행자에는 소유자가 표시된다. blob에는 작성자가 없고 이 단계에서는 커밋이나 브랜치가 생기지 않는다.
- Actions는 소유자가 게시를 요청하거나 직접 새 이슈를 연 경우에만 최초 실행에서 `hsk-worker` 환경을 사용한다. 지정된 `main` 커밋의 게시 스크립트만 읽는다. 이슈 브랜치의 코드를 실행하지 않는다. 공식 액션이 `HSK_WORKER_CLIENT_ID`와 `HSK_WORKER_PRIVATE_KEY`로 이 저장소 전용 설치 토큰을 발급하고 작업 종료 시 폐기한다. 개인키와 토큰은 Codex로 돌아오지 않는다.
- `hsk-worker[bot]`이 댓글·라벨·커밋·작업 브랜치·PR을 처리한다. 기존 PR 작성자는 유지된다. 리뷰 이후 사람이 PR을 닫거나 병합했을 때는 기존 [라벨 동기화](../.github/workflows/issue-worker-reviews.yml)가 계속 동작한다.

## 실행 전

1. Python 3.11 이상, Git, GitHub CLI가 필요하다. `gh api user --jq .login`이 `mwy3055`인지 확인한다. 소유자 연결에는 Actions 실행과 Git blob 업로드 권한이 필요하다. 앱에는 Contents, Issues, Pull requests 쓰기 권한이 필요하다. 앱 인증만 확인하려면 **Verify hsk-worker**를 사용한다.
2. `publisher`는 검증한 최신 원격 `main`의 [scripts/issue_worker.py](../scripts/issue_worker.py) 절대 경로다. 작업 브랜치 밖의 신뢰할 수 있는 복사본에서 실행한다. 저장소 접근은 `mwy3055/transit-board`로 고정된다. 실행 전 현재 원격 파일과 일치하는지 대조한다.
3. 대기열 작업에서만 `issue`는 승인된 이슈 번호, `event`는 해당 이슈의 최신 `codex:queued` 라벨 등록 이벤트 ID다. 이슈 이벤트를 끝까지 확인해 등록자와 승인 범위를 검증한다. 중단 후에도 같은 이벤트를 사용한다. `run`은 작업 인수 시 무작위로 생성한 UUID다. 원본은 Codex 실행 기록에만 보관한다.
4. 본문 파일과 변경 내용을 검토한다. 요청은 공개될 수 있다. 토큰, 키, 비공개 정보, 미검토 파일을 포함하지 않는다. 파일 내용은 브랜치를 갱신하기 전에 GitHub에 업로드되므로 게시 도중 실패해도 SHA로 접근할 수 있다.

## 공개 글 작성 기준

이슈와 PR 댓글에는 진행 상황, 검증 결과, 다음 조치와 필요한 PR 링크만 간결하게 적는다. PR 본문에는 문제와 해결 방법, 재현에 필요한 절차, 검증 범위와 한계, 검토한 화면 비교를 담는다.

> 열차 위치를 승차역부터 하차역까지 순서대로 표시하도록 수정했습니다. 단위 테스트를 통과했고 PR에 변경 전후 화면을 첨부했습니다.

> 게시 결과를 확인할 수 없어 중단했습니다. 관리자가 게시 상태를 확인한 뒤 이슈를 다시 대기열에 등록해 주세요.

실행·세션 ID, 시각, 로컬 경로, 장비와 JVM 설정, 로그, 인증 오류의 세부 내용, 복구 과정은 공개 글에서 제외한다. 공개된 커밋만 짧은 SHA로 인용하고 미게시 커밋·트리·파일의 식별자는 적지 않는다. 복구에 필요한 정보는 Codex 실행 기록에 남긴다. 비밀값과 개인정보는 어느 기록에도 복사하지 않는다.

게시 도구는 전송 전과 게시 직전에 제목·본문·커밋 메시지에서 UUID, 일부 인증 정보 형식과 로컬 경로, JVM 옵션, 확인되지 않은 전체 SHA 등을 검사한다. 현재 기준 커밋과 검토 대상 커밋, GitHub 첨부 링크와 이 저장소의 화면 비교 경로에는 예외가 있다. 자동 검사는 모든 노출을 탐지하지 못한다. 링크가 실제로 공개된 자료를 가리키는지, 첨부 이미지와 마크다운 원문에 민감한 내용이 없는지 직접 확인한다. 거부된 초안은 공개 가능한 내용으로 다시 작성하고 검토한다.

## 대화에서 직접 요청받은 작업

사용자가 요청한 범위와 게시 대상을 확인한다. 이 명령으로 대기열 승인을 대신하거나 이슈 상태를 바꾸지 않는다. 예약 실행과 `codex/issue-N` 브랜치 작업에는 기존 대기열 절차를 사용한다. 각 명령은 소유자가 최신 `main`에서 호출한 동일한 게시 워크플로를 거친다. 개인 계정으로 GitHub에 직접 글을 쓰거나 커밋을 푸시하지 않는다.

새 작업은 최신 `main`에서 격리해 시작한다. `branch`는 다른 작업이 쓰지 않는 `codex/interactive-주제` 형식으로 정한다. 주제에는 영문 소문자, 숫자, 하이픈, 밑줄을 쓸 수 있다. `parent`는 검토한 부모 커밋의 전체 SHA다. 검증한 변경만 스테이징하고 인덱스와 파일 내용을 검토한다.

```bash
python3 -I -B "$publisher" direct-commit --branch "$branch" --head "$parent" --message "$message"
```

서버에서 작성자와 커미터를 모두 봇으로 확인한 커밋의 SHA를 `head`에 넣는다. PR은 테스트와 검토를 마친 뒤에만 연다. 준비된 새 PR은 소유자에게 리뷰를 요청한다.

```bash
python3 -I -B "$publisher" direct-pr --branch "$branch" --head "$head" --title "$title" --body-file "$description"
```

기존 PR을 보완할 때는 검증한 현재 PR 브랜치와 커밋을 사용하고 `--pr "$pr"`를 명시한다. 같은 저장소의 `main`을 대상으로 하는 열린 봇 또는 소유자 PR의 일반 `codex/` 브랜치에만 후속 커밋을 추가할 수 있다. 기존 커밋과 PR 작성자는 그대로 둔다. 본문 수정은 검토 준비가 된 봇 PR에서만 지원한다. 같은 브랜치의 PR 이력이 모호하거나 종료된 경우 중단한다.

이슈와 PR에 일반 댓글을 남길 때는 대상 번호를 지정한다. PR 댓글에는 확인한 최신 커밋의 전체 SHA도 전달한다. 게시 도구가 워크플로 호출 전과 게시 직전에 대상의 잠금 상태와 PR 커밋을 확인한다. 동일 대상과 커밋에 같은 내용을 다시 요청하면 기존 봇 댓글을 확인한다. 중복 확인이나 복구용 HTML 주석은 게시 도구가 추가하므로 직접 입력하지 않는다.

```bash
python3 -I -B "$publisher" direct-comment "$issue" --body-file "$summary"
python3 -I -B "$publisher" direct-comment "$pr" --head "$head" --body-file "$summary"
```

각 명령을 실행한 뒤 GitHub에서 결과와 작성자를 확인한다. 검증 실패나 시간 초과 시 재시도 전에 해당 실행과 실제 상태를 대조한다. 인라인 리뷰나 새 이슈 생성 등 게시 도구가 지원하지 않는 동작은 중단하고 알려 준다. 이 절차를 추가하는 변경 자체는 신뢰할 수 있는 기본 브랜치에 반영된 뒤부터 사용할 수 있다.

## 대화에서 요청받은 정식 출시

버전 변경 PR이 병합된 뒤 최신 원격 `main`을 깨끗한 상태에서 빌드한다. [서명 절차](../README.md)에 따라 해당 커밋 정보가 포함된 정식 APK를 서명하고 테스트한다. 이전 버전보다 버전명과 빌드 번호가 모두 커야 한다. 서명 키는 빌드 환경에만 둔다.

Linux에서 `ANDROID_HOME` 또는 `ANDROID_SDK_ROOT`를 Android SDK 경로로 지정하고 Build Tools 36.0.0을 준비한다. `head`는 빌드한 최신 원격 `main`의 전체 SHA, `apk`는 검토한 서명 APK 경로, `notes`는 공개할 릴리스 노트 파일이다. 최신 원격 게시 도구로 먼저 계획을 확인한다.

```bash
python3 -I -B "$publisher" direct-release --head "$head" --apk "$apk" --body-file "$notes" --plan
```

사용자가 실제 출시를 요청한 경우만 검증한 명령에서 `--plan`을 빼고 실행한다. 이 명령은 초안 생성부터 최신 정식 릴리스 공개까지 진행한다. APK는 공개 전에도 SHA로 접근할 수 있다. 외부 공개가 가능한 파일만 사용한다.

- 클라이언트가 서명과 패키지, 업데이트 구성, 버전, 내장 커밋을 검사한다. 최대 64 MiB까지 4 MiB 단위의 Git blob으로 전송한다. 저장소 파일이나 브랜치에는 추가하지 않는다.
- Actions가 같은 검사를 반복하고 전체 SHA-256을 대조한다. 봇이 초안을 생성하고 APK 한 개를 첨부한다. 작성자와 업로더, 파일명, 해시와 대상 커밋을 확인한 뒤 공개한다. 클라이언트도 최신 릴리스 및 태그를 다시 조회한다.
- 같은 버전의 태그나 초안이 있거나 게시가 불확실하면 중단한다. 실행 결과와 초안, 실제 태그, 첨부 상태를 확인한다. 기존 자료를 삭제하거나 덮어쓰지 않는다. 게시 명령을 추가한 PR은 병합 후에만 사용할 수 있다.

## 소유자가 연 새 이슈 자동 등록

저장소 소유자 `mwy3055`가 새 이슈를 열면 [Queue new owner issues](../.github/workflows/issue-worker-opened.yml)가 `issues.opened` 이벤트를 받아 `main`의 `scripts/issue_worker.py --queue-opened`를 실행한다. 이 명령은 이슈 생성 이벤트 전용이며 수동으로 실행하지 않는다.

작성자와 이벤트 실행자가 모두 소유자인지 확인한 뒤 `hsk-worker[bot]`이 기존 라벨을 유지하면서 `codex:queued`를 추가한다. 이 단계에서는 이슈 쓰기와 저장소 내용 읽기 권한만 요청한다. 실제 작업은 다음 예약 또는 수동 실행에서 기존 우선순위에 따라 시작한다.

봇의 라벨은 소유자가 작성한 원본 이슈의 첫 대기열 상태일 때만 승인으로 인정한다. 기존 이슈, 다시 연 이슈, 잠긴 이슈, 이전에 대기열에 들어갔거나 라벨을 뗀 이슈에는 자동으로 붙이지 않는다. 다른 사람이 연 이슈는 관리자가 직접 승인할 수 있다.

등록이 누락되면 Actions 결과와 이슈의 라벨 이력을 먼저 확인한다. 제목이나 본문을 바꿨거나 이슈를 이전·종료한 경우 기존 자동 승인은 효력을 잃는다. 변경된 작업 또는 PR 재검토를 승인하려면 담당자가 범위를 확인한 뒤 직접 `codex:queued`를 다시 붙인다. 실행을 재시도하거나 과거 이슈를 일괄 등록하지 않는다.

## PR 변경 요청 우선 처리

작업을 선택할 때마다 `python3 -I -B "$publisher" --pending-changes`로 현재 커밋에 남은 공식 변경 요청을 조회한다. 소유자나 쓰기 권한이 있는 사람이 작업자 PR에 제출한 요청을 일반 중단 작업과 `priority:high`보다 먼저 처리한다. 요청 시각이 같으면 PR 번호가 작은 순서로 처리한다. 일반 댓글은 승인으로 간주하지 않는다.

`codex:review` 상태에서는 수동 재등록 없이 조회 결과의 `issue`, `event`, `pr`, `head`로 아래 명령을 실행한다. 음수 이벤트는 리뷰 ID에 음수 부호를 붙인 값으로 라벨 이벤트와 구분한다. 복구와 후속 명령에도 같은 이벤트를 사용한다.

```bash
python3 -I -B "$publisher" claim "$issue" --event "$event" --run "$run" --pr "$pr" --head "$head"
```

인수 후 기존 PR에 승인 범위 내 수정 사항을 한 커밋으로 반영하고 검증 후 재검토를 요청한다. 수동 재등록한 건은 기존 라벨 이벤트를 유지한다.

## 승인된 대기열 작업

아래 예시는 각 단계의 승인을 확인한 후 하나씩 실행한다. 각 명령에 `--plan`을 붙이면 게시나 업로드 없이 요청을 점검한다. 이 옵션은 원격 `main`을 조회하며 앱 인증이나 실제 쓰기 성공까지 보장하지 않는다.

```bash
python3 -I -B "$publisher" claim "$issue" --event "$event" --run "$run"
```

봇의 인수 댓글과 `codex:running`을 확인한다. 인수 명령은 이슈·승인 이벤트·실행 UUID로 중복 확인용 식별자를 만들어 전송한다. 댓글 원문의 `issue-worker:source` 표시는 이 식별자와 공개 기준 커밋, 재검토 시 PR 번호와 당시 커밋을 담는다. HTML 주석도 공개 정보다. 표시만으로 소유권을 판단하지 말고 봇 계정과 승인 이력을 대조한다.

인수 댓글 원문의 `base` 값을 `parent`로 삼아 새 작업 공간을 준비한다. 작업 후 테스트한 파일만 스테이징하고 `git diff --cached`와 바이너리 내용을 검토한다. 아래 명령은 그 작업 공간에서 실행한다.

```bash
python3 -I -B "$publisher" commit "$issue" --event "$event" --head "$parent" --message "$message"
```

앱은 검토한 파일과 부모 커밋의 트리로 새 트리를 만든다. GitHub에 커밋 생성을 요청할 때 작성자와 커미터를 모두 `hsk-worker[bot]`으로 지정한다. [공식 액션의 봇 계정 표기법](https://github.com/actions/create-github-app-token#create-a-git-committer-string-for-an-app-installation)에 따라 검증한 봇 ID와 로그인 이름을 조합해 이메일 주소를 만든다(`374702460+hsk-worker[bot]@users.noreply.github.com`). 요청자가 입력한 이름이나 로컬 Git 설정은 사용하지 않는다.

GitHub가 자동으로 서명하면 커미터가 `web-flow`로 기록될 수 있다. 작성자와 커미터를 모두 봇 계정으로 유지하기 위해 [GitHub 앱의 자동 서명](https://docs.github.com/en/authentication/managing-commit-signature-verification/about-commit-signature-verification#signature-verification-for-bots)은 사용하지 않는다. 생성된 커밋을 다시 조회해 SHA와 트리, 메시지가 요청과 일치하는지 확인한다. 부모 커밋은 요청한 커밋 하나여야 한다. 이 검사를 통과하고 작성자와 커미터의 계정 ID·로그인·유형이 모두 봇과 일치해야 `codex/issue-N`을 만들거나 fast-forward한다. 서명이 유효하더라도 커미터가 `web-flow`이면 중단한다.

일반 파일 추가·수정만 지원한다. 삭제·이름 변경·심볼릭 링크·워크플로 변경은 중단한다. 파일 목록과 본문 등 요청 메타데이터는 UTF-8 기준 65,000바이트 이내여야 한다. 이미지 등 파일 본문은 이 한도에 포함되지 않는다.

로컬 HEAD와 인덱스는 그대로다. 출력된 원격 커밋의 전체 SHA를 `head`에 넣고 검증한다. 추가 수정 시 이 SHA로 새 작업 공간을 준비한다. PR 본문 첫 줄은 `Closes #N`을 쓴다. 브랜치에 추가한 스크린샷은 커밋 SHA가 고정된 경로로 확인한다.

```bash
python3 -I -B "$publisher" pr "$issue" --event "$event" --head "$head" --title "$title" --body-file "$description"
```

봇이 작성한 PR의 본문과 검토 준비 상태를 확인하면 게시 도구가 저장소 소유자 `mwy3055`에게 리뷰를 요청한다. 기존 리뷰어는 유지한다. 이미 요청이 대기 중이거나 소유자가 현재 커밋을 승인했거나 변경을 요청했다면 다시 알리지 않는다. 소유자가 직접 작성한 기존 PR에는 본인 리뷰를 요청하지 않는다.

생성된 PR 번호를 `pr`에 넣는다. 실제 PR의 작성자, 브랜치, SHA, 테스트 결과, 본문과 검토 준비 상태를 확인한 다음에만 아래 명령으로 이슈에 링크를 남기고 `codex:review`로 전환한다. PR 생성 직후 중단된 경우에도 `review`가 누락된 요청을 보완한다. 리뷰 요청을 확인하지 못하면 이슈를 전환하지 않고 중단한다. 기존 PR과 워크플로 실행 결과를 확인한 뒤 같은 PR에서 복구한다.

```bash
python3 -I -B "$publisher" review "$issue" --event "$event" --pr "$pr" --head "$head"
```

## 기존 PR과 중단된 작업

| 상황 | 호출 방법 |
| --- | --- |
| 관리자가 재등록한 PR | `claim`에 `--pr "$pr" --head "$head"`를 추가한다. `commit`과 `pr`에도 `--pr "$pr"`를 전달하고 매번 검증한 현재 SHA를 사용한다. 기존 PR 본문의 첫 줄을 보존한다. |
| 작업자가 만든 초안 | 승인과 준비 상태를 확인한 경우에만 기존 PR의 `pr` 명령에 `--ready`를 추가한다. |
| 추가 수정이 필요 없는 재검토 | `no-change "$issue" --event "$event" --pr "$pr" --head "$head" --body-file "$summary"`로 검토한 SHA와 근거를 남긴다. 중복 확인 표시는 자동으로 붙는다. 이 명령이 리뷰 상태 전환까지 처리한다. |
| 공개할 진행 요약 | `note "$issue" --event "$event" --body-file "$summary"`로 이슈에 추가한다. PR에 남길 때만 `--pr "$pr" --head "$head"`를 붙인다. |
| 사람의 조치가 필요한 장애 | `block "$issue" --event "$event" --body-file "$reason"`으로 사유를 기록하고 `codex:blocked`로 전환한다. 일시 중단 시에는 `note`를 쓰고 진행 상태를 유지한다. |

한 번에 한 요청만 보낸다. 각 명령은 GitHub API가 반환한 정확한 실행 ID를 출력하고 결과를 기다린다. 실패하거나 연결이 끊기면 해당 실행과 실제 GitHub 상태를 먼저 확인한다. 기존 실행을 다시 돌리지 않는다. 아직 진행 중이면 기다리고, 이미 완료한 변경은 건너뛴다. 부분 전환은 같은 이벤트·본문·기준 SHA로 검증한 후 미완료 단계만 복구한다. 인수 단계의 재시도에는 최초 UUID를 사용한다. 이전 형식의 봇 인수 댓글도 그대로 읽으며 다시 게시하지 않는다. 봇 인증이나 소유권이 불명확하면 별도 계정으로 게시하지 않고 중단한다.

커밋 검증에서 멈추면 해당 실행의 `Publish as hsk-worker` 단계에서 커밋 SHA와 불일치한 항목을 확인한다. 커밋을 생성한 직후라면 이 SHA가 작업 브랜치에 연결되지 않았을 수 있다. `gh api "repos/mwy3055/transit-board/commits/$sha" --jq '{sha, parents: [.parents[].sha], tree: .commit.tree.sha, author: .author.login, committer: .committer.login}'`으로 조회하고 원격 브랜치와 PR의 현재 SHA를 따로 대조한다. 커밋 메시지나 이메일, 토큰, API 응답 전체를 로그나 댓글에 붙이지 않는다.

## 로컬 검증

```bash
python3 -B -m unittest discover -s scripts -p 'test_issue_worker.py' -v
```

이 테스트는 GitHub API를 모의하며 실제 게시 요청을 보내지 않는다.
