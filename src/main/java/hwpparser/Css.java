package hwpparser;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 한글 서식 값 -> CSS 글자(세 형식 공통). sample/viewer-kit/python/app/hwpview.py의 _char_css, _para_css,
 * _border_css 등을 옮겼다. 숫자 모양(반올림, :g 형식)까지 Python과 같게 만든다.
 */
final class Css {

    private Css() {
    }

    // ── 숫자 ──────────────────────────────────────────────────────────

    /** Python round(v, n): double의 정확한 값을 기준으로 반올림(동률이면 짝수). */
    static double round(double v, int n) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return v;
        }
        return new BigDecimal(v).setScale(n, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** Python f"{v:g}" (유효 숫자 6자리, 끝 0 없음). 쓰는 값이 pt라 지수 표기는 나오지 않는다. */
    static String g(double v) {
        if (v == 0) {
            return 1 / v < 0 ? "-0" : "0";
        }
        return new BigDecimal(v).round(new MathContext(6, RoundingMode.HALF_EVEN)).stripTrailingZeros().toPlainString();
    }

    /** Python f"{v:.2f}". */
    static String f2(double v) {
        return new BigDecimal(v).setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }

    /** HWPUNIT(1/7200 인치) -> pt */
    static double pt(double hwpunit) {
        return round(hwpunit / 100, 2);
    }

    /** HWPUNIT -> px (96dpi) */
    static int px(double hwpunit) {
        return Math.max((int) Math.rint(hwpunit / 75), 0);
    }

    /** Python _int: int(float(v)), 못 읽으면 기본값. */
    static long num(String v, long dflt) {
        if (v == null) {
            return dflt;
        }
        try {
            double d = Double.parseDouble(v.trim());
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                return dflt;
            }
            return (long) d;   // 0 쪽으로 버림(Python int()와 같음)
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    // ── 색 ────────────────────────────────────────────────────────────

    /** COLORREF(0x00BBGGRR) -> #rrggbb. 0xFF000000 이상은 '없음'. */
    static String colorref(long v) {
        if (v < 0 || v >= 0xFF000000L) {
            return null;
        }
        return String.format(Locale.ROOT, "#%02x%02x%02x", v & 0xFF, (v >> 8) & 0xFF, (v >> 16) & 0xFF);
    }

    /** 10진수 글자로 적힌 COLORREF(한글 XML). */
    static String colorref(String v) {
        if (v == null) {
            return null;
        }
        try {
            return colorref(Long.parseLong(v.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    /** "#RRGGBB"(HWPX). 그 밖("none" 등)은 없음. */
    static String hexcolor(String v) {
        String s = Text.pyStrip(v == null ? "" : v);
        return HEX.matcher(s).matches() ? s.toLowerCase(Locale.ROOT) : null;
    }

    // ── 글자 모양 ──────────────────────────────────────────────────────

    private static final Pattern SERIF = Pattern.compile("명조|바탕|궁서|신명|batang|myeongjo|serif", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEAVY = Pattern.compile("견고딕|헤드라인|태고딕|견명조|굵은|headline", Pattern.CASE_INSENSITIVE);

    /** 한컴 글꼴(HFT)은 브라우저에 없는 경우가 많다 -> 비슷한 계열(명조/고딕)로 물러나고, 굵은 글꼴은 굵게. */
    static String fontCss(String face) {
        face = Text.pyStrip((face == null ? "" : face).replace("'", "").replace(";", ""));
        if (face.isEmpty()) {
            return "";
        }
        String fallback = SERIF.matcher(face).find() ? "'Batang','바탕',serif" : "'Malgun Gothic','맑은 고딕',sans-serif";
        String css = "font-family:'" + face + "'," + fallback;
        if (HEAVY.matcher(face).find()) {
            css += ";font-weight:700";
        }
        return css;
    }

    static String charCss(double sizePt, String face, boolean bold, boolean italic, boolean underline, boolean strike,
                          String color, String shade, boolean sup, boolean sub) {
        List<String> out = new ArrayList<>();
        if (face != null && !face.isEmpty()) {
            out.add(fontCss(face));
        }
        if (sizePt != 0 && sizePt >= 3 && sizePt <= 200) {
            out.add("font-size:" + g(sizePt) + "pt");
        }
        if (bold) {
            out.add("font-weight:700");
        }
        if (italic) {
            out.add("font-style:italic");
        }
        if (underline && strike) {
            out.add("text-decoration:underline line-through");
        } else if (underline) {
            out.add("text-decoration:underline");
        } else if (strike) {
            out.add("text-decoration:line-through");
        }
        if (color != null && !color.equals("#000000")) {
            out.add("color:" + color);
        }
        if (shade != null && !shade.equals("#ffffff")) {
            out.add("background:" + shade);
        }
        if (sup) {
            out.add("vertical-align:super;font-size:smaller");
        } else if (sub) {
            out.add("vertical-align:sub;font-size:smaller");
        }
        return String.join(";", out);
    }

    // ── 문단 모양 ──────────────────────────────────────────────────────

    private static final Map<String, String> ALIGN = new HashMap<>();

    static {
        ALIGN.put("justify", "justify");
        ALIGN.put("left", "left");
        ALIGN.put("right", "right");
        ALIGN.put("center", "center");
        ALIGN.put("distribute", "justify");
        ALIGN.put("distribute_space", "justify");
    }

    /** 값은 pt. indent &lt; 0 은 내어쓰기(첫 줄 빼고 들여씀). linePct가 null이면 줄 간격 없음. */
    static String paraCss(String align, double left, double right, double indent, double prev, double next, Long linePct) {
        List<String> out = new ArrayList<>();
        String a = ALIGN.get((align == null ? "" : align).toLowerCase(Locale.ROOT));
        if (a != null && !a.equals("left")) {
            out.add("text-align:" + a);
        }
        double pad = left;
        if (indent < 0) {   // 내어쓰기: 둘째 줄부터 |indent| 만큼 들어간다
            pad += -indent;
            out.add("text-indent:" + g(indent) + "pt");
        } else if (indent > 0) {
            out.add("text-indent:" + g(indent) + "pt");
        }
        if (pad != 0) {
            out.add("padding-left:" + (pad > 0 ? g(pad) : "0") + "pt");
        }
        if (right > 0) {
            out.add("padding-right:" + g(right) + "pt");
        }
        if (prev > 0) {
            out.add("margin-top:" + g(prev) + "pt");
        }
        if (next > 0) {
            out.add("margin-bottom:" + g(next) + "pt");
        }
        if (linePct != null && linePct != 0 && linePct >= 50 && linePct <= 500) {
            out.add("line-height:" + f2(linePct / 100.0));
        }
        return String.join(";", out);
    }

    // ── 표 테두리 ──────────────────────────────────────────────────────

    /** 테두리 굵기(HWP5 번호 -> mm) */
    static final double[] BORDER_MM = {0.1, 0.12, 0.15, 0.2, 0.25, 0.3, 0.4, 0.5, 0.6, 0.7, 1.0, 1.5, 2.0, 3.0, 4.0, 5.0};

    /** 한 변: 종류(none/solid/dashed/dotted/double), 굵기(mm), 색. */
    static final class Side {
        final String kind;
        final double mm;
        final String color;

        Side(String kind, double mm, String color) {
            this.kind = kind;
            this.mm = mm;
            this.color = color;
        }
    }

    private static final String[] SIDE_NAMES = {"left", "right", "top", "bottom"};

    /** sides: 왼, 오른, 위, 아래 순. */
    static String borderCss(Side[] sides, String bg) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Side s = sides[i];
            String name = SIDE_NAMES[i];
            if (s.kind == null || s.kind.isEmpty() || s.kind.equals("none")) {
                out.add("border-" + name + ":0");
                continue;
            }
            int px = (int) Math.rint(s.mm * 96 / 25.4);
            px = s.kind.equals("double") ? Math.max(3, px) : Math.max(1, px);
            out.add("border-" + name + ":" + px + "px " + s.kind + " " + (s.color != null ? s.color : "#000"));
        }
        if (bg != null && !bg.equals("#ffffff")) {
            out.add("background:" + bg);
        }
        return String.join(";", out);
    }

    /** HWPX·한글 XML의 선 종류 이름 -> CSS 선 종류. */
    static String stroke(String name) {
        String n = (name == null ? "" : name).toLowerCase(Locale.ROOT).replace("_", "");
        if (n.isEmpty() || n.equals("none")) {
            return "none";
        }
        if (n.contains("double") || n.contains("triple")) {
            return "double";
        }
        if ((n.contains("dot") && !n.contains("dash")) || n.equals("circle")) {
            return "dotted";
        }
        if (n.contains("dash")) {
            return "dashed";
        }
        return "solid";
    }

    private static final Pattern MM = Pattern.compile("\\s*([\\d.]+)");

    /** "0.12 mm" -> 0.12 (못 읽으면 0.1). */
    static double mm(String v) {
        Matcher m = MM.matcher(v == null ? "" : v);
        if (m.lookingAt()) {
            try {
                return Double.parseDouble(m.group(1));
            } catch (NumberFormatException e) {
                return 0.1;
            }
        }
        return 0.1;
    }
}
