package hwpparser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 문단 하나.
 * <ul>
 *   <li>서식 없음(글자만 뽑은 경우): {"type": "p", "text": "..."}</li>
 *   <li>서식 있음: {"type": "p", "text": "...", "ps": 문단모양 번호, "runs": [[글자, 글자모양 번호], ...]}</li>
 * </ul>
 * text는 runs의 글자를 이어 붙인 것과 같다. 번호가 가리키는 CSS는 {@link Styles}에 있다.
 */
public final class Paragraph implements Block {

    public final String text;
    /** 문단 모양 번호(서식 없으면 null) */
    public final Long ps;
    /** 글자 모양이 같은 구간들(서식 없으면 null) */
    public final List<Run> runs;

    public Paragraph(String text) {
        this(text, null, null);
    }

    public Paragraph(String text, Long ps, List<Run> runs) {
        this.text = text;
        this.ps = ps;
        this.runs = runs;
    }

    /** 글자 모양 하나로 이어진 글자 구간. */
    public static final class Run {
        public final String text;
        /** 글자 모양 번호(모르면 null) */
        public final Long cs;

        public Run(String text, Long cs) {
            this.text = text;
            this.cs = cs;
        }
    }

    /** 구간을 모으는 도우미: 앞 구간과 글자 모양이 같으면 이어 붙인다. */
    static final class Runs {
        private final List<StringBuilder> texts = new ArrayList<>();
        private final List<Long> shapes = new ArrayList<>();

        void add(String text, Long cs) {
            if (text == null || text.isEmpty()) {
                return;
            }
            int last = texts.size() - 1;
            if (last >= 0 && Objects.equals(shapes.get(last), cs)) {
                texts.get(last).append(text);
            } else {
                texts.add(new StringBuilder(text));
                shapes.add(cs);
            }
        }

        boolean isEmpty() {
            return texts.isEmpty();
        }

        /** 끝 공백만 지운다(앞 공백은 공문에서 들여쓰기로 쓰므로 둔다). 빈 구간은 버린다. -- hwpview.py _trim_runs */
        List<Run> trimmed() {
            int n = texts.size();
            while (n > 0 && Text.pyRstrip(texts.get(n - 1).toString()).isEmpty()) {
                n--;
            }
            List<Run> out = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String t = texts.get(i).toString();
                if (i == n - 1) {
                    t = Text.pyRstrip(t);
                }
                if (!t.isEmpty()) {
                    out.add(new Run(t, shapes.get(i)));
                }
            }
            return out;
        }

        void clear() {
            texts.clear();
            shapes.clear();
        }
    }

    static String join(List<Run> runs) {
        StringBuilder sb = new StringBuilder();
        for (Run r : runs) {
            sb.append(r.text);
        }
        return sb.toString();
    }

    static Paragraph empty(Long ps) {
        return new Paragraph("", ps, Collections.<Run>emptyList());
    }

    boolean isEmpty() {
        return text.isEmpty();
    }

    @Override
    public void writeJson(Json.Writer w) {
        w.beginObject().name("type").value("p").name("text").value(text);
        if (ps != null) {
            w.name("ps").value(ps);
        }
        if (runs != null) {
            w.name("runs").beginArray();
            for (Run r : runs) {
                w.beginArray().value(r.text);
                if (r.cs == null) {
                    w.nullValue();
                } else {
                    w.value(r.cs);
                }
                w.endArray();
            }
            w.endArray();
        }
        w.endObject();
    }
}
