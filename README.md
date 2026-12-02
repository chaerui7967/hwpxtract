# hwp_parser_java

챗봇(LLM-chatbot)의 **hwp/hwpx 파서를 Java로 옮긴 모듈**입니다. Python 쪽 다음 코드와 결과가 똑같이 나오게 옮겼습니다.

| Python (챗봇 ai-engine) | 하는 일 | Java (이 모듈) |
| :--- | :--- | :--- |
| `sample/viewer-kit/python/app/hwpview.py`의 `parse_hwp_preview` (챗봇 `build_preview`에 서식을 더한 것) | 미리보기: 문단과 표(병합 칸 포함)를 원래 순서대로, **기본 서식 포함** | `HwpParser.preview()` → `Hwp5Reader`, `HwpxReader`, `HwpmlReader` |
| `ingestion/loaders/hwp_loader.py`, `hwpx_loader.py`, `load_file` | 검색용 글자 뽑기: 쪽(구역)마다 글자 | `HwpParser.extractText()` |
| `olefile` 라이브러리 | hwp(OLE2 상자) 열기 | `CompoundFile` (직접 구현) |

- **외부 라이브러리가 없습니다.** JDK만 있으면 빌드하고 실행할 수 있어서 폐쇄망에서도 그대로 씁니다.
- **Java 8 이상**에서 돕니다(`--release 8`로 빌드).
- 스프링 같은 프레임워크에 묶이지 않은 순수 Java라서, 다른 프로젝트에 jar 하나만 넣어 쓸 수 있습니다.

## 실행해 보기

### Windows (cmd 또는 PowerShell)

```bat
cd E:\chae\hwp_parser_java
run.bat "D:\문서\보고서.hwp" "D:\문서\공고.hwpx"
run.bat D:\문서\자료폴더                 :: 폴더를 주면 안의 .hwp/.hwpx/.hwt/.hml을 하위 폴더까지 전부
run.bat --out D:\결과 D:\문서\자료폴더     :: 결과 폴더를 바꿀 때
```

`run.bat`은 다음 순서로 동작합니다.
1. `src/`를 `javac`로 빌드해서 `build/hwp-parser.jar`를 만듭니다. 매번 새로 빌드하는데 몇 초면 됩니다.
2. 파일마다 파싱해서 결과를 `out/`에 저장합니다. 화면에는 파일마다 한 줄씩 요약이 나옵니다.
3. 결과 목록 `out/index.html`을 브라우저로 엽니다.

### 리눅스 / 맥 / Git Bash

```sh
./run.sh 파일또는폴더...
```

### jar만 따로 쓸 때

```bat
java -Dfile.encoding=UTF-8 -jar build\hwp-parser.jar --out out 파일또는폴더...
```

## 톰캣에 올려 실행하기 (웹 화면)

같은 파서를 서블릿으로 감싸 WAR로 만들고 톰캣에 올립니다. 브라우저에서 파일을 올리면 파싱해서 결과를 저장하고 미리보기를 보여줍니다.

```bat
cd E:\chae\hwp_parser_java
run_tomcat.bat              :: 빌드 -> WAR -> 톰캣 9.0.83 시작 -> 브라우저로 http://localhost:18090/hwp-parser/
run_tomcat.bat 8080         :: 포트를 바꿀 때
run_tomcat.bat war          :: WAR만 만들기(build\hwp-parser.war)
```

- 멈출 때는 그 창에서 `Ctrl+C`를 누릅니다.
- 톰캣은 `lib\tomcat\tomcat-embed-core-9.0.83.jar`를 씁니다. 챗봇 Java 웹의 내장 톰캣과 같은 버전입니다.
  - jar가 없으면 로컬 Maven 저장소(`%USERPROFILE%\.m2`)에서 가져옵니다.
  - 폐쇄망에서는 이 jar 하나만 같이 옮기면 됩니다.
- 리눅스와 Git Bash에서는 `./run_tomcat.sh`를 씁니다.

