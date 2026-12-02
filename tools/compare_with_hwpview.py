"""
Java 미리보기(out/<파일>/preview.json)가 서식 미리보기 참고 구현 sample/viewer-kit/python/app/hwpview.py 의
parse_hwp_preview 결과와 똑같은지 비교한다(문단·표·서식표 css·truncated·notice 전부).

    1) run.bat 으로 파일들을 먼저 파싱해 둔다(out/ 에 결과가 생김)
    2) olefile 이 있는 파이썬으로 실행한다(챗봇 venv 등):
       python tools/compare_with_hwpview.py <out 폴더> 파일1 파일2 ...
       (파일 목록 대신 "@목록.txt"를 주면 그 파일의 줄마다 경로)

다르면 처음 40줄의 차이를 보여준다. 검색용 글자(text.json)는 챗봇 로더와 비교하는 compare_with_python.py 로 본다.
"""
import difflib
import importlib.util
import json
import os
import re
import sys

if len(sys.argv) < 3:
    sys.exit(__doc__)

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location(
    "hwpview", os.path.join(HERE, "..", "sample", "viewer-kit", "python", "app", "hwpview.py"))
hwpview = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hwpview)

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
    print("".join(list(difflib.unified_diff(a, b, "hwpview.py", "java"))[:40]))


bad = 0
for f in files:
    name = re.sub(r'[\\/:*?"<>|]', "_", os.path.basename(f))   # Main.java folderName과 같게
    java = json.load(open(os.path.join(OUT, name, "preview.json"), encoding="utf-8"))
    try:
        py = json.loads(json.dumps(hwpview.parse_hwp_preview(f), ensure_ascii=False))   # 숫자 키 -> 글자 키
    except Exception as e:   # noqa: BLE001
        py = {"kind": "error", "error": f"{type(e).__name__}: {e}"}
    same = java == py
    if not same:
        bad += 1
    print("같음" if same else "다름", os.path.basename(f))
    if not same:
        show_diff(py, java)

print(f"\n{len(files)}개 중 다른 파일 {bad}개")
sys.exit(1 if bad else 0)
