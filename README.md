# 모든 단어 (MyVocab) v1.0 · Made by JB

오프라인 지원 개인용 안드로이드 단어장(배포용 릴리즈 구성)입니다.
최초 설치 시 빈 단어장으로 시작하며, 보유 중인 CSV 파일을 불러와 바로 사용할 수 있습니다.

## 배포 정보
- **패키지명 (`applicationId`):** `com.jb.myvocab`
- **버전:** `v1.0` (`versionCode = 1`)
- **지원 OS:** Android 8.0 (API 26) ~ Android 15 (API 35)
- **빌드 결과물:** 서명된 `MyVocab_v1.0_release.apk` 및 `MyVocab_v1.0_release.aab` (R8 난독화·리소스 축소 적용)

## 주요 기능
- **발음 목소리 4슬롯 선택 (`⋮` 설정):** 기본 `음성 1·2`(별도 설치 없이 즉시 사용) + 추가 `음성 3·4`(기기에 이미 설치된 오프라인 영어 음성 바로 지정, 미리듣기, 선택형 기기 음성 다운로드·TTS 엔진 설정 바로가기 및 자동 새로고침)
- **보기 크기 전환 (`⋮` 설정):** 일반 보기(기본) / 크게 보기 지원, 선명한 고대비 흰색 텍스트
- **객관식 3지선다 퀴즈:** 전체 랜덤 20 / 별표 단어 / 최근 30개, 영→한 및 한→영 지원, 오답 자동 별표(`★`)
- **오프라인 발음(TTS) & 백그라운드 연속 듣기:** 영어만 / 영→한 / 한→[대기]→영(섀도잉 대기 **없음(0초)** 지원)
- **연관 검색, 실시간 중복 감지, 연속 입력, 일괄 붙여넣기, CSV 백업/불러오기(UTF-8/UTF-16/CP949 자동 인식 및 수식 주입 방어)**

## GitHub Actions 배포용 서명 Secrets (4개 필수)
저장소 `Settings → Secrets and variables → Actions`에 아래 4개를 등록한 뒤 푸시하면 서명된 Release APK와 AAB가 자동 생성됩니다.
- `SIGNING_KEY_BASE64`
- `SIGNING_STORE_PASSWORD`
- `SIGNING_KEY_ALIAS`
- `SIGNING_KEY_PASSWORD`