| 주소 (`/hwp-parser` 아래) | 하는 일 |
| :--- | :--- |
| `GET /` | 올리기 화면, 올린 파일 목록, 뷰어 창 |
| `POST /upload` | 파일 올리기(여러 개 가능, 필드 이름 `file`). 파싱하고 저장한 뒤 목록에서 그 파일을 뷰어로 연다 |
| `GET /result/{id}/download` (`?inline=1`) | 원본 내려받기. `inline=1`이고 PDF면 브라우저 안에서 연다(PDF 뷰어가 이 주소를 읽음). `original`도 같음 |
| `GET /result/{id}/preview` (`?mode=simple`) | 한글 문서 미리보기 한 장. 아래 "첨부 뷰어" 참고 |
| `GET /result/{id}/preview.html` (`preview.json`, `text.json`, `text.txt`) | 저장된 파싱 결과 |
| `GET /pdfjs/viewer.html?file=...` | 내장 PDF 뷰어(pdf.js 6.5.438). 같은 서버 파일만 연다 |
| `POST /api/preview` | 파일 하나를 받아 저장하지 않고 JSON으로 바로 돌려준다: `{"file", "format", "preview"}` |

### 첨부 뷰어 (`sample\첨부뷰어_kit` 기능을 Java로)

목록의 **보기**를 누르면 뷰어 창이 열립니다. 킷의 Python 코드(`hwpview.py`, `kordocview.py`, `files.py`, `pdfjs.py`)는 쓰지 않고 전부 Java로 옮겼습니다.

| 형식 | 뷰어에서 |
| :--- | :--- |
| HWP·HWPX·HWX(전자결재) | **원본 모양**(kordoc: 그림·머리말·쪽 포함) → 안 되면 **글자·표·서식** 미리보기(이 모듈의 Java 파서). 위쪽 [글자·표만] ↔ [원본 모양] 버튼으로 바꿔 봄 |
| 한글 XML(.hml 등) | 글자·표·서식 미리보기(kordoc은 한글 XML을 못 그림) |
| PDF | 내장 PDF 뷰어(쪽 이동, 페이지 맞춤, 확대·축소, 찾기) |
| 그 밖 | 다운로드 |

- **원본 모양 엔진(kordoc):** Node.js로 도는 조판 엔진이라 Java로 옮기지 않고, Java에서 하위 프로세스로 부릅니다(`KordocRenderer`, 인자 배열, `KORDOC_OFFLINE=1`, 90초 제한).
  - `run_tomcat.bat`이 엔진 폴더를 알아서 찾습니다. `tools\kordoc`이 있으면 그것을, 없으면 `sample\첨부뷰어_kit\engine`을 씁니다. 다른 곳이면 `set KORDOC_HOME=D:\kordoc` 뒤 실행합니다.
  - 따로 설치한 톰캣이면 `-Dkordoc.home=폴더` 또는 `web.xml`의 `kordoc.home`을 줍니다. 폴더 안에 `node-v*-win-x64\node.exe`와 `node_modules\kordoc\dist\cli.js`가 있으면 됩니다.
  - 엔진이 없으면 원본 모양 없이 글자·표·서식 미리보기만 합니다(목록 위에 "엔진 없음"으로 표시).
  - 한 번 그린 문서는 `web-results\.preview-cache\<파일 SHA-256>_k<kordoc판>.html`로 저장해서 두 번째부터 바로 보여줍니다. 실패한 문서도 기록해서 다시 그리지 않습니다. 1GB를 넘으면 오래된 것부터 지웁니다. `preview.cache`로 위치를 바꿀 수 있습니다.
- **보안:** 미리보기 응답에 CSP를 붙입니다. kordoc 결과는 스크립트 없이 data: 그림만, 글자·표 미리보기는 인라인 스타일만 허용합니다. 다운로드 이름은 `filename*=UTF-8''`로 한글이 깨지지 않습니다.
- **HWX:** 앞쪽 1MB 안에서 HWP5(OLE2) 시작 표시를 찾아 그 뒤를 HWP로 읽습니다. 파싱(`preview.json`, `text.json`)도 됩니다.
- **실측(2026-12-01):** 원본 모양은 처음 0.9~1.8초(정기보고 hwp, 공고문 hwpx), 저장 뒤 20~40ms. PDF 145쪽 법령 문서 정상.

