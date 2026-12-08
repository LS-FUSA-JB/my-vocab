# 모든 단어 (MyVocab) v1.0 · Made by JB

하나의 `index.html` 원본으로 **안드로이드 배포용 APK**와 **아이폰·웹 오프라인 PWA(GitHub Pages)**를 동시에 지원하는 단어장 프로젝트입니다.

## 플랫폼별 지원 구조 (단일 코드베이스)
- **안드로이드 앱 (`com.jb.myvocab`, v1.0):** Android 8.0~15(API 26~35), SQLite 저장, 미국 영어 TTS 자동 확인 게이트, 기본 `미국 여성`/`미국 남성` + `추가 음성 1·2`, 화면 꺼짐 백그라운드 연속 듣기(알림바 제어), R8 난독화·경량화, 무권한(`INTERNET` 없음)
- **아이폰 & 웹 PWA (GitHub Pages):** 사파리에서 **홈 화면에 추가** 시 오프라인(비행기 모드) 실행 지원, `IndexedDB` 영구 저장, 아이폰 내장 오프라인 영어 TTS(4슬롯 지원), 화면 켜짐 연속 듣기·섀도잉(Screen Wake Lock), CSV 백업/불러오기(UTF-8/UTF-16/CP949 자동 인식 및 수식 주입 방어)

## GitHub Actions 자동 배포 (2개 워크플로우)
1. **안드로이드 APK 빌드 (`.github/workflows/build.yml`):** 푸시 시 `MyVocab_v1.0_release.apk` 자동 생성(스토어 제출용 Secrets 4개 등록 시 서명 APK·AAB 동시 생성)
2. **아이폰·웹 PWA 배포 (`.github/workflows/deploy-pwa.yml`):** 푸시 시 단일 원본 `app/src/main/assets/index.html` + `pwa/` 아이콘·매니페스트·Service Worker를 묶어 GitHub Pages에 자동 게시
   - 최초 1회 GitHub 저장소 **Settings → Pages → Source**를 **`GitHub Actions`**로 설정하면 `https://<아이디>.github.io/<저장소명>/` 주소로 아이폰에서 바로 접속할 수 있습니다.
