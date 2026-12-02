@echo off
chcp 65001 >nul
rem hwp/hwpx 파서 실행: 빌드(javac) → 실행 → 결과 목록(out\index.html) 열기
rem   run.bat 파일또는폴더...                 예) run.bat "D:\문서\보고서.hwp" D:\문서\공고
rem   run.bat --out 결과폴더 파일또는폴더...
rem 필요: JDK 8 이상(javac, jar). 외부 라이브러리 없음.
setlocal
set "HERE=%~dp0"
set "BUILD=%HERE%build"
set "JAR=%BUILD%\hwp-parser.jar"

if "%~1"=="" (
  echo 사용법: run.bat [--out 결과폴더] 파일또는폴더...
  echo   예^) run.bat "D:\문서\보고서.hwp"
  echo   결과는 기본으로 %HERE%out 아래에 저장되고, 끝나면 out\index.html 이 열립니다.
  exit /b 1
)

where javac >nul 2>nul || (echo javac를 찾을 수 없습니다. JDK를 설치하거나 PATH에 넣어 주세요. & exit /b 1)

echo [1/2] 빌드 중...
if exist "%BUILD%\classes" rmdir /s /q "%BUILD%\classes"
mkdir "%BUILD%\classes" 2>nul
dir /s /b "%HERE%src\main\java\*.java" > "%BUILD%\sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -d "%BUILD%\classes" @"%BUILD%\sources.txt" || (echo 빌드 실패 & exit /b 1)
jar cfe "%JAR%" hwpparser.Main -C "%BUILD%\classes" . || (echo jar 만들기 실패 & exit /b 1)

echo [2/2] 파싱 중...
set "OUT=%HERE%out"
if /i "%~1"=="--out" set "OUT=%~2"
java -Dfile.encoding=UTF-8 -jar "%JAR%" --out "%OUT%" %*
if errorlevel 1 exit /b 1
if exist "%OUT%\index.html" start "" "%OUT%\index.html"
endlocal