**저장 위치:** 기본은 `web-results\<올린시각-번호>\`입니다. 그 안에 올린 원본과 명령줄 실행 때와 같은 결과 파일 4개, 그리고 목록용 `meta.properties`가 저장됩니다. 결과 내용은 명령줄로 같은 파일을 돌린 것과 같고, `text.json`의 `source_path`만 다릅니다.

- 원본은 원래 이름 그대로 저장합니다. 리눅스에서 톰캣 로케일이 UTF-8이 아니면(systemd 서비스에 `LANG`이 없을 때 등) 한글 이름을 디스크에 못 쓰므로 `original.확장자`로 저장하고, 원래 이름은 `meta.properties`의 `file`에만 둡니다. 화면과 다운로드 이름은 그대로이고, `text.json`의 제목만 "original"이 됩니다. `LANG=C.UTF-8`로 띄우면 원래 이름으로 저장됩니다.
- **리눅스:** Rocky Linux 9.9 + 저장소 톰캣 9.0.123에서 확인했습니다. 리눅스용 엔진이 든 배포판(`hwp-parser-tomcat-linux-*.tar.gz`)의 `설치안내.md`에 dnf 톰캣 설정(`/etc/sysconfig/tomcat`), SELinux, 엔진 다시 만들기가 정리되어 있습니다.

### 따로 설치한 톰캣 9에 올릴 때

```bat
run_tomcat.bat war
copy build\hwp-parser.war %CATALINA_HOME%\webapps\hwp-parser.war
%CATALINA_HOME%\bin\startup.bat
```

- 브라우저 주소는 `http://localhost:8080/hwp-parser/`입니다.
- 결과 저장 폴더는 다음 중 하나로 정합니다.
  - `bin\setenv.bat`에 `set "CATALINA_OPTS=-Dhwp.results=D:\hwp-results"`를 넣는다.
  - WAR 안 `web.xml`의 `hwp.results` 값을 채운다.
  - 둘 다 없으면 톰캣 임시 폴더(`temp\hwp-results`)에 저장됩니다.
- **톰캣 9.x(javax.servlet)용입니다.** 톰캣 10 이상(jakarta.servlet)에서는 돌지 않습니다.

## 결과 파일: 파싱하면 무엇이 저장되나

파일마다 `out/<파일이름>/` 폴더가 생기고 그 안에 네 개가 저장됩니다.

| 파일 | 내용 | 챗봇에서는 |
| :--- | :--- | :--- |
| `preview.html` | 미리보기를 브라우저로 그린 것(문단, 병합 칸이 있는 표, 서식) | 출처 미리보기 창이 그리는 화면 |
| `preview.json` | 미리보기 데이터 | `GET /api/documents/{id}/preview` 응답의 `"preview"` 부분에 서식 키를 더한 것 (**저장하지 않고** 볼 때마다 만든다) |
| `text.json` | 검색용으로 뽑은 글자(쪽마다) | 로더 결과. 이 글자가 다음 단계에서 조각나서 **저장된다** |
| `text.txt` | `text.json`을 사람이 읽기 쉽게 | |

`out/index.html`에는 전체 파일 목록이 있습니다. 파일마다 형식, 읽은 방법, 블록과 표 개수, 검색 글자 수, 걸린 시간, 성공 여부가 나옵니다.

### preview.json 모양

