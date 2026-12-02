package hwpparser;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * hwp/hwpx/한글 XML 파서 진입점.
 *
 * <pre>
 * Preview p = HwpParser.preview(new File("보고서.hwp"));      // 미리보기: 문단·표(병합 칸 포함)와 기본 서식을 원래 순서대로
 * String json = p.toJson(true);
 *
 * ExtractedText t = HwpParser.extractText(new File("공고.hwpx")); // 검색용 글자: 쪽(구역)마다 글자
 * </pre>
 *
 * 확장자보다 파일 내용(앞부분 바이트)을 먼저 본다 -- 이름은 .hwp인데 실제로는 hwpx(zip)인 파일이 실사용 자료에 있다.
 */
public final class HwpParser {

    /** 파일 내용으로 본 형식. */
    public enum Format { HWP5, ZIP, PDF, HWPML, HWX, UNKNOWN }

    /** 핸디소프트 BizFlow 전자결재(.hwx) 머리. 그 뒤 어딘가에 HWP5 파일이 통째로 들어 있다. */
    private static final byte[] HWX = "Handysoft Approval Document File".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private static final byte[] ZIP = {'P', 'K', 3, 4};

    private HwpParser() {
    }

    /** 파일 앞부분으로 형식 판별(Python ingestion/loaders/__init__.py detect_format). */
    public static Format detect(File file) {
        byte[] head = new byte[4096];
        int n;
        try (InputStream in = new FileInputStream(file)) {
            n = Math.max(in.read(head), 0);
        } catch (IOException e) {
            return Format.UNKNOWN;
        }
        byte[] h = java.util.Arrays.copyOf(head, n);
        if (CompoundFile.startsWith(h, HWX)) {
            return Format.HWX;
        }
        if (CompoundFile.startsWith(h, CompoundFile.SIGNATURE)) {
            return Format.HWP5;
        }
        if (CompoundFile.startsWith(h, ZIP)) {
            return Format.ZIP;
        }
        if (CompoundFile.startsWith(h, new byte[]{'%', 'P', 'D', 'F'})) {
            return Format.PDF;
        }
        if (looksLikeHwpml(h)) {
            return Format.HWPML;
        }
        return Format.UNKNOWN;
    }

    /** BOM·빈칸 뒤 '&lt;'로 시작하고 앞부분에 &lt;HWPML이 있는 한글 XML 문서. */
    private static boolean looksLikeHwpml(byte[] head) {
        String s = new String(head, java.nio.charset.StandardCharsets.ISO_8859_1);
        String t = s.replaceFirst("^[\u00EF\u00BB\u00BF\\s]+", "");
        return t.startsWith("<")
                && java.util.regex.Pattern.compile("<\\s*HWPML", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s).find();
    }

