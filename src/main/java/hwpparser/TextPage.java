package hwpparser;

/**
 * 검색용으로 뽑은 글자 한 쪽(구역). Python 로더의 Document(page_content, metadata={"page": n})와 같다.
 * HWP는 BodyText/SectionN, HWPX는 Contents/sectionN.xml 하나가 한 쪽이고 page는 N+1.
 */
public final class TextPage {

    public final int page;
    public final String text;

    public TextPage(int page, String text) {
        this.page = page;
        this.text = text;
    }
}