```json
{
  "kind": "doc",
  "blocks": [
    {"type": "p", "text": "제목 본문", "ps": 3, "runs": [["제목 ", 7], ["본문", 2]]},
    {"type": "p", "text": "", "ps": 0, "runs": []},
    {"type": "table", "rows": 2, "cols": 3, "cells": [
      {"r": 0, "c": 0, "rs": 1, "cs": 2, "w": 21260, "bf": 4, "va": "middle", "blocks": [{"type": "p", "text": "두 칸 병합", "ps": 0, "runs": [["두 칸 병합", 2]]}]},
      {"r": 0, "c": 2, "rs": 2, "cs": 1, "w": 10630, "bf": 4, "va": "top", "blocks": [...]}
    ]}
  ],
  "css": {
    "c": {"2": "font-family:'함초롬바탕','Batang','바탕',serif;font-size:10pt", "7": "...;font-weight:700"},
    "p": {"0": "text-align:justify;line-height:1.60", "3": "text-align:center;margin-bottom:5pt"},
    "b": {"4": "border-left:1px solid #000000;...;background:#e6e6e6"}
  },
  "notice": "문단·표와 기본 서식(글자 모양·정렬·표 테두리)을 옮겨 보여 줍니다. ...",
  "truncated": false
}
```

- **서식:** 문단과 칸은 번호만 가지고, 실제 모양은 `css`에 CSS 글자로 들어 있습니다.
  - `ps`: 문단 모양 번호 → `css.p` (정렬, 왼쪽·오른쪽 여백, 들여쓰기/내어쓰기, 문단 위·아래 간격, 줄 간격)
  - `runs`: `[글자, 글자 모양 번호]` 구간들 → `css.c` (글꼴, 크기, 굵게·기울임·밑줄·취소선, 위/아래 첨자, 글자색, 음영)
  - 칸의 `w`(너비, HWPUNIT = 1/7200인치), `bf`(테두리/배경 번호 → `css.b`, 0이면 없음), `va`(세로 정렬 top/middle/bottom)
  - `text`는 `runs`의 글자를 이어 붙인 것과 같습니다. 서식이 필요 없으면 지금처럼 `text`만 쓰면 됩니다.
- 빈 줄(글자 없는 문단)도 `text: ""`로 들어갑니다(연달아 여러 줄은 하나로). 문단 앞 빈칸(들여쓰기)도 지우지 않습니다.
- 전용 파서가 실패해 검색용 글자로 보여줄 때는 서식이 없습니다(`ps`, `runs`, `css` 없음).
- `r`, `c`: 칸의 행과 열 번호(0부터)입니다.
- `rs`, `cs`: 병합으로 차지하는 행 수와 열 수입니다.
- 병합된 칸은 하나만 들어 있습니다.
- 칸 안에 표가 또 들어갈 수 있습니다.
- `truncated`가 true면 상한에 걸려 뒤가 잘린 것입니다. 상한은 최상위 블록 3000개, 글자 30만 자입니다.
- 읽을 수 없는 파일은 `{"kind": "unsupported", "ext": "hwp", "error": "이유"}`로 나옵니다.

### text.json 모양과 저장 흐름

```json
{
  "pages": [{"page_content": "섹션 0의 글자...", "metadata": {"page": 1}}],
  "doc_meta": {"title": "보고서", "source_path": "...", "source_type": "hwp", "published_date": null}
}
```

챗봇은 문서를 올리거나 폴더를 동기화할 때 이 결과를 다음 순서로 저장합니다. 이 모듈이 하는 일은 **1번까지**입니다.

1. **글자 뽑기** (이 모듈의 `extractText`, Python `load_file`)
2. 정리 → 조각 나누기: 800자씩, 100자 겹침, 법령은 조문 단위 (`ingestion/preprocess.py`)
3. 임베딩 → 벡터DB(FAISS 또는 Chroma)에 저장하고, 조각 글자는 DB 표 `document_chunks`에 저장

- **검색용 글자와 미리보기는 일부러 다르게 뽑습니다.** 검색용 hwp 로더는 표 칸 경계를 신경 쓰지 않고 글자만 이어 붙입니다. 그래서 가끔 컨트롤 정보가 한자처럼 섞이기도 합니다.
- 이 모듈은 이런 동작까지 Python과 **똑같이** 맞췄습니다. Java로 뽑아도 지금 DB에 저장된 것과 같은 글자가 나와야 하기 때문입니다.

