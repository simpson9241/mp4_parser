# mp4_parser

저장소 루트에서 JDK 21로 빌드하고 실행합니다. 별도 라이브러리는 필요 없습니다.

```sh
javac -encoding UTF-8 -d bin -sourcepath src src/main/Main.java
java -cp bin main.Main
java -cp bin main.Main BigBuckBunny.mp4
```

인자가 없으면 기존처럼 현재 폴더의 `video_960_30.mp4`를 읽습니다.
첫 번째 인자로 다른 MP4 경로를 지정할 수 있습니다. 이전 버전은 인자를 무시했습니다.
이제 파싱 중 예외가 발생해도 주 입력 스트림을 닫습니다.

## 출력 비교

Python 3.9 이상과 JDK 21을 PATH에 두고 실행합니다.

```sh
python tests/characterize.py
python tests/characterize.py --paths
```

첫 명령은 임시 폴더에서 세 샘플을 각각 기본 파일명으로 복사해 실행합니다.
두 번째 명령은 기본 샘플 외에 `BigBuckBunny.mp4`와 `output.mp4`를 경로 인자로 전달합니다.
두 테스트 모두 새로 컴파일하고 종료 코드, 표준 오류, 전체 표준 출력의 SHA-256을 확인합니다.
기준은 원본 `c331469`의 UTC·영어·UTF-8 실행 결과이며 CRLF만 LF로 통일합니다.

이 비교는 기존 출력을 보존하는지 확인합니다. 날짜와 샘플 계산의 정확성이나
손상된 파일의 처리는 검증하지 않습니다. 청크별 스트림은 기존처럼 정상 경로에서만 닫습니다.
