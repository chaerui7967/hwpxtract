"""
Java 파서의 검색용 글자(out/<파일>/text.json)가 챗봇 Python 로더와 똑같은지 비교한다.
미리보기(preview.json)는 서식을 더하면서 챗봇 미리보기와 일부러 달라졌다 -- compare_with_hwpview.py 로 비교한다.

    1) run.bat 로 파일들을 먼저 파싱해 둔다(out/ 에 결과가 생김)
    2) 챗봇 프로젝트의 파이썬으로 이 스크립트를 실행한다(챗봇 파일은 읽기만 함):
       cd <챗봇>/ai-engine
       ../.venv/Scripts/python.exe <이 폴더>/tools/compare_with_python.py <out 폴더> 파일1 파일2 ...
       (파일 목록 대신 "@목록.txt"를 주면 그 파일의 줄마다 경로)

검색용 글자(ingestion/loaders.load_file)를 비교하고, 다르면 처음 40줄의 차이를 보여준다.
"""
import difflib
import json
import os
import re
import sys

sys.path.insert(0, os.getcwd())   # 챗봇 ai-engine 폴더에서 실행

if len(sys.argv) < 3:
    sys.exit(__doc__)

from ingestion.loaders import load_file               # noqa: E402

OUT = sys.argv[1]
files = []
for a in sys.argv[2:]:
    if a.startswith("@"):
        files += [l.strip().lstrip("﻿") for l in open(a[1:], encoding="utf-8") if l.strip()]
    else:
        files.append(a)


def show_diff(python_value, java_value):
    a = json.dumps(python_value, ensure_ascii=False, indent=1).splitlines(True)
    b = json.dumps(java_value, ensure_ascii=False, indent=1).splitlines(True)
    print("".join(list(difflib.unified_diff(a, b, "python", "java"))[:40]))


bad = 0
for f in files:
    name = re.sub(r'[\\/:*?"<>|]', "_", os.path.basename(f))   # Main.java folderName과 같게(이름이 겹치면 " (2)"가 붙음)
    d = os.path.join(OUT, name)
    java_text = json.load(open(os.path.join(d, "text.json"), encoding="utf-8"))

    loaded = load_file(f)
    py_text = {"pages": [{"page_content": p.page_content, "metadata": {"page": p.metadata.get("page")}} for p in loaded["pages"]],
               "source_type": loaded["doc_meta"]["source_type"], "title": loaded["doc_meta"]["title"]}
    java_text = {"pages": java_text.get("pages"), "source_type": java_text.get("doc_meta", {}).get("source_type"),
                 "title": java_text.get("doc_meta", {}).get("title")}

    same_text = java_text == py_text
    if not same_text:
        bad += 1
    print("같음" if same_text else "다름", os.path.basename(f))
    if not same_text:
        show_diff(py_text, java_text)

print(f"\n{len(files)}개 중 다른 파일 {bad}개")
sys.exit(1 if bad else 0)
