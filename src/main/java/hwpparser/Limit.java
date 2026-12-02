package hwpparser;

/**
 * 문서 전체 블록·글자 수를 세다가 상한을 넘으면 truncated로 표시한다(응답이 수십 MB가 되지 않게).
 * Python preview_service의 _Limit, MAX_BLOCKS·MAX_CHARS와 같다.
 */
final class Limit {

    static final int MAX_BLOCKS = 3000;      // 문서 최상위 문단/표 개수 상한
    static final int MAX_CHARS = 300_000;    // 문서 전체 글자 상한

    int blocks;
    int chars;
    boolean truncated;

    /** 글자를 더해도 되면 true. 글자 수는 Python len()처럼 UTF-16이 아니라 글자(코드 포인트) 단위로 센다. */
    boolean take(String text) {
        return take(text, text.codePointCount(0, text.length()));
    }

    /** 글자 수를 직접 넘긴다. HWP5는 Python이 UTF-16 단위로 글자를 만들어서(이모지 = 2글자) 그 수를 그대로 쓴다. */
    boolean take(String text, int length) {
        if (truncated) {
            return false;
        }
        chars += length;
        if (chars > MAX_CHARS) {
            truncated = true;
            return false;
        }
        return true;
    }

    /** 최상위 블록을 하나 더 넣어도 되면 true. */
    boolean topBlock() {
        if (truncated) {
            return false;
        }
        blocks++;
        if (blocks > MAX_BLOCKS) {
            truncated = true;
            return false;
        }
        return true;
    }
}
