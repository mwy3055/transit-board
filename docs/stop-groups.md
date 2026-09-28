# 정류장 그룹 기능

하단 도착 정보와 검색/추가 탭을 유지하며, 도착 정보 안에 사용자 그룹 탭을 표시한다.

## 동작

- 전체는 저장한 모든 정류장과 노선을 포함한다. 사용자 그룹이 없으면 그룹 탭 막대를 숨긴다.
- 그룹마다 정류장을 선택하며, 한 정류장을 여러 그룹에 포함할 수 있다.
- 그룹 소속 해제는 해당 그룹에만 적용된다. 정류장/노선 DB 행을 삭제하지 않는다.
- 선택한 탭은 색을 채워 강조하며, 탭 터치와 페이지 스와이프가 동기화된다.
- 그룹 관리에서 시작 탭 설정과 그룹 편집을 별도 화면으로 제공한다.
- 시작 탭은 새 실행에 적용한다. 검색 탭을 다녀오거나 백그라운드에서 복귀할 때는 현재 페이지를 유지한다.
- 페이지별 세로 스크롤과 카드 접힘 상태를 저장한다.
- 새 그룹을 저장하면 그 그룹으로 이동하고, 기존 그룹 편집은 현재 페이지를 유지한다.
- 실제 도착 조회, 위치 표시, 가까운 정류장 정렬, 자동/수동 새로고침을 기존 처리에 연결한다.

## 저장 구조

`StopGroupSettings.kt`에 그룹 ID/이름/정류장 키와 기본 탭 ID를 정의한다.
`StopGroupSettingsStore.kt`는 독립된 `stop_groups_v1` SharedPreferences에 저장한다.
이전 설정은 history 키로 보존한다. 기존 Room DB는 version 3과 기존 identityHash 그대로 유지한다.
저장이 성공한 뒤 UI 상태를 갱신하고, 실패하면 편집 화면에서 다시 시도할 수 있다.
읽기 실패를 빈 설정으로 덮어쓰지 않도록 저장을 막고 오류를 표시한다.

`StopGroupsUi.kt`는 기존 도착 카드/위치 컴포넌트를 재사용한다.
그룹 화면에서 정류장 삭제 버튼은 표시하지 않는다. 기존 검색/추가 화면과 그 동작은 유지한다.
MainActivity의 SaveableStateProvider가 하단 탭 이동 중 그룹 페이지 상태를 보존한다.

## 검증 및 빌드

```powershell
.\gradlew.bat -I groups-integration.init.gradle :app:assembleDebug :app:testDebugUnitTest
```

PC 단위 테스트 183개 통과(새 그룹 회귀 테스트 9개 포함). 실제 기기 instrumentation 테스트는 사용하지 않는다.
APK: `app/build/groups-integration/outputs/apk/debug/app-debug.apk`
패키지: `com.hsk.transitboard` (기존 실제 앱).

원래 검색 구현과 검색 콜백, 기존 도착 갱신/조회 헬퍼가 보존됐는지 원문 비교로 확인했다.
수정 전 MainActivity/ArrivalTab 원문은 build/stop-groups-source-backup-20260928-175511에 보존했다.

## 기기 업데이트 전 조건

1. 대상 일련번호와 패키지 확인.
2. 사용자가 허용한 위치에 기존 DB/WAL/설정/APK를 PC로 백업하고 연속 스냅샷 일치, SQLite 무결성 검사.
3. 기존 앱과 신규 APK의 서명 및 Room version/identityHash 일치 확인.
4. 데이터 유지 업데이트 후 실행 전에 DB 행 보존 확인. 실제 검색/도착 화면을 확인.

[Android 공식 ADB 문서](https://developer.android.com/tools/adb)는 install -r을 기존 데이터를 유지하는 재설치 옵션으로 설명한다.
이 설명만으로 설치하지 않고 위 앱별 조건도 확인한다. 서명/스키마 불일치 시 삭제나 초기화로 우회하지 않는다.