## Java 코드에서 쓰기

```java
import hwpparser.*;
import java.io.File;

Preview p = HwpParser.preview(new File("보고서.hwp"));
if ("doc".equals(p.kind)) {
    for (Block b : p.blocks) {
        if (b instanceof Paragraph) System.out.println(((Paragraph) b).text);
        if (b instanceof Table) System.out.println("표 " + ((Table) b).rows + "x" + ((Table) b).cols);
    }
}
String json = p.toJson(false);                 // 챗봇 미리보기 API 모양 + 서식(ps, runs, css)
String html = HtmlView.page("보고서.hwp", p);  // 서식을 입힌 미리보기 HTML 한 장

ExtractedText t = HwpParser.extractText(new File("공고.hwpx"));
for (TextPage page : t.pages) System.out.println(page.page + ": " + page.text.length() + "자");

HwpParser.Format f = HwpParser.detect(new File("x.hwp"));   // HWP5 / ZIP / PDF / HWPML / UNKNOWN
```

## 파일 구성

```
src/main/java/hwpparser/
  HwpParser.java     진입점: preview(), extractText(), detect()
  Hwp5Reader.java    .hwp(HWP5): 섹션 압축 풀기, 레코드 읽기, 표·칸 구조 맞추기, 검색용 글자
  HwpxReader.java    .hwpx: zip 안 Contents/sectionN.xml·header.xml 읽기, 문단·표·서식, 검색용 글자
  HwpmlReader.java   한글 XML(.hml, 이름만 .hwp인 것): HEAD 서식·BODY 문단·표, 검색용 글자
  Css.java, Styles.java  한글 서식 값 -> CSS, 문서 서식표
  CompoundFile.java  OLE2 복합 문서 읽기(olefile 대신)
  Preview, Block, Paragraph, Table, Cell     미리보기 결과
  ExtractedText, TextPage                    검색용 글자 결과
  ResultWriter.java  파일 하나 파싱 -> 결과 파일 4개 저장 (명령줄과 웹이 같이 씀)
  Limit, Text, Json, HtmlView, Main          상한, 글자 정리, JSON, HTML, 명령줄 실행
web/
  src/main/java/hwpparser/web/ParserServlet.java   톰캣에서 도는 서블릿(올리기·결과·API·뷰어·다운로드·PDF 뷰어 파일)
  src/main/java/hwpparser/web/KordocRenderer.java  kordoc 원본 모양 렌더 호출(엔진 찾기, 캐시, 잠금, 시간 제한)
  WEB-INF/web.xml                                  WAR 설정(주소 연결, 업로드 크기 100MB, kordoc.home, preview.cache)
  WEB-INF/viewer/                                  뷰어 창 viewer.js·viewer.css, PDF 뷰어 pdfjs_viewer.html, pdf.js 묶음 pdfjs.zip
  launcher/hwpparser/web/TomcatLauncher.java       톰캣을 띄우고 WAR를 올리는 실행기(WAR에는 안 들어감)
lib/tomcat/tomcat-embed-core-9.0.83.jar            톰캣(서블릿 빌드와 실행에 씀)
tools/compare_with_python.py   검색용 글자가 챗봇 Python 로더와 같은지 비교
tools/compare_with_hwpview.py  미리보기(서식 포함)가 hwpview.py와 같은지 비교
run.bat / run.sh               빌드 + 명령줄 실행
run_tomcat.bat / run_tomcat.sh 빌드 + WAR + 톰캣 실행
```

## Python과 같은지 확인하기

```bat
run.bat 파일들...
:: 검색용 글자(text.json) -- 챗봇 로더와
cd E:\chae\LLM-chatbot\ai-engine
..\.venv\Scripts\python.exe E:\chae\hwp_parser_java\tools\compare_with_python.py E:\chae\hwp_parser_java\out 파일들...
:: 미리보기(preview.json, 서식 포함) -- hwpview.py와 (olefile 있는 파이썬이면 어디서든)
E:\chae\LLM-chatbot\.venv\Scripts\python.exe E:\chae\hwp_parser_java\tools\compare_with_hwpview.py E:\chae\hwp_parser_java\out 파일들...
```

