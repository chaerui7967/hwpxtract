package hwpparser;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * HWPX(.hwpx, zip + xml) 읽기. Python의 services/preview_service.py(_hwpx_*)와 ingestion/loaders/hwpx_loader.py를 옮겼다.
 *
 * <p>본문은 zip 안 Contents/section0.xml, section1.xml ...에 있다. 문단 &lt;hp:p&gt; 안에 &lt;hp:run&gt;이 있고 그 안에
 * 글자 &lt;hp:t&gt;, 표 &lt;hp:tbl&gt;, 컨트롤 &lt;hp:ctrl&gt; 등이 온다. 네임스페이스 접두사가 파일마다 달라질 수 있어서
 * 태그의 로컬 이름(":" 뒤)만 비교한다.
 */
public final class HwpxReader {

    private static final Pattern SECTION_RE = Pattern.compile("Contents/section(\\d+)\\.xml$", Pattern.CASE_INSENSITIVE);

    private HwpxReader() {
    }

    /** 섹션 xml 하나(번호와 내용). xml은 쓸 때 해석한다(Python처럼 미리보기가 상한에 걸리면 뒤 섹션은 안 읽게). */
    static final class Section {
        final int no;
        private final byte[] xml;

        Section(int no, byte[] xml) {
            this.no = no;
            this.xml = xml;
        }

        Element root() throws IOException {
            try {
                return builder().parse(new ByteArrayInputStream(xml)).getDocumentElement();
            } catch (org.xml.sax.SAXException ex) {
                throw new IOException("섹션 xml을 읽을 수 없습니다: " + ex.getMessage(), ex);
            }
        }
    }

    /** Contents/sectionN.xml을 번호 순으로 읽는다. */
    static List<Section> sections(File file) throws IOException {
        return sections(file, Long.MAX_VALUE);
    }

