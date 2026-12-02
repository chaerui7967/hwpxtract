package hwpparser;

import java.util.ArrayList;
import java.util.List;

/**
 * 미리보기 결과. 챗봇 미리보기 창(GET /api/documents/{id}/preview)의 "preview" 부분과 같은 모양이다.
 * <ul>
 *   <li>kind "doc": blocks(문단·표), css(서식표 -- 서식을 읽었을 때만), notice(안내문), truncated(상한에 걸려 뒤가 잘렸는지)</li>
 *   <li>kind "unsupported": ext, error -- 이 모듈이 못 읽는 파일</li>
 * </ul>
 */
public final class Preview {

    public static final String NOTICE_HWP = "문단·표와 기본 서식(글자 모양·정렬·표 테두리)을 옮겨 보여 줍니다. 그림·도형·쪽 모양은 다운로드해서 한글로 확인하세요.";
    public static final String NOTICE_TEXT_ONLY = "이 파일은 글자만 뽑아 보여줍니다. 원본 모양은 다운로드해서 확인하세요.";

    public final String kind;
    public final List<Block> blocks;
    public final String notice;
    public final boolean truncated;
    /** 서식표(문단·글자·칸이 번호로 가리키는 CSS). 글자만 뽑은 경우 null */
    public final Styles styles;
    public final String ext;
    public final String error;
    /** 어떤 방법으로 읽었는지(hwp5, hwpx, text-only) -- JSON에는 안 넣는다(Python 응답에 없는 값). */
    public final String parsedBy;

    private Preview(String kind, List<Block> blocks, Styles styles, String notice, boolean truncated, String ext, String error,
                    String parsedBy) {
        this.kind = kind;
        this.blocks = blocks;
        this.styles = styles;
        this.notice = notice;
        this.truncated = truncated;
        this.ext = ext;
        this.error = error;
        this.parsedBy = parsedBy;
    }

    static Preview doc(List<Block> blocks, Styles styles, String notice, Limit limit, String parsedBy) {
        return new Preview("doc", blocks, styles, notice, limit.truncated, null, null, parsedBy);
    }

    static Preview unsupported(String ext, String error) {
        return new Preview("unsupported", new ArrayList<Block>(), null, null, false, ext, error, null);
    }

    public String toJson(boolean pretty) {
        Json.Writer w = new Json.Writer(pretty);
        w.beginObject().name("kind").value(kind);
        if ("doc".equals(kind)) {
            w.name("blocks").beginArray();
            for (Block b : blocks) {
                b.writeJson(w);
            }
            w.endArray();
            if (styles != null) {
                w.name("css");
                styles.writeJson(w);
            }
            w.name("notice").value(notice).name("truncated").value(truncated);
        } else {
            w.name("ext").value(ext).name("error").value(error);
        }
        return w.endObject().toString();
    }
}
