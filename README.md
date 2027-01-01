# mp4_parser

MP4와 fragmented MP4(fMP4)의 내부 구조를 이해하기 위해 시작한 학습 프로젝트입니다.
ISO 공식 문서를 직접 읽고 각 박스의 데이터 구조를 하나씩 Java로 구현해 보았습니다.

저장소 루트에서 JDK 21로 빌드하고 실행합니다. 별도 라이브러리는 필요 없습니다.

```sh
javac -encoding UTF-8 -d bin -sourcepath src src/main/Main.java
java -cp bin main.Main
java -cp bin main.Main BigBuckBunny.mp4
```

인자가 없으면 기존처럼 현재 폴더의 `video_960_30.mp4`를 읽습니다.
첫 번째 인자로 다른 MP4 경로를 지정할 수 있습니다.
이제 파싱 중 예외가 발생해도 주 입력 스트림을 닫습니다.

## 출력 비교

Python 3.9 이상과 JDK 21을 PATH에 두고 실행합니다.

```sh
python tests/characterize.py
python tests/characterize.py --paths
```

첫 명령은 임시 폴더에서 세 샘플을 각각 기본 파일명으로 복사해 실행합니다.
두 번째 명령은 세 샘플 모두 경로 인자로 전달합니다.
두 테스트 모두 새로 컴파일하고 종료 코드, 표준 오류, 전체 표준 출력의 SHA-256을 확인합니다.
기준은 원본 `c331469`의 UTC·영어·UTF-8 실행 결과이며 CRLF만 LF로 통일합니다.

`python tests/regression.py`는 크기 0인 free 박스의 EOF 처리, 짧은 헤더와 잘못된 크기의
오류 종료를 확인합니다. Windows에서는 청크를 읽다 예외가 발생한 직후 파일명을 바꿔
스트림이 닫혔는지도 확인합니다. 다른 운영체제에서는 열린 파일도 이름을 바꿀 수 있습니다.

확장 크기 헤더는 free, skip, mdat에서만 처리합니다. 이 테스트는 모든 손상 입력이나
날짜와 샘플 계산의 정확성을 검증하지 않습니다.
