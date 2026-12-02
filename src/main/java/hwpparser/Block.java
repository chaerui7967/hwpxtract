package hwpparser;

/** 미리보기 블록: 문단({@link Paragraph}) 또는 표({@link Table}). 문서 안 순서대로 담긴다. */
public interface Block {

    /** JSON 한 덩어리로 쓴다(Python 미리보기와 같은 키 이름·순서). */
    void writeJson(Json.Writer w);
}
