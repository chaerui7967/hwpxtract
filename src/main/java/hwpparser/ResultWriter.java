package hwpparser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * 파일 하나를 파싱해서 결과 폴더에 저장한다. 명령줄(Main)과 웹(톰캣 서블릿)이 같이 쓴다.
 *
 * 폴더 안에 저장되는 것:
 * <ul>
 *   <li>preview.html -- 브라우저로 보는 미리보기(문단·표)</li>
 *   <li>preview.json -- 미리보기 데이터(챗봇 미리보기 API의 "preview"와 같은 모양)</li>
 *   <li>text.json    -- 검색용으로 뽑은 글자(챗봇이 조각으로 나눠 벡터DB·DB에 저장하기 전 단계)</li>
 *   <li>text.txt     -- text.json을 사람이 읽기 쉽게</li>
 * </ul>
 */
public final class ResultWriter {

    private ResultWriter() {
    }

    /** 파일 하나의 처리 결과 요약(목록 화면과 콘솔 출력용). */
    public static final class Summary {
        public HwpParser.Format format;
        public String status;
        public String parsedBy = "-";
        public int blocks;
        public int tables;
        public String textInfo = "-";
        public long ms;
        public boolean ok;
    }

    public static Summary write(File src, File dir) throws IOException {
        Files.createDirectories(dir.toPath());
        Summary s = new Summary();
        long t0 = System.nanoTime();
        s.format = HwpParser.detect(src);
        try {
            Preview p = HwpParser.preview(src);
            write(new File(dir, "preview.json"), p.toJson(true));
            write(new File(dir, "preview.html"), HtmlView.page(src.getName(), p));
            if ("doc".equals(p.kind)) {
                s.parsedBy = p.parsedBy;
                s.blocks = p.blocks.size();
                for (Block b : p.blocks) {
                    if (b instanceof Table) {
                        s.tables++;
                    }
                }
            }
            try {
                ExtractedText t = HwpParser.extractText(src);
                write(new File(dir, "text.json"), t.toJson(true));
                write(new File(dir, "text.txt"), textReport(t));
                int chars = 0;
                for (TextPage tp : t.pages) {
                    chars += tp.text.codePointCount(0, tp.text.length());
                }
                s.textInfo = String.format(Locale.ROOT, "%,d자/%d쪽", chars, t.pages.size());
            } catch (Exception e) {
                write(new File(dir, "text.txt"), "검색용 글자를 뽑지 못했습니다: " + e.getMessage() + "\n");
                write(new File(dir, "text.json"), "{\"error\": " + Json.quote(String.valueOf(e.getMessage())) + "}\n");
                s.textInfo = "실패";
            }
            if ("doc".equals(p.kind)) {
                s.status = "성공";
                s.ok = true;
            } else {
                s.status = "미지원: " + p.error;
            }
        } catch (Exception e) {
            s.status = "오류: " + e;
        }
        s.ms = (System.nanoTime() - t0) / 1_000_000;
        return s;
    }

    /** 목록 표의 한 줄. href는 결과 폴더로 가는 상대 경로(끝에 / 없이). */
    public static String indexRow(String href, String fileName, Summary s) {
        String h = HtmlView.esc(href);
        return "<tr><td><a href=\"" + h + "/preview.html\">" + HtmlView.esc(fileName) + "</a></td><td>" + s.format
                + "</td><td>" + HtmlView.esc(s.parsedBy) + "</td><td class=\"n\">" + s.blocks + "</td><td class=\"n\">"
                + s.tables + "</td><td class=\"n\"><a href=\"" + h + "/text.txt\">" + HtmlView.esc(s.textInfo)
                + "</a></td><td class=\"n\">" + s.ms + "ms</td><td" + (s.ok ? ">" : " class=\"err\">")
                + HtmlView.esc(s.status) + "</td></tr>";
    }

    public static final String INDEX_STYLE = "body{font-family:'Malgun Gothic',sans-serif;margin:24px;color:#1d2330}"
            + "table{border-collapse:collapse}th,td{border-bottom:1px solid #dde1e8;padding:6px 10px;text-align:left;font-size:14px}"
            + "th{color:#5d6677}td.n{text-align:right;font-variant-numeric:tabular-nums}.err{color:#b42318}";

    public static final String INDEX_HEADER = "<table><tr><th>파일</th><th>형식</th><th>읽은 방법</th><th>블록</th><th>표</th>"
            + "<th>검색 글자(쪽)</th><th>시간</th><th>결과</th></tr>";

    static String textReport(ExtractedText t) {
        StringBuilder sb = new StringBuilder();
        sb.append("검색용으로 뽑은 글자 (source_type=").append(t.sourceType).append(", 쪽 ").append(t.pages.size()).append("개)\n");
        sb.append("챗봇은 이 글자를 정리한 뒤 800자 조각(100자 겹침, 법령은 조문 단위)으로 나눠 임베딩하고,\n");
        sb.append("벡터DB(FAISS/Chroma)와 DB 표 document_chunks에 저장한다. 조각 나누기부터는 이 모듈이 아니라 Python 쪽 일이다.\n");
        for (TextPage p : t.pages) {
            int chars = p.text.codePointCount(0, p.text.length());
            sb.append("\n========== page ").append(p.page).append(" (").append(chars).append("자) ==========\n");
            sb.append(p.text).append('\n');
        }
        if (t.pages.isEmpty()) {
            sb.append("\n(글자 없음 -- 그림만 있는 문서일 수 있음)\n");
        }
        return sb.toString();
    }

    public static void write(File f, String s) throws IOException {
        Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
    }
}
