package hwpparser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 미리보기 결과를 브라우저로 볼 수 있는 HTML로. 문단·표에 서식(글자 모양·문단 모양·칸 테두리)을 CSS 클래스로 입힌다.
 * 그리는 방법은 sample/viewer-kit/python/app/hwpview.py의 render_html과 같다.
 */
public final class HtmlView {

    private HtmlView() {
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '&': sb.append("&amp;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&#x27;"); break;
                default: sb.append(ch);
            }
        }
        return sb.toString();
    }

    /** 실제로 쓰인 서식 번호(쓰인 것만 CSS로 넣는다). */
    private static final class Used {
        final TreeSet<Long> c = new TreeSet<>();
        final TreeSet<Long> p = new TreeSet<>();
        final TreeSet<Long> b = new TreeSet<>();
    }

    /** 문서 기본 모양(한글 기본: 10pt, 줄 간격 160%). 쪽은 A4 본문 너비쯤(720px). */
    private static final String DOC_CSS =
            ".page{max-width:720px;margin:0 auto;background:#fff;padding:48px 56px 64px;box-shadow:0 1px 6px rgba(0,0,0,.15);"
            + "font:10pt/1.6 'Malgun Gothic','맑은 고딕',sans-serif;color:#111;overflow-x:auto}"
            + ".page p{margin:0;white-space:pre-wrap;word-break:keep-all;overflow-wrap:anywhere;min-height:1em}"
            + ".page .tw{overflow-x:auto;margin:2px 0}"
            + ".page table{border-collapse:collapse;max-width:none}"
            + ".page td{border:1px solid #333;padding:2px 6px;vertical-align:top}"
            + ".page td.vm{vertical-align:middle}.page td.vb{vertical-align:bottom}"
            + ".page .note{color:#6b7280;margin:48px 0;text-align:center}";

    /**
     * 뷰어 창(iframe) 안에 넣는 미리보기 한 장: 안내문과 쪽만(파일 이름·링크 줄 없음). 스크립트가 없어서
     * CSP "default-src 'none'; style-src 'unsafe-inline'"로 내보낼 수 있다.
     */
    public static String document(Preview p) {
        String[] bc = bodyAndCss(p);
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>")
          .append("body{margin:0;background:#e9efed;color:#1d2330;font-family:'Malgun Gothic',sans-serif}")
          .append(".wrap{max-width:880px;margin:0 auto;padding:12px 16px 40px}")
          .append(".notice{font-size:12px;line-height:1.5;color:#92400e;background:#fff7e6;border:1px solid #fcd9a0;border-radius:6px;padding:6px 10px;margin-bottom:12px}")
          .append(DOC_CSS).append(bc[1])
          .append("</style></head><body><div class=\"wrap\">");
        if ("doc".equals(p.kind)) {
            sb.append("<div class=\"notice\">").append(esc(p.notice)).append("</div>")
              .append("<div class=\"page\">").append(bc[0]).append("</div>");
        } else {
            sb.append("<div class=\"page\"><p class=\"note\">이 파일은 화면에서 읽지 못했습니다(")
              .append(esc(String.valueOf(p.error))).append("). 다운로드해서 한글로 여세요.</p></div>");
        }
        return sb.append("</div></body></html>").toString();
    }

    /** [쪽 안 HTML, 서식 CSS]. */
    private static String[] bodyAndCss(Preview p) {
        Used used = new Used();
        String body = "";
        String docCss = "";
        if ("doc".equals(p.kind)) {
            body = p.blocks.isEmpty() ? "<p class=\"note\">글자가 없습니다(그림만 있는 문서일 수 있습니다).</p>" : blocks(p.blocks, used);
            if (p.truncated) {
                body += "<p class=\"note\">문서가 너무 길어 여기까지만 보입니다(블록 " + Limit.MAX_BLOCKS + "개 또는 글자 "
                        + Limit.MAX_CHARS + "자 상한). 나머지는 다운로드해서 확인하세요.</p>";
            }
            docCss = docCss(p.styles, used);
            // 쪽보다 넓은 표가 있으면 쪽을 그만큼 넓힌다(최대 1400px)
            int widest = 0;
            for (Block b : p.blocks) {
                if (b instanceof Table) {
                    widest = Math.max(widest, Css.px(rowWidth((Table) b)));
                }
            }
            if (widest > 720) {
                docCss += ".page{max-width:" + Math.min(widest + 8, 1400) + "px}.wrap{max-width:" + Math.min(widest + 160, 1560) + "px}";
            }
        }
        return new String[]{body, docCss};
    }

    public static String page(String title, Preview p) {
        String[] bc = bodyAndCss(p);
        String body = bc[0];
        String docCss = bc[1];
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
          .append("<title>").append(esc(title)).append(" - 미리보기</title><style>")
          .append("body{font-family:'Malgun Gothic','Apple SD Gothic Neo',sans-serif;margin:0;background:#e9efed;color:#1d2330}")
          .append(".wrap{max-width:880px;margin:0 auto;padding:24px 16px 40px}")
          .append(".head{display:flex;flex-wrap:wrap;gap:8px 16px;align-items:baseline;margin-bottom:12px}")
          .append("h1{font-size:20px;margin:0}.meta{color:#5d6677;font-size:13px}")
          .append(".notice{background:#fff7e0;border:1px solid #f0d58a;padding:8px 12px;border-radius:6px;font-size:13px;margin-bottom:12px}")
          .append(".warn{background:#fde8e8;border-color:#f2b3b3}")
          .append("a{color:#1f5fbf}")
          .append(DOC_CSS).append(docCss)
          .append("</style></head><body><div class=\"wrap\">");
        sb.append("<div class=\"head\"><h1>").append(esc(title)).append("</h1><span class=\"meta\">");
        if ("doc".equals(p.kind)) {
            int[] counts = new int[2];
            count(p.blocks, counts);
            sb.append("읽은 방법: ").append(esc(String.valueOf(p.parsedBy)))
              .append(" · 최상위 블록 ").append(p.blocks.size())
              .append(" · 문단 ").append(counts[0]).append(" · 표 ").append(counts[1]).append(" · ");
        }
        sb.append("<a href=\"preview.json\">preview.json</a> · <a href=\"text.txt\">text.txt</a> · <a href=\"text.json\">text.json</a> · <a href=\"../index.html\">목록</a></span></div>");
        if ("doc".equals(p.kind)) {
            sb.append("<div class=\"notice\">").append(esc(p.notice)).append("</div>");
            sb.append("<div class=\"page\">").append(body).append("</div>");
        } else {
            sb.append("<div class=\"notice warn\">미리보기를 만들 수 없습니다: ").append(esc(String.valueOf(p.error))).append("</div>");
        }
        return sb.append("</div></body></html>").toString();
    }

    private static void count(List<Block> blocks, int[] counts) {
        for (Block b : blocks) {
            if (b instanceof Paragraph) {
                counts[0]++;
            } else if (b instanceof Table) {
                counts[1]++;
                for (Cell c : ((Table) b).cells) {
                    count(c.blocks, counts);
                }
            }
        }
    }

    /** 쓰인 번호의 CSS 규칙만: span.c번호, p.p번호, td.b번호. */
    private static String docCss(Styles styles, Used used) {
        if (styles == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        rules(sb, "span.c", styles.c, used.c);
        rules(sb, ".page p.p", styles.p, used.p);
        rules(sb, ".page td.b", styles.b, used.b);
        return sb.toString();
    }

    private static void rules(StringBuilder sb, String sel, Map<Long, String> table, TreeSet<Long> used) {
        for (Long i : used) {
            String rule = table.get(i);
            if (rule != null && !rule.isEmpty()) {
                sb.append(sel).append(i).append('{').append(rule).append('}');
            }
        }
    }

    private static String blocks(List<Block> blocks, Used used) {
        List<String> out = new ArrayList<>();
        for (Block b : blocks) {
            if (b instanceof Paragraph) {
                out.add(paragraph((Paragraph) b, used));
            } else if (b instanceof Table) {
                out.add(table((Table) b, used));
            }
        }
        return String.join("\n", out);
    }

    private static String paragraph(Paragraph p, Used used) {
        String inner;
        if (p.runs == null) {
            inner = esc(p.text);
        } else {
            StringBuilder sb = new StringBuilder();
            for (Paragraph.Run r : p.runs) {
                if (r.cs != null) {
                    used.c.add(r.cs);
                    sb.append("<span class=\"c").append(r.cs).append("\">").append(esc(r.text)).append("</span>");
                } else {
                    sb.append(esc(r.text));
                }
            }
            inner = sb.length() > 0 ? sb.toString() : "&nbsp;";
        }
        if (p.ps != null) {
            used.p.add(p.ps);
            return "<p class=\"p" + p.ps + "\">" + inner + "</p>";
        }
        return "<p>" + inner + "</p>";
    }

    /** 첫 행 칸 너비의 합(HWPUNIT). 너비를 모르면 0. */
    private static long rowWidth(Table t) {
        long total = 0;
        for (Cell c : t.cells) {
            if (c.r == 0 && c.w != null) {
                total += c.w;
            }
        }
        return total;
    }

    /** 행마다 그 행에서 시작하는 칸만 열 순서대로. 병합으로 가려진 자리는 rowspan/colspan이 채운다. */
    private static String table(Table t, Used used) {
        Map<Integer, List<Cell>> rows = new TreeMap<>();
        int nrows = t.rows;
        for (Cell c : t.cells) {
            rows.computeIfAbsent(c.r, k -> new ArrayList<>()).add(c);
            nrows = Math.max(nrows, c.r + 1);
        }
        long total = rowWidth(t);
        StringBuilder sb = new StringBuilder("<div class=\"tw\"><table");
        if (total > 0) {
            sb.append(" style=\"width:").append(Css.px(total)).append("px\"");
        }
        sb.append('>');
        for (int r = 0; r < nrows; r++) {
            List<Cell> cells = rows.get(r);
            if (cells == null || cells.isEmpty()) {
                continue;
            }
            cells = new ArrayList<>(cells);
            Collections.sort(cells, (a, b) -> Integer.compare(a.c, b.c));
            sb.append("<tr>");
            for (Cell c : cells) {
                sb.append("<td");
                if (c.rs > 1) {
                    sb.append(" rowspan=\"").append(c.rs).append('"');
                }
                if (c.cs > 1) {
                    sb.append(" colspan=\"").append(c.cs).append('"');
                }
                List<String> cls = new ArrayList<>();
                if (c.bf != null && c.bf != 0) {
                    used.b.add(c.bf);
                    cls.add("b" + c.bf);
                }
                if ("middle".equals(c.va)) {
                    cls.add("vm");
                } else if ("bottom".equals(c.va)) {
                    cls.add("vb");
                }
                if (!cls.isEmpty()) {
                    sb.append(" class=\"").append(String.join(" ", cls)).append('"');
                }
                if (c.w != null && c.w != 0 && total > 0) {
                    sb.append(" style=\"width:").append(Css.px(c.w)).append("px\"");
                }
                sb.append('>').append(blocks(c.blocks, used)).append("</td>");
            }
            sb.append("</tr>");
        }
        return sb.append("</table></div>").toString();
    }
}