- 챗봇 파일은 읽기만 합니다.
- 파일마다 "같음" 또는 "다름"이 나오고, 다르면 어디가 다른지 보여줍니다.
- **미리보기는 챗봇 `build_preview`와 이제 다릅니다.** 서식 키(`ps`, `runs`, `css`, 칸의 `w`·`bf`·`va`)가 붙고, 빈 줄과 문단 앞 빈칸을 남기기 때문입니다. 기준은 같은 구조에 서식을 더한 `hwpview.py`입니다.
- **확인 결과 (2026-12-01):**
  - 검색 글자: hwp 5개와 hwpx 3개 모두 챗봇 Python과 똑같습니다(서식 작업 뒤에도 그대로).
  - 미리보기: hwp 5개, hwpx 4개, 한글 XML 시험 파일 1개, 모두 10개가 `hwpview.py`와 서식표까지 똑같습니다. 실제 보도자료, 공고문, 정기보고 서식(표 51개짜리 포함)이 들어 있습니다.

## 하는 일과 안 하는 일

- **하는 일:**
  - 문단과 표(병합 칸, 표 안의 표) 뽑기
  - 머리말·꼬리말(결재란) 빼기
  - 표 캡션 때문에 표가 풀리던 문제 처리
  - 깨진 한자 막기
  - 확장자는 .hwp인데 실제로는 hwpx(zip)인 파일 처리
  - 전용 파서가 실패하면 검색용 글자로라도 보여주기(Python과 같음)
  - 기본 서식: 글꼴·크기·굵게·기울임·밑줄·취소선·첨자·글자색·음영, 정렬·여백·들여쓰기·문단 간격·줄 간격, 표 칸 너비·테두리·배경·세로 정렬
  - 한글 전용 문자(PUA 기호)를 비슷한 모양 문자로 바꾸기
  - 한글 XML 문서(HWPML, `.hml`이나 이름만 .hwp인 것) 읽기
  - 전자결재 문서(.hwx, 핸디소프트) 읽기
  - 웹 화면의 첨부 뷰어(원본 모양·글자·표·PDF)
- **안 하는 일:**
  - 그림, 도형 위치, 머리말·꼬리말, 쪽 나눔·쪽 모양(원본과 똑같은 지면이 필요하면 viewer-kit의 kordoc 렌더)
  - 배포용·암호 문서(미리보기에서 "암호가 걸린 문서" 등으로 알려 줍니다)
  - docx, xlsx, pdf
- **한글 XML은 실제 파일로 시험하지 못했습니다.** 표본에 없어서 구조를 맞춘 시험 파일로만 확인했습니다(hwpview.py와 결과 같음).
- **아직 실제 파일로 시험하지 못한 경로:** 전용 파서가 실패해서 검색용 글자로 넘어가는 경로, 상한에 걸려 잘리는 경로입니다. 이런 파일이 표본에 없었습니다. 코드는 Python과 같은 순서로 옮겼습니다.

## 라이선스

- 이 저장소의 코드: [MIT](LICENSE)
- 함께 들어 있는 것:
  - `lib/tomcat/tomcat-embed-core-9.0.83.jar`: Apache Tomcat, Apache-2.0
  - `web/WEB-INF/viewer/pdfjs.zip`: Mozilla pdf.js 6.5.438, Apache-2.0. zip 안에 LICENSE가 있습니다.
- 원본 모양 미리보기 엔진 kordoc(MIT)과 Node.js는 저장소에 넣지 않았습니다. 배포 압축에만 들어 있습니다.
- `sample/`(첨부뷰어 킷, Python 참고 구현)도 저장소에 없습니다. `tools/compare_with_hwpview.py`를 쓰려면 킷의 `hwpview.py`를 `sample/viewer-kit/python/app/`에 두어야 합니다.
