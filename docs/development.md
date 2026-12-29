# Pocket RPG 개발과 검증

[사용 안내](../README.md) · [버전별 검증 기록](verification.md) · [릴리스](https://github.com/jobum97/rpg-player/releases)

## 빌드와 서명

아래 명령은 저장소 루트에서 실행합니다.

JDK 17 또는 21, Android SDK 35와 빌드 도구가 필요합니다. Android Studio에서 프로젝트 루트를 열거나 PowerShell에서 실행합니다.

```powershell
.\build.ps1
.\tests\check.ps1
```

`build.ps1`은 Gradle 빌드, Android Lint, Robolectric 검사와 서명 검증을 수행하고 `build/PocketRPG-debug.apk`를 만듭니다. 최초 빌드에는 의존성 다운로드가 필요합니다. 캐시가 준비되면 `-Offline`을 사용할 수 있습니다. 표준 Gradle 명령은 `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`입니다. 원본 APK 출력은 `app/build/outputs/apk/debug/app-debug.apk`입니다.

배포용 빌드는 Windows에서 `.\release.ps1`로 생성합니다. 릴리스 검사 후 서명, 정렬 검증을 수행하고 `build`에 APK와 SHA-256 체크섬을 씁니다. 기존 서명 키가 없으면 중단합니다. 별도 배포본을 처음 만드는 경우에만 `-InitializeSigning`을 사용하세요. 새 키로는 이미 설치된 공식 배포본을 업데이트할 수 없습니다.

기존 배포본을 업데이트하려면 동일한 서명 키가 필요합니다. `.local/signing`은 Git에서 제외됩니다. 비밀번호는 Windows DPAPI로 보호되므로 다른 PC에서 폴더 복사만으로 복구할 수 없습니다. 배포자는 PKCS#12 키와 비밀번호를 별도의 안전한 위치에 백업해야 합니다.

### 버전 업데이트와 GitHub 배포

버전을 올릴 때는 `app/build.gradle`의 `versionCode`와 `versionName`을 함께 올리고 `docs/releases/v버전.md`를 작성합니다. 검토한 소스와 릴리스 노트를 main에 커밋한 뒤 기존 서명 키가 있는 Windows PC에서 `.\publish.ps1`을 실행합니다. Git과 GitHub CLI에 저장소 쓰기 권한이 필요합니다.

이 명령은 검사와 서명 후 main과 버전 태그를 함께 푸시합니다. 최신 GitHub Release에 APK와 SHA-256 파일을 올리고 두 파일을 다시 내려받아 비교합니다. `-Offline`은 Gradle 의존성을 캐시에서 읽게 합니다. GitHub 접속에는 인터넷이 필요합니다. 로컬 빌드 명령 `.\release.ps1`만으로는 게시되지 않습니다.

## 호환 처리

게임 폴더를 등록하면 선택한 위치, `www`, `package.nw`, `package.nw/www` 순서로 검사합니다. `Game.exe`의 유무와 관계없이 실행 스크립트와 엔진 코드를 대조합니다. 압축 파일 형태의 `package.nw`는 직접 열 수 없습니다. 원본 경로가 같은 경우 직접 선택한 폴더와 상위 폴더에서 찾은 게임은 같은 저장 위치를 사용합니다.

HTML에서 실행하는 일반 스크립트에는 CommonJS 전용 `module`과 명령줄 실행을 나타내는 `require.main`을 만들지 않습니다. 브라우저와 Node.js를 모두 지원하는 플러그인은 게임의 PluginManager가 지정한 순서대로 실행됩니다. 윈도우 호환 모드의 전역 `require`와 경로 조회용 `process.mainModule.filename`은 유지됩니다.

`index.html`, `js/main.js`, `data/System.json`, MV의 `rpg_core.js`·`rpg_managers.js` 또는 MZ의 `rmmz_core.js`·`rmmz_managers.js`가 필요합니다. 실행 스크립트에서 실제로 참조하는 코어와 RPGMAKER_NAME을 함께 확인합니다. 엔진 파일이 개조되거나 묶여 있으면 감지가 실패할 수 있습니다.

게임별 가상 HTTPS 주소로 리소스를 읽습니다. 파일명 대소문자, 유니코드 정규화, URL 인코딩, `www` 기준 경로, 동영상 바이트 범위 요청을 처리합니다. 윈도우 호환 모드에서 일반적인 `fs`, `path`, `process`, `Buffer`, `nw.gui`, `os`, `util` 호출 일부를 제공합니다. 리소스는 원본에서 스트리밍합니다. 플러그인의 파일 브리지는 스트림 API를 포함해 파일당 32 MiB로 제한됩니다.

두 실행 모드에서 엔진이 요청한 오디오나 영상 파일이 없을 때 같은 폴더에 이름이 같은 다른 형식이 있는지 확인합니다. `audio`에서 OGG 또는 M4A를 요청했다면 먼저 서로의 형식을 찾고 다음으로 MP3, WAV 순서로 찾습니다. `movies`에서는 WebM과 MP4를 서로 대신할 수 있습니다. 요청한 파일이 있으면 항상 우선합니다. 파일을 재인코딩하지 않으므로 기기의 WebView가 해당 코덱을 지원해야 합니다. MV·MZ의 전용 오디오 확장자는 같은 엔진과 저장 형식 안에서만 대체하고 원래 게임의 로더에 전달합니다. 플러그인이 파일 목록이나 `fs`로 읽는 원본 파일명은 바뀌지 않습니다.

`save` 밖의 플러그인 설정과 이미지 쓰기는 JSON, TXT, LOG, INI, CSV, DAT, SAV, RPGSAVE, RMMZSAVE, PNG, JPG, JPEG, WEBP, BAK, TMP 확장자만 지원합니다. 앱이 게임별 복사본을 원본보다 먼저 읽습니다. 이 복사본을 삭제하면 원본이 다시 보이며, ZIP 백업과 복원에는 포함되지 않습니다.

윈도우 게임에서 `www` 옆에 리소스가 있으면 `www`가 들어 있는 게임 폴더를 선택하세요. `www` 안에 해당 최상위 항목이 없는 경우에만 선택한 폴더의 `html`, `assets`, `resources`, `config`, `settings.json`, `package.json`을 추가로 읽을 수 있습니다. `www` 자체를 선택하면 그 밖의 파일에는 접근하지 않습니다. 실행 파일 옆의 세이브를 가져오는 예외는 위의 `SavePathRelocation` 설명을 참고하세요.

일부 MV·MZ 플러그인의 잘못된 메뉴·퀘스트 매개변수와 시작 시점의 로딩 순서를 메모리에서 보정합니다. 윈도우 호환 모드는 LL_SprashScreenMV 시작 로고 파일이 없거나, 내장 메뉴가 있는 게임에서 같은 용도의 외부 메뉴를 추가로 요청하는 특정 경우에 해당 선택 요소를 생략합니다. 외부 메뉴의 기능은 제공되지 않습니다.

모바일 그래픽에서는 성능이 느린 WebGL 장치도 허용합니다. WebView 69 이하에서는 MZ의 Effekseer 초기화 오류를 보정하고 버퍼 크기를 줄이므로 대량의 입자 효과가 잘릴 수 있습니다. 효과 초기화에 실패하고 WebGL 화면은 정상이라면 경고를 띄운 뒤 해당 효과 없이 게임을 계속합니다. 효과가 필수인 게임은 정상적으로 보이지 않을 수 있습니다.

**웹 모드에서 저장할 때** 일부 MV 게임이 전각 공백 뒤의 제목을 생략하는 문제를 보정합니다. 새로 기록하는 슬롯에 적용하며 기존 슬롯을 일괄 수정하지 않습니다. MZ에서는 저장 목록 기록까지 기다리며, 초기 버전의 저장 순서 오류도 보정합니다. 게임의 저장 완료 표시를 확인하고 종료하세요.

### Ctrl+C 메뉴 검사

`node tests/engines.cjs "D:\Games" --all --ids=MZ73 --overlay-check --reopen --diagnostics`에서 ID를 해당 메뉴가 있는 MZ 표본으로 지정하세요. 이 검사는 게임에 포함된 메뉴를 열고 탭 전환과 접기, 일반 입력창 포커스, 검색란 한글 입력, 메뉴 종료와 설정 JSON 저장을 확인합니다. 메뉴가 열리면 왼쪽 마우스 변환을 잠시 중지하고 터치를 WebView로 전달합니다. `.json.unfinished` 파일은 게임별 앱 내부 공간에만 쓸 수 있습니다.

### 구형 WebView 문법 검사

Gradle은 Maven Central의 `babel__standalone:7.28.6`에서 변환기와 MIT 라이선스를 APK에 포함합니다. 게임 실행 중 외부 다운로드는 없습니다. Chrome 버전이 85 미만이면 같은 게임의 `js/` 아래 일반 스크립트에서 발생한 문법 오류를 확인합니다. 원문을 다시 파싱해 문법 오류가 재현될 때만 Babel을 불러옵니다. 실행 도중 직접 던진 예외, 무결성 속성이 있는 스크립트, 모듈 스크립트는 다시 실행하지 않습니다. 변환 결과는 메모리에만 존재하며 시작 시간이 늘어날 수 있습니다.

아래는 로컬 검증용 예시입니다. 프로젝트를 빌드한 후 실행하세요. MZ73은 로컬 컬렉션에서 확인한 예시 ID입니다. `--legacy-syntax`는 Acorn이 ES2018로 읽지 못한 파일의 첫 스크립트 요청에 문법 오류를 발생시켜 Chromium에서 복구 경로를 검사합니다. 실제 구형 WebView의 성능과 API 지원 여부는 별도 확인이 필요합니다.

```powershell
npm install --prefix .local/js-checks --ignore-scripts --no-save acorn@8.15.0
node tests/engines.cjs "D:\Games" --all --ids=MZ73 --legacy-syntax --plugin-check --controls --map-controls --tap --reopen --diagnostics
```

`tests/legacy.cjs`는 별도 구형 V8 환경(Node 10)에서 변환기를 실행할 수 있는지 검사합니다. 인자로 검증된 게임의 `index.html`이 있는 폴더를 지정하면 그 안의 엔진과 플러그인 코드를 실행하지 않고 컴파일만 확인합니다.

## Chromium으로 게임 검사

게임 테스트에는 Node.js와 Playwright Chromium이 필요합니다. 다음 명령은 게임 폴더를 읽고 임시 브라우저 프로필과 메모리 세이브를 사용합니다. 엔진 이름과 시작 파일이 일치하는 MV·MZ 프로젝트만 선택합니다. `0`은 목록 검사만 수행하며 `12 --extra`는 엔진별 12개와 플러그인 수가 많은 5개를 추가 검사합니다.

```powershell
npm install --no-save --package-lock=false playwright
npx playwright install chromium
node tests/engines.cjs "D:\Games" 0
node tests/engines.cjs "D:\Games" 12 --extra
node tests/engines.cjs "D:\Games" --all --parallel --roundtrip
node tests/engines.cjs "D:\Games" --all --reopen --diagnostics --ids=MV1,MZ1
node tests/engines.cjs "D:\Games" 11 --parallel --tap --reopen
node tests/engines.cjs "D:\Games" 11 --parallel --controls --tap --reopen --diagnostics
node tests/engines.cjs "D:\Games" 11 --parallel --web-mode --tap --reopen --diagnostics
```

검사 범위는 타이틀 로딩 또는 직접 맵 진입, 방향키 상태, 엔진의 저장·복원과 맵 진입입니다. `--roundtrip`은 맵에서 DataManager를 통해 게임 상태를 저장한 뒤 불러와 맵 번호, 파티 객체 교체와 플레이어 객체 형식을 확인합니다. 저장 메뉴 자체나 플레이 가능한 맵과 데모 맵의 구분은 검사하지 않습니다. `--parallel`은 두 브라우저를 사용합니다. `--ids=MV1,MZ1`로 해당 실행 환경에서의 순번을 지정할 수 있습니다. 파일 추가나 정렬 변경으로 순번이 바뀔 수 있습니다. 큰 파일은 테스트 중에만 루프백 주소에서 일회용 요청으로 전달합니다.

## Android에서 검사

- 배포용 앱과 분리하려면 Gradle에 `-PisolatedPlayerTests`를 지정하세요. 이때만 디버그 앱은 `dev.pocket.rpg.probe`, 테스트 실행 대상은 `dev.pocket.rpg.probe.test/dev.pocket.rpg.DeviceChecks`입니다.
- 로컬 MZ 게임의 `package.nw` 폴더에 표준 세이브가 있다면 환경 변수 `POCKET_MZ_PACKAGE`를 해당 게임의 상위 실행 폴더로 설정하고 `:app:testReleaseUnitTest --rerun-tasks`를 실행할 수 있습니다. 선택한 경로에서 직접 등록과 하위 폴더 자동 인식을 비교하고 테스트용 임시 저장소에서 세이브 복사와 다시 가져오기를 검사합니다. 환경 변수가 없으면 해당 통합 검사만 건너뜁니다.

`python tests/prepare-probes.py "D:\Games"`는 로컬 게임의 코어와 필수 라이브러리로 기기용 최소 검사 폴더 두 개를 `.local/probes`에 만듭니다. 기기에 복사해 앱에서 각각 등록하면 저장과 대소문자 처리를 확인할 수 있습니다. 첫 실행에서 PASS NEW, 재실행에서 PASS REOPEN이 표시되어야 합니다. 로컬 검사 폴더, SDK, 서명 키와 빌드 결과는 Git에서 제외됩니다.

### 에뮬레이터에서 실제 게임 저장 검사

`DeviceChecks`는 별도의 테스트 APK입니다. 기본 게임 앱에 포함되지 않습니다. 데이터가 없는 일회용 Android 에뮬레이터에서 표준 타이틀 메뉴의 첫 항목이 새 게임인 MV·MZ 게임을 사용합니다. 준비한 복사본에 기존 세이브나 개인정보가 없어야 합니다. 실행 중 게임의 자동 저장과 설정 기록이 일어날 수 있습니다.

1. 직접 보유한 게임의 실행에 필요한 파일과 폴더를 에뮬레이터의 `Download/CheckMV1` 또는 `Download/CheckMZ1`에 복사합니다. `save`는 복사하지 않습니다. 폴더명의 숫자는 임의로 정할 수 있습니다.
2. 테스트할 에뮬레이터를 `adb -s`로 지정해 아래 명령을 실행합니다. MZ라면 `CheckMV1`을 해당 MZ 폴더명으로 바꿉니다.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5554 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e pick yes -e fixture CheckMV1 dev.pocket.rpg.test/dev.pocket.rpg.DeviceChecks
```

3. 시스템 폴더 선택창에서 시험 폴더명을 확인하고 해당 폴더만 선택합니다. 이미 등록한 시험 폴더는 `-e pick yes`를 생략합니다. 등록 후 타이틀에서 가상 Enter 버튼의 누름·해제, 맵 진입, 1번 슬롯 저장, 플레이어 화면 종료와 재실행, 새 WebView에서 저장 데이터 복원을 검사합니다.
4. 출력의 `PASS saved map loaded in fresh WebView`를 확인합니다. 1번 슬롯이 이미 있으면 덮어쓰지 않고 중단합니다. 재시험할 때는 새 번호로 깨끗한 폴더를 사용하세요. 저장·불러오기는 엔진의 DataManager를 직접 호출하므로 별도 저장 메뉴의 조작은 검사 범위에 포함되지 않습니다.
5. 이전 빌드에서 만든 1번 슬롯을 최신 빌드에서 확인하려면 같은 서명으로 APK를 업데이트하고 기존 폴더를 그대로 둔 채 `-e pick yes` 대신 `-e resume yes`로 실행합니다. 기존 슬롯을 불러온 후 맵이 실제로 시작되는지 확인합니다.

### MZ의 package.nw와 DCP 플러그인 검사

로컬 컬렉션에서 대상 게임의 ID를 확인한 후 아래의 `MZ73`을 해당 ID로 바꾸세요. `--stage-launch`는 한 게임에서 시작과 저장 검사 중 읽은 리소스를 `.local/launch-probes`로 복사합니다. 세이브와 실행 파일은 제외하며 기존 검사 폴더를 덮어쓰지 않습니다. 게임 전체를 진행하는 용도로는 사용할 수 없습니다. 복사본을 배포하지 마세요.

```powershell
node tests/engines.cjs "D:\Games" --all --ids=MZ73 --plugin-check --controls --map-controls --tap --reopen --stage-launch
.\gradlew.bat -PisolatedPlayerTests :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 push .local/launch-probes/CheckMZ73 /sdcard/Download/
adb -s emulator-5554 shell am instrument -w -e pick yes -e fixture CheckMZ73 -e dcp yes dev.pocket.rpg.probe.test/dev.pocket.rpg.DeviceChecks
```

일회용 에뮬레이터의 폴더 선택창에서 `CheckMZ73`만 허용하세요. 이 검사는 선택한 폴더 안의 `package.nw` 인식과 DCP 세 모듈의 함수 등록, 맵 진입과 저장 후 재실행을 확인합니다. `-PisolatedPlayerTests`는 디버그 앱에 별도 패키지 이름을 부여합니다.

### 에뮬레이터 웹 저장 검사

기존 게임이 없는 일회용 에뮬레이터에서만 실행하세요. `node tests/prepare-storage.cjs "D:\Games" MV21,MZ57`로 선택한 엔진과 합성 저장 데이터 검사를 준비합니다. 위와 같은 방식으로 `.local/storage-probes/CheckMV21` 등의 폴더를 전송하고 해당 폴더명을 `-e fixture`로 지정하면서 `-e storage yes`를 추가합니다. 이 검사는 임시로 웹 모드와 마우스를 켜며 마우스 드래그, 짧은 Enter 입력, 슬롯 저장과 덮어쓰기 후 각각 새 WebView에서 목록과 데이터를 검사합니다. 테스트 데이터 전용이므로 처음에 1번 슬롯이 비어 있어야 합니다.

### 구형 Android에서 플러그인 로딩 검사

위 웹 저장 검사에 사용한 MZ 엔진 폴더를 별도 검사 앱에 등록한 뒤 다음 명령을 실행합니다. 예시에서는 `-PisolatedPlayerTests`로 빌드한 두 APK를 설치하고 `CheckMZ57`을 등록했습니다. 저장 검사와 별도로 실행하며 세이브 슬롯에 쓰지 않습니다.

```powershell
adb -s emulator-5554 shell am instrument -w -e fixture CheckMZ57 -e syntax yes dev.pocket.rpg.probe.test/dev.pocket.rpg.DeviceChecks
```

이 검사는 `??=` 문법을 지원하지 않는 WebView 전용입니다. 엔진 로드 후 검사 앱이 두 개의 합성 플러그인 요청에만 응답합니다. 변환기 요청은 실제 플레이어가 처리합니다. 원래 스크립트 경로, 최상위 상수 공유, 로딩 순서, 변환기 요청 횟수를 확인합니다. 출력 시간에는 에뮬레이터의 대기 시간과 검사 코드 실행 시간도 포함됩니다.

### 에뮬레이터 미디어 검사

FFmpeg가 설치된 PC에서 MV 또는 MZ 프로젝트의 순번을 지정합니다. `prepare-media.cjs`는 로컬 엔진 코드와 합성 잡음, 테스트 영상으로 별도 폴더를 만듭니다. 게임에 포함된 미디어와 세이브는 복사하지 않습니다. 게임 저장 검사와 동일한 이름을 사용하므로 기존 게임이 없는 일회용 에뮬레이터에서 실행하세요. 아래의 `MV62`는 예시입니다.

```powershell
node tests/prepare-media.cjs "D:\Games" MV62
adb -s emulator-5554 push .local/media-probes/CheckMV62 /sdcard/Download/
adb -s emulator-5554 shell am instrument -w -e pick yes -e fixture CheckMV62 -e media yes dev.pocket.rpg.test/dev.pocket.rpg.DeviceChecks
```

시스템 폴더 선택창에서 검사 폴더를 허용합니다. 이미 등록했다면 `-e pick yes`를 생략하세요. 음량을 0으로 설정한 상태에서 엔진의 오디오 디코딩과 재생·정지 상태를 확인합니다. 이어서 동영상 구간 요청과 재생 완료 여부를 확인합니다. 실제 스피커 출력 검사는 포함하지 않습니다.

### MZ 효과 검사

로컬 게임 폴더에서 `effects/HitPhysical.efkefc`와 `effects/Texture/Particle100.png`를 포함하는 MZ 프로젝트의 순번을 확인합니다. 아래에서 `MZ11`은 예시입니다. `prepare-effects.cjs`는 해당 게임의 엔진과 효과 파일만 Git에서 제외된 `.local/effect-probes/CheckMZ11`로 복사합니다. 화면을 검게 지우고 효과를 그린 뒤 색이 있는 픽셀 수와 연속 프레임 간 변화를 검사합니다. 이미지 파일은 기록하지 않습니다.

```powershell
node tests/prepare-effects.cjs "D:\Games" MZ11
node tests/engines.cjs "D:\Games" --all --effects --ids=MZ11 --legacy-ua
```

Android 검사는 기존 게임과 폴더명이 겹치지 않는 일회용 에뮬레이터를 사용하세요. 위의 두 APK 설치 후 다음 명령을 실행하고 시스템 선택창에서 해당 폴더를 허용합니다. 등록을 마친 뒤에는 `-e pick yes`를 생략합니다.

```powershell
adb -s emulator-5554 push .local/effect-probes/CheckMZ11 /sdcard/Download/
adb -s emulator-5554 shell am instrument -w -e pick yes -e fixture CheckMZ11 -e effects yes dev.pocket.rpg.test/dev.pocket.rpg.DeviceChecks
```
