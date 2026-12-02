package hwpparser;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * 한글 XML(HWPML 2.x, 보통 .hml) 읽기. 법제처에서 받은 '.hwp'가 실제로 이 형식인 경우가 많다.
 * sample/viewer-kit/python/app/hwpview.py의 _hwpml_*를 옮겼다.
 *
 * <p>구조: &lt;HWPML&gt; 아래 &lt;HEAD&gt;(글꼴·CHARSHAPE·PARASHAPE·BORDERFILL)와 &lt;BODY&gt;&lt;SECTION&gt;&lt;P&gt;...
 * 문단 &lt;P ParaShape&gt; 안에 &lt;TEXT CharShape&gt;, 그 안에 글자 &lt;CHAR&gt;, 표 &lt;TABLE&gt; 등이 온다.
 */
public final class HwpmlReader {

    /** 문서 크기 상한(XML 하나라 통째로 읽는다). */
    static final long MAX_XML = 40_000_000L;

    /** 문단 안에서 건너뛰는 컨트롤(구역·단 설정, 머리말/꼬리말, 그림 등). */
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            "SECDEF", "COLDEF", "HEADER", "FOOTER", "PAGEHIDING", "PAGENUMCTRL", "AUTONUM", "NEWNUM", "FIELDBEGIN",
            "FIELDEND", "BOOKMARK", "PICTURE", "CONTAINER", "EQUATION", "OLE"));

    private HwpmlReader() {
    }

    static Element root(File file) throws IOException {
        if (file.length() > MAX_XML) {
            throw new IOException("문서가 너무 큽니다.");
        }
        try {
            return HwpxReader.builder().parse(file).getDocumentElement();
        } catch (org.xml.sax.SAXException e) {
            throw new IOException("한글 XML을 읽을 수 없습니다: " + e.getMessage(), e);
        }
    }

    private static String name(Node n) {
        return HwpxReader.local(n);
    }

    /** 바로 아래 자식 중 이름이 name인 요소들. */
    private static List<Element> all(Element e, String name) {
        List<Element> out = new ArrayList<>();
        for (Element c : HwpxReader.children(e)) {
            if (name.equals(name(c))) {
                out.add(c);
            }
        }
        return out;
    }

    /** 자기 자신 포함, 깊이 상관없이 이름이 name인 요소들(문서 순서) -- ElementTree iter(name). */
    private static List<Element> deep(Element e, String name) {
        List<Element> every = new ArrayList<>();
        HwpxReader.iterAll(e, every);
        List<Element> out = new ArrayList<>();
        for (Element c : every) {
            if (name.equals(name(c))) {
                out.add(c);
            }
        }
        return out;
    }

    private static String attr(Element e, String name) {
        return HwpxReader.attr(e, name);
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    // ── 미리보기 ─────────────────────────────────────────────────────

    static List<Block> previewBlocks(File file, Limit limit, Styles styles) throws IOException {
        Element root = root(file);
        Element head = HwpxReader.child(root, "HEAD");
        if (head != null) {
            header(head, styles);
        }
        List<Block> body = new ArrayList<>();
        Element bd = HwpxReader.child(root, "BODY");
        if (bd != null) {
            for (Element sec : deep(bd, "SECTION")) {
                for (Element p : all(sec, "P")) {
                    paragraph(p, body, limit, true);
                    if (limit.truncated) {
                        return body;
                    }
                }
            }
        }
        return body;
    }

    /** HEAD의 글꼴·CHARSHAPE·PARASHAPE·BORDERFILL -> CSS. 색은 10진수 COLORREF. */
    static void header(Element head, Styles css) {
        Map<String, String> faces = new HashMap<>();
        for (Element ff : deep(head, "FONTFACE")) {
            if ("hangul".equals(lower(attr(ff, "Lang")))) {
                for (Element f : deep(ff, "FONT")) {
                    faces.put(f.getAttribute("Id"), f.getAttribute("Name"));
                }
            }
        }
        for (Element el : deep(head, "CHARSHAPE")) {
            Element fid = HwpxReader.child(el, "FONTID");
            Element rel = HwpxReader.child(el, "RELSIZE");
            Element ul = HwpxReader.child(el, "UNDERLINE");
            Element so = HwpxReader.child(el, "STRIKEOUT");
            double size = Css.num(attr(el, "Height"), 1000) / 100.0
                    * (rel != null ? Css.num(attr(rel, "Hangul"), 100) : 100) / 100;
            css.c.put(Css.num(attr(el, "Id"), 0), Css.charCss(
                    Css.round(size, 1), fid != null ? faces.get(fid.getAttribute("Hangul")) : null,
                    HwpxReader.child(el, "BOLD") != null, HwpxReader.child(el, "ITALIC") != null,
                    ul != null && HwpxReader.notNone(attr(ul, "Type")), so != null && HwpxReader.notNone(attr(so, "Type")),
                    Css.colorref(attr(el, "TextColor")), Css.colorref(attr(el, "ShadeColor")),
                    HwpxReader.child(el, "SUPERSCRIPT") != null, HwpxReader.child(el, "SUBSCRIPT") != null));
        }
        for (Element el : deep(head, "PARASHAPE")) {
            Element mg = HwpxReader.child(el, "PARAMARGIN");
            Long pct = null;
            if (mg != null) {
                String type = attr(mg, "LineSpacingType");
                if ("percent".equals(lower(type == null || type.isEmpty() ? "Percent" : type))) {
                    pct = Css.num(attr(mg, "LineSpacing"), 0);
                }
            }
            css.p.put(Css.num(attr(el, "Id"), 0), Css.paraCss(attr(el, "Align"),
                    Css.pt(margin(mg, "Left")), Css.pt(margin(mg, "Right")), Css.pt(margin(mg, "Indent")),
                    Css.pt(margin(mg, "Prev")), Css.pt(margin(mg, "Next")), pct));
        }
        for (Element el : deep(head, "BORDERFILL")) {
            String[] names = {"LEFTBORDER", "RIGHTBORDER", "TOPBORDER", "BOTTOMBORDER"};
            Css.Side[] sides = new Css.Side[4];
            for (int k = 0; k < 4; k++) {
                Element s = HwpxReader.child(el, names[k]);
                sides[k] = s == null ? new Css.Side("none", 0.1, null)
                        : new Css.Side(Css.stroke(attr(s, "Type")), Css.mm(attr(s, "Width")), Css.colorref(attr(s, "Color")));
            }
            Element fb = HwpxReader.child(el, "FILLBRUSH");
            Element wb = fb != null ? HwpxReader.child(fb, "WINDOWBRUSH") : null;
            css.b.put(Css.num(attr(el, "Id"), 0), Css.borderCss(sides, wb != null ? Css.colorref(attr(wb, "FaceColor")) : null));
        }
    }

    private static long margin(Element mg, String key) {
        return mg == null ? 0 : Css.num(attr(mg, key), 0);
    }

    private static void add(Paragraph.Runs runs, String text, long cs) {
        if (text != null && !text.isEmpty()) {
            runs.add(Text.fixSymbols(text), cs);
        }
    }

    private static void paragraph(Element p, List<Block> out, Limit limit, boolean top) {
        long ps = Css.num(attr(p, "ParaShape"), 0);
        Paragraph.Runs runs = new Paragraph.Runs();
        boolean hadObj = false;
        for (Element t : all(p, "TEXT")) {
            long cs = Css.num(attr(t, "CharShape"), 0);
            for (Element item : HwpxReader.children(t)) {
                String n = name(item);
                if ("CHAR".equals(n)) {
                    // 글자 사이 <TAB/>, <LINEBREAK/> 등: 글자 조각마다 따로 넣는다(Python text/tail과 같게)
                    StringBuilder seg = new StringBuilder();
                    for (Node c = item.getFirstChild(); c != null; c = c.getNextSibling()) {
                        short type = c.getNodeType();
                        if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                            seg.append(c.getNodeValue());
                        } else if (type == Node.ELEMENT_NODE) {
                            add(runs, seg.toString(), cs);
                            seg.setLength(0);
                            String cn = name(c);
                            if ("TAB".equals(cn)) {
                                add(runs, " ", cs);
                            } else if ("LINEBREAK".equals(cn)) {
                                add(runs, "\n", cs);
                            }
                        }
                    }
                    add(runs, seg.toString(), cs);
                } else if ("TABLE".equals(n)) {
                    HwpxReader.emitPara(out, runs, ps, limit, top, false);
                    hadObj = true;
                    Table table = table(item, limit);
                    if (!top || limit.topBlock()) {
                        out.add(table);
                    }
                } else if (SKIP.contains(n)) {
                    continue;
                } else {
                    // 글상자·각주 등 안의 문단(PARALIST/P)은 본문 흐름에 넣는다(처음 나오는 PARALIST 하나)
                    List<Element> lists = deep(item, "PARALIST");
                    if (!lists.isEmpty()) {
                        for (Element inner : all(lists.get(0), "P")) {
                            HwpxReader.emitPara(out, runs, ps, limit, top, false);
                            hadObj = true;
                            paragraph(inner, out, limit, top);
                        }
                    }
                }
            }
        }
        HwpxReader.emitPara(out, runs, ps, limit, top, !hadObj);
    }

    private static Table table(Element tbl, Limit limit) {
        Table table = new Table((int) Css.num(attr(tbl, "RowCount"), 0), (int) Css.num(attr(tbl, "ColCount"), 0));
        for (Element row : all(tbl, "ROW")) {
            for (Element c : all(row, "CELL")) {
                Cell cell = new Cell();
                cell.r = (int) Css.num(attr(c, "RowAddr"), 0);
                cell.c = (int) Css.num(attr(c, "ColAddr"), 0);
                cell.rs = (int) Math.max(Css.num(attr(c, "RowSpan"), 1), 1);
                cell.cs = (int) Math.max(Css.num(attr(c, "ColSpan"), 1), 1);
                cell.w = Css.num(attr(c, "Width"), 0);
                cell.bf = Css.num(attr(c, "BorderFill"), 0);
                Element pl = HwpxReader.child(c, "PARALIST");
                if (pl != null) {
                    String va = lower(attr(pl, "VertAlign"));
                    cell.va = "center".equals(va) ? "middle" : "bottom".equals(va) ? "bottom" : "top";
                    for (Element p : all(pl, "P")) {
                        paragraph(p, cell.blocks, limit, false);
                    }
                }
                table.cells.add(cell);
            }
        }
        return table;
    }

    // ── 검색용 글자 ──────────────────────────────────────────────────

    /**
     * 구역(SECTION)마다 글자. 표 칸 문단과 감싸는 문단이 겹치지 않게 안에 다른 P가 없는 문단만 쓴다
     * (HWPX 로더와 같은 방식). 탭은 빈칸, 줄 바꿈은 줄 바꿈으로.
     */
    static List<TextPage> textPages(File file) throws IOException {
        Element root = root(file);
        List<TextPage> pages = new ArrayList<>();
        Element bd = HwpxReader.child(root, "BODY");
        if (bd == null) {
            return pages;
        }
        int no = 0;
        for (Element sec : deep(bd, "SECTION")) {
            no++;
            List<String> paragraphs = new ArrayList<>();
            for (Element p : deep(sec, "P")) {
                if (deep(p, "P").size() > 1) {
                    continue;   // 안에 다른 문단(표 칸 등)이 있다
                }
                StringBuilder sb = new StringBuilder();
                for (Element ch : deep(p, "CHAR")) {
                    for (Node c = ch.getFirstChild(); c != null; c = c.getNextSibling()) {
                        short type = c.getNodeType();
                        if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                            sb.append(c.getNodeValue());
                        } else if ("TAB".equals(name(c))) {
                            sb.append(' ');
                        } else if ("LINEBREAK".equals(name(c))) {
                            sb.append('\n');
                        }
                    }
                }
                if (sb.length() > 0) {
                    paragraphs.add(sb.toString());
                }
            }
            String text = String.join("\n", paragraphs);
            if (!Text.pyStrip(text).isEmpty()) {
                pages.add(new TextPage(no, text));
            }
        }
        return pages;
    }
}
