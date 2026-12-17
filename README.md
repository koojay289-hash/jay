# NOK 진동 알림 (초경량 안드로이드 앱)

체크리스트 입력 중 실수로 `NOK` 글자나 오른쪽 라디오 버튼을 누르는 순간 **즉시 2회 진동 + 경고 문구**를 띄워주는 초경량 안드로이드 보조 앱입니다.

## GitHub에서 APK 자동 빌드하는 방법 (PC 개발툴 불필요)
1. GitHub에서 새 저장소(Repository)를 하나 만듭니다. (Private/Public 무관)
2. 이 압축 파일의 내용을 모두 풀어서 저장소에 업로드합니다. (`.github/workflows/build-apk.yml` 포함)
3. 저장소 상단 **Actions** 탭을 클릭합니다.
4. `Build NOK Alert APK` 작업이 녹색 체크(✔)로 완료되면 클릭합니다.
5. 하단 **Artifacts**에서 `NOKAlert-APK`를 다운로드해 압축을 풀면 `app-debug.apk` 파일이 나옵니다.
6. `app-debug.apk`를 스마트폰으로 옮겨 설치한 뒤, 앱을 열고 **접근성 설정 열기**에서 `NOK 진동 알림`을 켜면 바로 작동합니다.