    static String ext(File file) {
        String name = file.getName();
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean hwpExt(String ext) {
        return "hwp".equals(ext) || "hwpx".equals(ext) || "hwt".equals(ext) || "hml".equals(ext) || "hwx".equals(ext);
    }

    /**
     * 전자결재(.hwx) 안에 든 HWP5 본문. 결재 정보 머리의 길이가 문서마다 다를 수 있어서 고정 위치가 아니라
     * 앞쪽 1MB 안에서 OLE2 시그니처를 찾는다. .hwx가 아니거나 못 찾으면 null.
     */
    public static byte[] hwxInner(byte[] data) {
        if (!CompoundFile.startsWith(data, HWX)) {
            return null;
        }
        byte[] sig = CompoundFile.SIGNATURE;
        int limit = Math.min(data.length - sig.length, 1024 * 1024);
        outer:
        for (int i = HWX.length; i <= limit; i++) {
            for (int k = 0; k < sig.length; k++) {
                if (data[i + k] != sig[k]) {
                    continue outer;
                }
            }
            return java.util.Arrays.copyOfRange(data, i, data.length);
        }
        return null;
    }

    private static byte[] hwxBody(File file) throws IOException {
        byte[] inner = hwxInner(Files.readAllBytes(file.toPath()));
        if (inner == null) {
            throw new IOException("전자결재 문서(.hwx) 안에서 한글 본문을 찾지 못했습니다.");
        }
        return inner;
    }

    /**
     * 미리보기: 문단·표와 기본 서식(sample/viewer-kit/python/app/hwpview.py parse_hwp_preview와 같은 결과).
     * HWP5·HWPX·한글 XML(HWPML)을 읽는다. 전용 파서가 못 읽으면 검색용 글자를 문단으로라도 보여주고
     * (notice가 "글자만", 서식 없음), 그것도 없으면 kind "unsupported".
     */
    public static Preview preview(File file) throws IOException {
        if (!file.exists()) {
            throw new java.io.FileNotFoundException(file.getPath());
        }
        String ext = ext(file);
        Format kind = detect(file);
        String failed = null;
        Limit limit = new Limit();
        Styles styles = new Styles();
        try {
            if (kind == Format.HWP5 && hwpExt(ext)) {
                List<Block> blocks = Hwp5Reader.previewBlocks(Files.readAllBytes(file.toPath()), limit, styles);
                return Preview.doc(trimEnd(blocks), styles, Preview.NOTICE_HWP, limit, "hwp5");
            }
            if (kind == Format.ZIP && hwpExt(ext)) {
                return Preview.doc(trimEnd(HwpxReader.previewBlocks(file, limit, styles)), styles, Preview.NOTICE_HWP, limit, "hwpx");
            }
            if (kind == Format.HWX) {   // 전자결재: 안에 든 HWP5를 읽는다
                List<Block> blocks = Hwp5Reader.previewBlocks(hwxBody(file), limit, styles);
                return Preview.doc(trimEnd(blocks), styles, Preview.NOTICE_HWP, limit, "hwx");
            }
            if (kind == Format.HWPML) {   // 내용이 한글 XML이면 확장자(.hml, .hwp, .xml ...)와 상관없이
                return Preview.doc(trimEnd(HwpmlReader.previewBlocks(file, limit, styles)), styles, Preview.NOTICE_HWP, limit, "hwpml");
            }
        } catch (Exception e) {
            // 전용 파서가 못 읽은 파일 -- 아래 검색용 글자로라도 보여준다
            failed = e.getMessage() != null && !e.getMessage().isEmpty() ? e.getMessage() : e.getClass().getSimpleName();
        }

        List<Block> blocks = textBlocks(file);
        if (blocks != null) {
            Limit none = new Limit();
            return Preview.doc(blocks, null, Preview.NOTICE_TEXT_ONLY, none, "text-only");
        }
        if (failed == null && kind == Format.PDF) {
            failed = "PDF는 파싱하지 않습니다(웹 화면의 뷰어로 보기만 합니다)";
        } else if (failed == null && !hwpExt(ext)) {
            failed = "이 모듈은 hwp/hwpx/한글 XML만 읽습니다";
        }
        return Preview.unsupported(ext, failed);
    }

    /** 끝에 남은 빈 문단(빈 줄)은 지운다. */
    private static List<Block> trimEnd(List<Block> blocks) {
        while (!blocks.isEmpty() && Hwp5Reader.isEmptyParagraph(blocks.get(blocks.size() - 1))) {
            blocks.remove(blocks.size() - 1);
        }
        return blocks;
    }

    /** 검색용 글자를 줄마다 문단으로(Python _loader_text_blocks). 글자가 없으면 null. */
    private static List<Block> textBlocks(File file) {
        ExtractedText t;
        try {
            t = extractText(file);
        } catch (Exception e) {
            return null;
        }
        if (t == null || !t.hasText()) {
            return null;
        }
        Limit limit = new Limit();
        List<Block> blocks = new ArrayList<>();
        for (TextPage page : t.pages) {
            for (String line : (page.text == null ? "" : page.text).split("\n", -1)) {
                line = Text.pyStrip(line);
                if (!line.isEmpty() && limit.take(line) && limit.topBlock()) {
                    blocks.add(new Paragraph(line));
                }
            }
        }
        return blocks.isEmpty() ? null : blocks;
    }

    /**
     * 검색용 글자 뽑기(Python ingestion/loaders의 hwp_loader/hwpx_loader). 형식을 내용으로 판별해서
     * OLE2면 HWP5, zip이면 HWPX, 한글 XML이면 HWPML로 읽는다(HWPML은 챗봇 로더에 없어 이 모듈에서 추가). 읽을 수 없는 형식이면 IOException.
     * 결과에 글자가 하나도 없을 수 있다(스캔한 그림만 있는 문서 등) -- {@link ExtractedText#hasText()}로 확인.
     */
    public static ExtractedText extractText(File file) throws IOException {
        String title = file.getName();
        int dot = title.lastIndexOf('.');
        if (dot > 0) {
            title = title.substring(0, dot);
        }
        Format kind = detect(file);
        String ext = ext(file);
        if (kind == Format.HWX) {
            return new ExtractedText(Hwp5Reader.textPages(hwxBody(file)), title, file.getPath(), "hwx");
        }
        if (kind == Format.HWP5 || (kind == Format.UNKNOWN && "hwp".equals(ext))) {
            return new ExtractedText(Hwp5Reader.textPages(Files.readAllBytes(file.toPath())), title, file.getPath(), "hwp");
        }
        if (kind == Format.ZIP || (kind == Format.UNKNOWN && "hwpx".equals(ext))) {
            return new ExtractedText(HwpxReader.textPages(file), title, file.getPath(), "hwpx");
        }
        if (kind == Format.HWPML) {
            return new ExtractedText(HwpmlReader.textPages(file), title, file.getPath(), "hwpml");
        }
        throw new IOException("hwp/hwpx/한글 XML 파일이 아닙니다(" + kind + ")");
    }
}
