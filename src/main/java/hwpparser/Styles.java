package hwpparser;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 문서의 서식표: 번호 -> CSS 글자. 문단·글자 구간·표 칸은 번호로만 가리키고 실제 모양은 여기 있다.
 * JSON: {"c": {글자모양 번호: css}, "p": {문단모양 번호: css}, "b": {테두리/배경 번호: css}}
 */
public final class Styles {

    /** 글자 모양(글꼴, 크기, 굵게, 색 ...) */
    public final Map<Long, String> c = new LinkedHashMap<>();
    /** 문단 모양(정렬, 여백, 들여쓰기, 줄 간격 ...) */
    public final Map<Long, String> p = new LinkedHashMap<>();
    /** 테두리/배경(표 칸) */
    public final Map<Long, String> b = new LinkedHashMap<>();

    void writeJson(Json.Writer w) {
        w.beginObject();
        write(w, "c", c);
        write(w, "p", p);
        write(w, "b", b);
        w.endObject();
    }

    private static void write(Json.Writer w, String name, Map<Long, String> m) {
        w.name(name).beginObject();
        for (Map.Entry<Long, String> e : m.entrySet()) {
            w.name(String.valueOf(e.getKey())).value(e.getValue());
        }
        w.endObject();
    }
}
