# android_top_status_island (초안 v0.1)

<img src="docs/images/demo.gif" width="540" alt="아일랜드를 펼치고 넘기고 접는 모습">

길게 눌러 펼치고, 좌우로 쓸어 내용을 바꾸고, 위로 쓸어 접는다.

카메라 구멍을 감싸는 알약에 음악·타이머·길 안내·배달·알림·통화·충전 상태를 보여주는 안드로이드 앱. Android 11 이상, 외부 라이브러리 없음.

## 화면

| | 접힘 | 펼침 |
|---|---|---|
| 음악 | <img src="docs/images/music-compact.png" width="360" alt="접힌 음악"> | <img src="docs/images/music-expanded.png" width="360" alt="펼친 음악 플레이어"> |
| 타이머 | <img src="docs/images/timer-compact.png" width="360" alt="접힌 타이머"> | <img src="docs/images/timer-expanded.png" width="360" alt="펼친 타이머"> |
| 길 안내 | <img src="docs/images/navigation-compact.png" width="360" alt="접힌 길 안내"> | <img src="docs/images/navigation-expanded.png" width="360" alt="펼친 길 안내"> |
| 배달 | <img src="docs/images/delivery-compact.png" width="360" alt="접힌 배달 상태"> | <img src="docs/images/delivery-expanded.png" width="360" alt="펼친 배달 상태"> |

| 알림 | 전화 |
|---|---|
| <img src="docs/images/notification.png" width="360" alt="새 알림"> | <img src="docs/images/call.png" width="360" alt="걸려 온 전화"> |

<details>
<summary>설정 화면</summary>

<img src="docs/images/settings.png" width="300" alt="설정 화면">

</details>

에뮬레이터에서 예시 내용으로 찍은 화면이다.

## 설치
1. Android Studio로 이 폴더를 열고 폰을 연결한 뒤 Run
2. 앱에서 권한 두 개 켜기: 접근성(그리기), 알림 접근(알림·음악 읽기)
3. 미리보기 버튼으로 확인하고 슬라이더로 위치 맞추기

터미널 빌드가 `Unable to establish loopback connection`으로 실패하면 환경변수
`JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=<짧은 영문 경로>`를 지정한다.

OneDrive 안에서 빌드하면 산출물은 `사용자 폴더/.top-status-island-build`에 생긴다.

## 동작
| 입력 | 결과 |
|---|---|
| 살짝 길게 누르기(0.35초) | 펼치기 |
| 탭 | 해당 앱 열기 |
| 좌우로 쓸기 | 다른 음악 앱·타이머·길 안내·배달·통화로 넘기기 (없으면 살짝 튕김) |
| 위로 쓸기 | 접기, 알림 닫기 |
| 아래로 쓸기 | 시스템 알림창 열기 |

우선순위는 통화 > 방금 온 알림·충전(5초) > 쓸어서 고르거나 가장 최근에 시작한 항목 > 나머지. 홈 화면에서만 보이고 앱 안(이 앱의 설정 화면 제외), 가로 모드, 화면 꺼짐에서는 숨긴다. 잠금 화면에서는 일반 알림을 띄우지 않는다.

배달 앱(배달의민족·쿠팡이츠·요기요)은 일반 알림으로 온 주문 소식도 배달 항목으로 띄우고, 알림을 밀어서 지워도 배달이 끝날 때까지 남긴다. 접힌 상태에서 위로 쓸면 치울 수 있고, 새 소식이 없으면 90분 뒤 사라진다.

## 구조
- `IslandNotificationService` 알림·미디어 수신 → `IslandStore` 우선순위 결정 → `IslandOverlayService` 창·위치·제스처 → `IslandView` 모양·애니메이션
- `LiveNotificationReader` 타이머·길 안내·배달 같은 진행 중 알림을 가려내고 값을 읽음. 새 앱은 `LIVE_PACKAGES`에 추가
- `MainActivity` 설정과 미리보기

새 종류는 `IslandContent`에 추가하고 `IslandView`의 `compactBody`/`expandedBody`에 모양을 만들면 된다.
