package hwpparser;

import java.util.ArrayList;
import java.util.List;

/**
 * 표 칸 하나. JSON: {"r": 행, "c": 열, "rs": 차지하는 행 수, "cs": 차지하는 열 수, "w": 너비, "bf": 테두리/배경 번호,
 * "va": 세로 정렬, "blocks": [칸 안 문단·표...]}
 * 행·열 번호는 0부터. w(HWPUNIT)·bf·va는 파일에 있을 때만. 칸 안에 표가 또 들어갈 수 있다.
 */
public final class Cell {

    public int r;
    public int c;
    public int rs = 1;
    public int cs = 1;
    /** 칸 너비(HWPUNIT, 1/7200 인치). 모르면 null */
    public Long w;
    /** 테두리/배경 번호({@link Styles#b}). 모르면 null, 0이면 없음 */
    public Long bf;
    /** 세로 정렬: top, middle, bottom. 모르면 null */
    public String va;
    public final List<Block> blocks = new ArrayList<>();

    void writeJson(Json.Writer wr) {
        wr.beginObject().name("r").value(r).name("c").value(c).name("rs").value(rs).name("cs").value(cs);
        if (w != null) {
            wr.name("w").value(w);
        }
        if (bf != null) {
            wr.name("bf").value(bf);
        }
        if (va != null) {
            wr.name("va").value(va);
        }
        wr.name("blocks").beginArray();
        for (Block b : blocks) {
            b.writeJson(wr);
        }
        wr.endArray().endObject();
    }
}
