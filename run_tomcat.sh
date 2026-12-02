#!/usr/bin/env sh
# hwp/hwpx 파서를 톰캣에 올려 실행(리눅스·맥·Git Bash): 빌드 -> WAR -> 톰캣 시작
#   ./run_tomcat.sh            톰캣(lib/tomcat, 9.0.83)을 띄우고 WAR를 올린다. 포트 18090
#   ./run_tomcat.sh 8080       포트를 바꿀 때
#   ./run_tomcat.sh war        WAR만 만든다(build/hwp-parser.war) -> 따로 설치한 톰캣 webapps/ 에 복사
# 결과(올린 원본과 파싱 결과)는 web-results/ 에 저장된다.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
BUILD="$HERE/build"
JAR="$BUILD/hwp-parser.jar"
WAR="$BUILD/hwp-parser.war"
TOMCAT_JAR="$HERE/lib/tomcat/tomcat-embed-core-9.0.83.jar"
M2_JAR="$HOME/.m2/repository/org/apache/tomcat/embed/tomcat-embed-core/9.0.83/tomcat-embed-core-9.0.83.jar"
PORT=18090
MODE=run
if [ "$1" = "war" ]; then MODE=war; elif [ -n "$1" ]; then PORT=$1; fi
# Windows의 Git Bash면 클래스패스 구분자가 ;
SEP=:
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=';' ;; esac

if [ ! -f "$TOMCAT_JAR" ]; then
  if [ -f "$M2_JAR" ]; then mkdir -p "$HERE/lib/tomcat" && cp "$M2_JAR" "$TOMCAT_JAR"
  else echo "$TOMCAT_JAR 가 없습니다. tomcat-embed-core-9.0.83.jar 를 lib/tomcat/ 에 넣어 주세요."; exit 1; fi
fi

echo "[1/3] 파서 빌드..."
rm -rf "$BUILD/classes" && mkdir -p "$BUILD/classes"
find "$HERE/src/main/java" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -d "$BUILD/classes" @"$BUILD/sources.txt"
jar cfe "$JAR" hwpparser.Main -C "$BUILD/classes" .

echo "[2/3] 웹(WAR) 빌드..."
rm -rf "$BUILD/web" && mkdir -p "$BUILD/web/WEB-INF/classes" "$BUILD/web/WEB-INF/lib"
find "$HERE/web/src/main/java" -name '*.java' > "$BUILD/web-sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -cp "$JAR$SEP$TOMCAT_JAR" -d "$BUILD/web/WEB-INF/classes" @"$BUILD/web-sources.txt"
cp -r "$HERE/web/WEB-INF/." "$BUILD/web/WEB-INF/"
cp "$JAR" "$BUILD/web/WEB-INF/lib/"
rm -f "$WAR" && jar cf "$WAR" -C "$BUILD/web" .
echo "    -> $WAR"

if [ "$MODE" = war ]; then
  echo
  echo "WAR만 만들었습니다. 따로 설치한 톰캣 9에 올리려면:"
  echo "  cp $WAR \$CATALINA_HOME/webapps/hwp-parser.war && \$CATALINA_HOME/bin/startup.sh"
  echo "  브라우저: http://localhost:8080/hwp-parser/"
  exit 0
fi

# 원본 모양 미리보기(kordoc) 엔진 폴더: KORDOC_HOME -> tools/kordoc -> sample/*/engine(첨부뷰어 킷)
if [ -z "${KORDOC_HOME:-}" ]; then
  for d in "$HERE/tools/kordoc" "$HERE"/sample/*/engine; do
    if [ -f "$d/node_modules/kordoc/dist/cli.js" ]; then KORDOC_HOME="$d"; break; fi
  done
fi
echo "    원본 모양 엔진: ${KORDOC_HOME:-없음 - 글자·표 미리보기만}"
echo "[3/3] 톰캣 시작 (포트 $PORT)..."
rm -rf "$BUILD/launcher" "$BUILD/tomcat" && mkdir -p "$BUILD/launcher"
javac -encoding UTF-8 --release 8 -nowarn -cp "$TOMCAT_JAR" -d "$BUILD/launcher" "$HERE/web/launcher/hwpparser/web/TomcatLauncher.java"
exec java -Dfile.encoding=UTF-8 -Dhwp.results="$HERE/web-results" -Dkordoc.home="${KORDOC_HOME:-}" -cp "$BUILD/launcher$SEP$HERE/lib/tomcat/*" \
  hwpparser.web.TomcatLauncher "$PORT" "$WAR" "$BUILD/tomcat"
