@echo off
chcp 65001 >nul
rem hwp/hwpx 파서를 톰캣에 올려 실행: 빌드 → WAR 만들기 → 톰캣 시작 → 브라우저 열기
rem   run_tomcat.bat              톰캣(lib\tomcat, 9.0.83)을 띄우고 WAR를 올린다. 포트 18090
rem   run_tomcat.bat 8080         포트를 바꿀 때
rem   run_tomcat.bat war          WAR만 만든다(build\hwp-parser.war) → 따로 설치한 톰캣 webapps\ 에 복사
rem 결과(올린 원본과 파싱 결과)는 web-results\ 에 저장된다.
rem 원본 모양 미리보기(kordoc): tools\kordoc 이 있으면 그것, 없으면 sample\*\engine(첨부뷰어 킷)을 쓴다. 환경 변수 KORDOC_HOME 으로 바꿀 수 있다.
rem 필요: JDK 8 이상. 톰캣 9.x(javax.servlet). 톰캣 10 이상(jakarta)은 안 됨.
setlocal
set "HERE=%~dp0"
set "BUILD=%HERE%build"
set "JAR=%BUILD%\hwp-parser.jar"
set "WAR=%BUILD%\hwp-parser.war"
set "TOMCAT_JAR=%HERE%lib\tomcat\tomcat-embed-core-9.0.83.jar"
set "PORT=18090"
set "MODE=run"
if /i "%~1"=="war" (set "MODE=war") else (if not "%~1"=="" set "PORT=%~1")

where javac >nul 2>nul || (echo javac를 찾을 수 없습니다. JDK를 설치하거나 PATH에 넣어 주세요. & exit /b 1)

rem 서블릿을 빌드하려면 javax.servlet이 든 톰캣 jar가 필요하다. 없으면 로컬 Maven 저장소에서 가져온다.
if not exist "%TOMCAT_JAR%" (
  if exist "%USERPROFILE%\.m2\repository\org\apache\tomcat\embed\tomcat-embed-core\9.0.83\tomcat-embed-core-9.0.83.jar" (
    mkdir "%HERE%lib\tomcat" 2>nul
    copy /y "%USERPROFILE%\.m2\repository\org\apache\tomcat\embed\tomcat-embed-core\9.0.83\tomcat-embed-core-9.0.83.jar" "%TOMCAT_JAR%" >nul
  ) else (
    echo %TOMCAT_JAR% 가 없습니다. tomcat-embed-core-9.0.83.jar 를 lib\tomcat\ 에 넣어 주세요.
    exit /b 1
  )
)

echo [1/3] 파서 빌드...
if exist "%BUILD%\classes" rmdir /s /q "%BUILD%\classes"
mkdir "%BUILD%\classes" 2>nul
dir /s /b "%HERE%src\main\java\*.java" > "%BUILD%\sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -d "%BUILD%\classes" @"%BUILD%\sources.txt" || (echo 빌드 실패 & exit /b 1)
jar cfe "%JAR%" hwpparser.Main -C "%BUILD%\classes" . || (echo jar 만들기 실패 & exit /b 1)

echo [2/3] 웹(WAR) 빌드...
if exist "%BUILD%\web" rmdir /s /q "%BUILD%\web"
mkdir "%BUILD%\web\WEB-INF\classes" "%BUILD%\web\WEB-INF\lib" 2>nul
dir /s /b "%HERE%web\src\main\java\*.java" > "%BUILD%\web-sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -cp "%JAR%;%TOMCAT_JAR%" -d "%BUILD%\web\WEB-INF\classes" @"%BUILD%\web-sources.txt" || (echo 웹 빌드 실패 & exit /b 1)
xcopy /e /i /y /q "%HERE%web\WEB-INF" "%BUILD%\web\WEB-INF" >nul || (echo WEB-INF 복사 실패 & exit /b 1)
copy /y "%JAR%" "%BUILD%\web\WEB-INF\lib\" >nul
if exist "%WAR%" del "%WAR%"
jar cf "%WAR%" -C "%BUILD%\web" . || (echo WAR 만들기 실패 & exit /b 1)
echo     -^> %WAR%

if "%MODE%"=="war" (
  echo.
  echo WAR만 만들었습니다. 따로 설치한 톰캣 9에 올리려면:
  echo   copy "%WAR%" "%%CATALINA_HOME%%\webapps\hwp-parser.war"
  echo   %%CATALINA_HOME%%\bin\startup.bat
  echo   브라우저: http://localhost:8080/hwp-parser/
  exit /b 0
)

rem kordoc 엔진 폴더 찾기 (폴더 이름에 한글이 있어도 되게 와일드카드로)
if not defined KORDOC_HOME if exist "%HERE%tools\kordoc\node_modules\kordoc\dist\cli.js" set "KORDOC_HOME=%HERE%tools\kordoc"
if not defined KORDOC_HOME for /d %%d in ("%HERE%sample\*") do if exist "%%~d\engine\node_modules\kordoc\dist\cli.js" set "KORDOC_HOME=%%~d\engine"
if defined KORDOC_HOME (echo     원본 모양 엔진: %KORDOC_HOME%) else (echo     원본 모양 엔진 없음 - 글자·표 미리보기만)
echo [3/3] 톰캣 시작 (포트 %PORT%)...
if exist "%BUILD%\launcher" rmdir /s /q "%BUILD%\launcher"
mkdir "%BUILD%\launcher" 2>nul
javac -encoding UTF-8 --release 8 -nowarn -cp "%TOMCAT_JAR%" -d "%BUILD%\launcher" "%HERE%web\launcher\hwpparser\web\TomcatLauncher.java" || (echo 실행기 빌드 실패 & exit /b 1)
rem 지난번에 풀어 둔 WAR가 남아 있으면 새 WAR 대신 그게 올라갈 수 있어서 지운다
if exist "%BUILD%\tomcat" rmdir /s /q "%BUILD%\tomcat"
start "" cmd /c "timeout /t 5 >nul & start http://localhost:%PORT%/hwp-parser/"
java -Dfile.encoding=UTF-8 -Dhwp.results="%HERE%web-results" -Dkordoc.home="%KORDOC_HOME%" -cp "%BUILD%\launcher;%HERE%lib\tomcat\*" hwpparser.web.TomcatLauncher %PORT% "%WAR%" "%BUILD%\tomcat"
endlocal
