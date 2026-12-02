package hwpparser;

import java.util.List;

/**
 * 검색용 글자 뽑기 결과. Python ingestion/loaders의 load() 결과({"pages": [...], "doc_meta": {...}})와 같은 모양이다.
 * 챗봇은 이 글자를 정리 -> 조각(800자, 100자 겹침)으로 나눔 -> 임베딩해서 벡터DB(FAISS/Chroma)와 DB(document_chunks)에 저장한다.
 */
public final class ExtractedText {

    public final List<TextPage> pages;
    public final String title;
    public final String sourcePath;
    public final String sourceType;

    ExtractedText(List<TextPage> pages, String title, String sourcePath, String sourceType) {
        this.pages = pages;
        this.title = title;
        this.sourcePath = sourcePath;
        this.sourceType = sourceType;
    }

    public boolean hasText() {
        for (TextPage p : pages) {
            if (!Text.pyStrip(p.text).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public String toJson(boolean pretty) {
        Json.Writer w = new Json.Writer(pretty);
        w.beginObject().name("pages").beginArray();
        for (TextPage p : pages) {
            w.beginObject().name("page_content").value(p.text).name("metadata").beginObject().name("page").value(p.page).endObject().endObject();
        }
        w.endArray().name("doc_meta").beginObject()
                .name("title").value(title)
                .name("source_path").value(sourcePath)
                .name("source_type").value(sourceType)
                .name("published_date").nullValue()
                .endObject();
        return w.endObject().toString();
    }
}
