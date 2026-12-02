package hwpparser;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 글자 정리 도우미. */
final class Text {

    private Text() {
    }

    /** Python str.isspace()와 같은 기준의 빈칸(Java Character.isWhitespace에 없는 줄바꿈 없는 빈칸 등 포함). */
    static boolean pySpace(char ch) {
        return Character.isWhitespace(ch) || ch == 0x00A0 || ch == 0x2007 || ch == 0x202F || ch == 0x0085;
    }

    /** Python str.strip()과 같은 앞뒤 빈칸 지우기. */
    static String pyStrip(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && pySpace(s.charAt(a))) {
            a++;
        }
        while (b > a && pySpace(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(a, b);
    }

    /** Python str.rstrip()과 같은 끝 빈칸 지우기. */
    static String pyRstrip(String s) {
        int b = s.length();
        while (b > 0 && pySpace(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(0, b);
    }

    // ── 한컴 전용 문자(hwpview.py fix_symbols) ──────────────────────────

    private static final Map<Integer, String> WINGDINGS = new HashMap<>();
    private static final Map<Integer, String> HNC_CHARS = new HashMap<>();

    static {
        Object[] w = {0x6C, "●", 0x6D, "❍", 0x6E, "■", 0x6F, "□", 0x70, "◻", 0x71, "❑", 0x72, "❒", 0x73, "⬧",
            0x74, "⧫", 0x75, "◆", 0x76, "❖", 0x77, "⬥", 0x9E, "·", 0x9F, "•", 0xA1, "○", 0xA2, "◯", 0xA4, "◉",
            0xA7, "▪", 0xA8, "◻", 0xD8, "➢", 0xE0, "➔", 0xE8, "➔", 0xF0, "⇨", 0xFB, "✗", 0xFC, "✓", 0xFD, "☒",
            0xFE, "☑"};
        for (int i = 0; i < w.length; i += 2) {
            WINGDINGS.put((Integer) w[i], (String) w[i + 1]);
        }
        HNC_CHARS.put(0xF53A, "한");   // '한글 2005'의 '한' 로고 글자
    }

    /** 사용자 정의 영역(PUA). */
    private static final String PUA = "\\x{E000}-\\x{F8FF}\\x{F0000}-\\x{FFFFD}\\x{100000}-\\x{10FFFD}";
    private static final Pattern PUA_RUN = Pattern.compile("([" + PUA + "])\\1{4,}");
    private static final Pattern PUA_ONE = Pattern.compile("[" + PUA + "]");

    /**
     * 한컴 전용 문자가 □로 보이는 문제. 같은 PUA 글자가 5개 이상 이어지면 가로선, Wingdings(U+F0xx)는 같은 모양 문자,
     * 나머지는 •로 바꾼다.
     */
    static String fixSymbols(String text) {
        if (!PUA_ONE.matcher(text).find()) {
            return text;
        }
        Matcher m = PUA_RUN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int n = Math.min(m.group().codePointCount(0, m.group().length()), 40);
            m.appendReplacement(sb, Matcher.quoteReplacement(repeat("─", n)));
        }
        m.appendTail(sb);
        m = PUA_ONE.matcher(sb.toString());
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            int code = m.group().codePointAt(0);
            String rep = HNC_CHARS.get(code);
            if (rep == null && code >= 0xF000 && code <= 0xF0FF) {
                rep = WINGDINGS.get(code & 0xFF);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(rep != null ? rep : "•"));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(s);
        }
        return sb.toString();
    }
}