    /** maxTotal: 섹션 xml 크기 합의 상한(넘으면 읽지 않고 IOException). */
    static List<Section> sections(File file, long maxTotal) throws IOException {
        List<Object[]> names = new ArrayList<>();
        List<Section> out = new ArrayList<>();
        // 이름 인코딩: zip에 UTF-8 표시가 없으면 cp437(Python zipfile과 같음)
        try (ZipFile zf = new ZipFile(file, Charset.forName("Cp437"))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                Matcher m = SECTION_RE.matcher(e.getName());
                if (m.find()) {
                    names.add(new Object[]{Integer.parseInt(m.group(1)), e});
                }
            }
            Collections.sort(names, (a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
            long total = 0;
            for (Object[] n : names) {
                total += Math.max(((ZipEntry) n[1]).getSize(), 0);
            }
            if (total > maxTotal) {
                throw new IOException("본문 XML이 너무 큽니다.");
            }
            for (Object[] n : names) {
                try (InputStream in = zf.getInputStream((ZipEntry) n[1])) {
                    out.add(new Section((Integer) n[0], readAll(in)));
                }
            }
        }
        return out;
    }

    static DocumentBuilder builder() throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            // 외부 엔티티·DTD는 읽지 않는다(XXE 방지)
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            DocumentBuilder db = f.newDocumentBuilder();
            db.setErrorHandler(null);
            return db;
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            throw new IOException(e);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static String local(Node n) {
        String name = n.getLocalName();
        if (name == null) {
            name = n.getNodeName();
            int i = name.indexOf(':');
            if (i >= 0) {
                name = name.substring(i + 1);
            }
        }
        return name;
    }

    /** 자식 요소들만(글자·주석 노드 제외) -- Python ElementTree에서 for child in elem과 같다. */
    static List<Element> children(Element e) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) n);
            }
        }
        return out;
    }

    /** 요소 안 글자 전부(자식 요소 안 글자 포함) -- ElementTree itertext(). */
    static String allText(Element e) {
        StringBuilder sb = new StringBuilder();
        appendText(e, sb);
        return sb.toString();
    }

    private static void appendText(Node n, StringBuilder sb) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            short t = c.getNodeType();
            if (t == Node.TEXT_NODE || t == Node.CDATA_SECTION_NODE) {
                sb.append(c.getNodeValue());
            } else if (t == Node.ELEMENT_NODE) {
                appendText(c, sb);
            }
        }
    }

    /** 요소의 첫 자식 요소 앞 글자만 -- ElementTree의 elem.text. */
    static String leadText(Element e) {
        StringBuilder sb = null;
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            short t = c.getNodeType();
            if (t == Node.ELEMENT_NODE) {
                break;
            }
            if (t == Node.TEXT_NODE || t == Node.CDATA_SECTION_NODE) {
                if (sb == null) {
                    sb = new StringBuilder();
                }
                sb.append(c.getNodeValue());
            }
        }
        return sb == null ? null : sb.toString();
    }

    // ── 미리보기(서식 포함) ── sample/viewer-kit/python/app/hwpview.py의 _hwpx_* ──────────

    /** 본문 XML 크기 상한(압축 폭탄 막기). */
    static final long MAX_XML = 40_000_000L;

    /** 미리보기 블록. 서식표(Contents/header.xml)는 styles에 채운다. */
    static List<Block> previewBlocks(File file, Limit limit, Styles styles) throws IOException {
        List<Block> body = new ArrayList<>();
        List<Section> sections = sections(file, MAX_XML);
        byte[] header = entry(file, "Contents/header.xml");
        if (header != null) {
            try {
                header(builder().parse(new ByteArrayInputStream(header)).getDocumentElement(), styles);
            } catch (org.xml.sax.SAXException e) {
                // 서식표를 못 읽어도 글자·표는 보여준다
            }
        }
        for (Section s : sections) {
            for (Element p : children(s.root())) {
                if ("p".equals(local(p))) {
                    paragraph(p, body, limit, true);
                }
                if (limit.truncated) {
                    return body;
                }
            }
        }
        return body;
    }

    /** zip 안 파일 하나(없으면 null). */
    private static byte[] entry(File file, String name) throws IOException {
        try (ZipFile zf = new ZipFile(file, Charset.forName("Cp437"))) {
            ZipEntry e = zf.getEntry(name);
            if (e == null) {
                return null;
            }
            try (InputStream in = zf.getInputStream(e)) {
                return readAll(in);
            }
        }
    }

    /** 바로 아래 자식 중 이름이 name인 첫 요소. */
    static Element child(Element e, String name) {
        for (Element c : children(e)) {
            if (name.equals(local(c))) {
                return c;
            }
        }
        return null;
    }

    /** 자기 자신 포함, 깊이 상관없이 처음 나오는 name 요소. */
    static Element find(Element e, String name) {
        if (name.equals(local(e))) {
            return e;
        }
        for (Element c : children(e)) {
            Element f = find(c, name);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    /** 속성 값(없으면 null -- DOM은 ""를 주므로 바꾼다). */
    static String attr(Element e, String name) {
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    private static String upper(String s) {
        return s == null ? "" : s.toUpperCase(java.util.Locale.ROOT);
    }

    /** header.xml의 글꼴·charPr·paraPr·borderFill -> CSS. */
    static void header(Element root, Styles css) {
        List<Element> all = new ArrayList<>();
        iter(root, all);
        java.util.Map<String, String> faces = new java.util.HashMap<>();
        for (Element ff : all) {
            if ("fontface".equals(local(ff)) && "HANGUL".equals(upper(attr(ff, "lang")))) {
                for (Element f : children(ff)) {
                    if ("font".equals(local(f))) {
                        faces.put(f.getAttribute("id"), f.getAttribute("face"));
                    }
                }
            }
        }
        for (Element el : all) {
            String name = local(el);
            if ("charPr".equals(name)) {
                Element fr = child(el, "fontRef");
                Element rel = child(el, "relSz");
                Element ul = child(el, "underline");
                Element so = child(el, "strikeout");
                double size = Css.num(attr(el, "height"), 1000) / 100.0
                        * (rel != null ? Css.num(attr(rel, "hangul"), 100) : 100) / 100;
                css.c.put(Css.num(attr(el, "id"), 0), Css.charCss(
                        Css.round(size, 1), fr != null ? faces.get(fr.getAttribute("hangul")) : null,
                        child(el, "bold") != null, child(el, "italic") != null,
                        ul != null && notNone(attr(ul, "type")), so != null && notNone(attr(so, "shape")),
                        Css.hexcolor(attr(el, "textColor")), Css.hexcolor(attr(el, "shadeColor")),
                        child(el, "supscript") != null, child(el, "subscript") != null));
            } else if ("paraPr".equals(name)) {
                Element al = child(el, "align");
                Element mg = find(el, "margin");   // hp:switch 안에 있기도 하다 -> 처음 나오는 것
                java.util.Map<String, Long> vals = new java.util.HashMap<>();
                if (mg != null) {
                    for (Element m : children(mg)) {
                        vals.put(local(m), Css.num(attr(m, "value"), 0));
                    }
                }
                Element ls = find(el, "lineSpacing");
                Long pct = ls != null && "PERCENT".equals(upper(attr(ls, "type"))) ? Css.num(attr(ls, "value"), 0) : null;
                css.p.put(Css.num(attr(el, "id"), 0), Css.paraCss(
                        al != null ? attr(al, "horizontal") : null,
                        Css.pt(val(vals, "left")), Css.pt(val(vals, "right")), Css.pt(val(vals, "intent")),
                        Css.pt(val(vals, "prev")), Css.pt(val(vals, "next")), pct));
            } else if ("borderFill".equals(name)) {
                String[] names = {"leftBorder", "rightBorder", "topBorder", "bottomBorder"};
                Css.Side[] sides = new Css.Side[4];
                for (int k = 0; k < 4; k++) {
                    Element s = child(el, names[k]);
                    sides[k] = s == null ? new Css.Side("none", 0.1, null)
                            : new Css.Side(Css.stroke(attr(s, "type")), Css.mm(attr(s, "width")), Css.hexcolor(attr(s, "color")));
                }
                Element wb = find(el, "winBrush");
                css.b.put(Css.num(attr(el, "id"), 0), Css.borderCss(sides, wb != null ? Css.hexcolor(attr(wb, "faceColor")) : null));
            }
        }
    }

    /** 밑줄·취소선 종류가 있으면(비었거나 NONE이 아니면) true. */
    static boolean notNone(String v) {
        return v != null && !v.isEmpty() && !"NONE".equals(upper(v));
    }

    private static long val(java.util.Map<String, Long> vals, String key) {
        Long v = vals.get(key);
        return v == null ? 0 : v;
    }

    /** elem 아래에서 가장 바깥 subList들의 직계 문단(&lt;p&gt;)만. 안쪽 subList는 그 문단을 처리할 때 다시 들어간다. */
    private static void sublistParas(Element elem, List<Element> out) {
        for (Element child : children(elem)) {
            if ("subList".equals(local(child))) {
                for (Element p : children(child)) {
                    if ("p".equals(local(p))) {
                        out.add(p);
                    }
                }
            } else {
                sublistParas(child, out);
            }
        }
    }

    /** &lt;t&gt; 글자. 안의 &lt;tab/&gt;·&lt;lineBreak/&gt;도 살린다(다른 자식 요소는 그 뒤 글자만). */
    private static String tText(Element t) {
        StringBuilder sb = new StringBuilder();
        for (Node c = t.getFirstChild(); c != null; c = c.getNextSibling()) {
            short type = c.getNodeType();
            if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                sb.append(c.getNodeValue());
            } else if (type == Node.ELEMENT_NODE) {
                String n = local(c);
                if ("tab".equals(n)) {
                    sb.append(' ');
                } else if ("lineBreak".equals(n)) {
                    sb.append('\n');
                }
            }
        }
        return Text.fixSymbols(sb.toString());
    }

    /**
     * 모은 구간을 문단으로 내보낸다. 글자가 없으면 keepEmpty일 때 본문에만 빈 줄로(연달아 넣지 않는다).
     * hwpview.py _emit_para -- 한글 XML도 같이 쓴다.
     */
    static void emitPara(List<Block> out, Paragraph.Runs buf, long ps, Limit limit, boolean top, boolean keepEmpty) {
        List<Paragraph.Run> runs = buf.trimmed();
        buf.clear();
        String text = Paragraph.join(runs);
        if (!Text.pyStrip(text).isEmpty()) {
            if (limit.take(text) && (!top || limit.topBlock())) {
                out.add(new Paragraph(text, ps, runs));
            }
        } else if (keepEmpty && top && (out.isEmpty() || !Hwp5Reader.isEmptyParagraph(out.get(out.size() - 1)))) {
            if (limit.topBlock()) {
                out.add(Paragraph.empty(ps));
            }
        }
    }

    private static void paragraph(Element p, List<Block> out, Limit limit, boolean top) {
        long ps = Css.num(attr(p, "paraPrIDRef"), 0);
        Paragraph.Runs runs = new Paragraph.Runs();
        boolean hadObj = false;
        for (Element run : children(p)) {
            if (!"run".equals(local(run))) {
                continue;
            }
            long cs = Css.num(attr(run, "charPrIDRef"), 0);
            for (Element item : children(run)) {
                String name = local(item);
                if ("t".equals(name)) {
                    runs.add(tText(item), cs);
                } else if ("tbl".equals(name)) {
                    emitPara(out, runs, ps, limit, top, false);
                    hadObj = true;
                    Table table = table(item, limit);
                    if (!top || limit.topBlock()) {
                        out.add(table);
                    }
                } else if ("ctrl".equals(name) || "secPr".equals(name)) {
                    continue;   // 머리말/꼬리말·구역 설정
                } else {
                    // 글상자 등 안의 문단은 본문 흐름에 넣는다
                    List<Element> inner = new ArrayList<>();
                    sublistParas(item, inner);
                    for (Element ip : inner) {
                        emitPara(out, runs, ps, limit, top, false);
                        hadObj = true;
                        paragraph(ip, out, limit, top);
                    }
                }
            }
        }
        emitPara(out, runs, ps, limit, top, !hadObj);
    }

    private static int intAttr(Element e, String name, int dflt) {
        String v = e.getAttribute(name);   // 없으면 ""
        if (v == null || v.isEmpty()) {
            return dflt;
        }
        return Integer.parseInt(v.trim());
    }

    private static Table table(Element tbl, Limit limit) {
        Table table = new Table(intAttr(tbl, "rowCnt", 0), intAttr(tbl, "colCnt", 0));
        for (Element tr : children(tbl)) {
            if (!"tr".equals(local(tr))) {
                continue;
            }
            for (Element tc : children(tr)) {
                if (!"tc".equals(local(tc))) {
                    continue;
                }
                Cell cell = new Cell();
                cell.bf = Css.num(attr(tc, "borderFillIDRef"), 0);
                for (Element part : children(tc)) {
                    String name = local(part);
                    if ("cellAddr".equals(name)) {
                        cell.r = intAttr(part, "rowAddr", 0);
                        cell.c = intAttr(part, "colAddr", 0);
                    } else if ("cellSpan".equals(name)) {
                        cell.rs = Math.max(intAttr(part, "rowSpan", 1), 1);
                        cell.cs = Math.max(intAttr(part, "colSpan", 1), 1);
                    } else if ("cellSz".equals(name)) {
                        cell.w = Css.num(attr(part, "width"), 0);
                    } else if ("subList".equals(name)) {
                        String va = upper(attr(part, "vertAlign"));
                        cell.va = "CENTER".equals(va) ? "middle" : "BOTTOM".equals(va) ? "bottom" : "top";
                        for (Element cp : children(part)) {
                            if ("p".equals(local(cp))) {
                                paragraph(cp, cell.blocks, limit, false);
                            }
                        }
                    }
                }
                table.cells.add(cell);
            }
        }
        return table;
    }

    // ── 검색용 글자 뽑기(hwpx_loader.py) ────────────────────────────

    /**
     * 표 안 칸도 각자 &lt;p&gt; 문단이 있어서, 표를 감싸는 바깥 문단과 칸 문단이 둘 다 잡히면 같은 글자가 2~3번 들어간다.
     * 그래서 안에 다른 &lt;p&gt;가 들어 있는 문단(감싸는 문단)은 건너뛰고, 더 안 쪼개지는 문단만 쓴다.
     * 글자는 &lt;t&gt;의 앞 글자(elem.text)만 모은다 -- Python 로더와 같게(&lt;t&gt; 안에 탭 같은 요소가 있으면 그 뒤 글자는 빠진다).
     */
    static String sectionText(Element root) {
        List<String> paragraphs = new ArrayList<>();
        List<Element> all = new ArrayList<>();
        iter(root, all);
        for (Element elem : all) {
            if (!"p".equals(local(elem))) {
                continue;
            }
            if (hasNestedP(elem)) {
                continue;
            }
            StringBuilder runs = new StringBuilder();
            boolean any = false;
            List<Element> inner = new ArrayList<>();
            iter(elem, inner);
            for (Element t : inner) {
                if ("t".equals(local(t))) {
                    String text = leadText(t);
                    if (text != null && !text.isEmpty()) {
                        runs.append(text);
                        any = true;
                    }
                }
            }
            if (any) {
                paragraphs.add(runs.toString());
            }
        }
        return String.join("\n", paragraphs);
    }

    /** 자기 자신 포함, 문서 순서로 모든 요소 -- ElementTree iter(). */
    static void iterAll(Element e, List<Element> out) {
        iter(e, out);
    }

    private static void iter(Element e, List<Element> out) {
        out.add(e);
        for (Element c : children(e)) {
            iter(c, out);
        }
    }

    private static boolean hasNestedP(Element p) {
        for (Element c : children(p)) {
            if ("p".equals(local(c)) || hasNestedP(c)) {
                return true;
            }
        }
        return false;
    }

    static List<TextPage> textPages(File file) throws IOException {
        List<TextPage> pages = new ArrayList<>();
        for (Section s : sections(file)) {
            String text = sectionText(s.root());
            if (!Text.pyStrip(text).isEmpty()) {
                pages.add(new TextPage(s.no + 1, text));
            }
        }
        return pages;
    }
}
