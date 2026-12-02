#!/usr/bin/env sh
# hwp/hwpx 파서 실행(리눅스·맥·Git Bash): 빌드(javac) -> 실행
#   ./run.sh 파일또는폴더...
#   ./run.sh --out 결과폴더 파일또는폴더...
# 필요: JDK 8 이상(javac, jar). 외부 라이브러리 없음.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
BUILD="$HERE/build"
JAR="$BUILD/hwp-parser.jar"

if [ $# -eq 0 ]; then
  echo "사용법: ./run.sh [--out 결과폴더] 파일또는폴더..."
  echo "  결과는 기본으로 $HERE/out 아래에 저장됩니다(out/index.html을 브라우저로 여세요)."
  exit 1
fi

echo "[1/2] 빌드 중..."
rm -rf "$BUILD/classes" && mkdir -p "$BUILD/classes"
find "$HERE/src/main/java" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -d "$BUILD/classes" @"$BUILD/sources.txt"
jar cfe "$JAR" hwpparser.Main -C "$BUILD/classes" .

echo "[2/2] 파싱 중..."
OUT="$HERE/out"
if [ "$1" = "--out" ]; then OUT="$2"; fi
java -Dfile.encoding=UTF-8 -jar "$JAR" --out "$OUT" "$@"
