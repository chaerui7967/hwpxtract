package hwpparser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * HWP5(.hwp, OLE2 바이너리) 읽기. Python의 services/preview_service.py(_hwp_*)와 ingestion/loaders/hwp_loader.py를 옮겼다.
 *
 * <p>파일 구조: OLE2 상자 안에 FileHeader(36번째 바이트 1비트 = 압축 여부)와 BodyText/Section0, Section1 ... 스트림.
 * 섹션은 (압축이면 raw deflate로 풀고) "레코드"의 평평한 나열이다. 레코드 머리 4바이트 = 태그 10비트 + 단계 10비트 + 길이 12비트
 * (길이가 0xFFF면 뒤 4바이트가 진짜 길이).
 */
public final class Hwp5Reader {

    private static final int HWPTAG_BEGIN = 0x10;
    private static final int PARA_TEXT = HWPTAG_BEGIN + 51;
    private static final int CTRL_HEADER = HWPTAG_BEGIN + 55;
    private static final int LIST_HEADER = HWPTAG_BEGIN + 56;
    private static final int TABLE = HWPTAG_BEGIN + 61;

    /**
     * 문단 글자 속 제어 문자 중 8글자(16바이트)를 차지하는 것들(인라인/확장 컨트롤). 뒤 7글자는 컨트롤 정보라
     * 건너뛰지 않으면 "捤獥" 같은 깨진 한자가 섞인다.
     */
    private static final Set<Integer> WIDE_CTRL = new HashSet<>(Arrays.asList(
            1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23));
    /** 머리말/꼬리말(쪽마다 반복되는 결재란 등) -- 미리보기에서 뺀다. */
    private static final Set<String> SKIP_CTRLS = new HashSet<>(Arrays.asList("head", "foot"));

    private Hwp5Reader() {
    }

    /** 섹션 하나(번호와 풀린 레코드 바이트). */
    static final class Section {
        final int no;
        final byte[] data;

        Section(int no, byte[] data) {
            this.no = no;
            this.data = data;
        }
    }

    /** BodyText/SectionN 스트림들을 번호 순으로, 압축이면 풀어서. */
    static List<Section> sections(byte[] file) throws IOException {
        CompoundFile cf = new CompoundFile(file);
        CompoundFile.Entry header = cf.find("FileHeader");
        if (header == null) {
            throw new IOException("FileHeader 스트림이 없습니다(HWP5 파일이 아님)");
        }
        byte[] h = cf.read(header);
        if (h.length <= 36) {
            throw new IOException("FileHeader가 너무 짧습니다");
        }
        boolean compressed = (h[36] & 1) != 0;

        List<Section> out = new ArrayList<>();
        CompoundFile.Entry bodyText = cf.find("BodyText");
        if (bodyText == null || !bodyText.isStorage()) {
            return out;
        }
        for (CompoundFile.Entry e : cf.children(bodyText)) {
            if (!e.isStream() || !e.name.startsWith("Section")) {
                continue;
            }
            int no;
            try {
                no = Integer.parseInt(e.name.substring("Section".length()));
            } catch (NumberFormatException ex) {
                throw new IOException("섹션 이름이 이상합니다: " + e.name);
            }
            byte[] raw = cf.read(e);
            out.add(new Section(no, compressed ? inflateRaw(raw) : raw));
        }
        Collections.sort(out, (a, b) -> Integer.compare(a.no, b.no));
        return out;
    }

    /** zlib 머리 없는 deflate(Python zlib.decompress(raw, -15)). */
    static byte[] inflateRaw(byte[] raw) throws IOException {
        Inflater inf = new Inflater(true);
        try {
            // nowrap 모드는 끝에 빈 바이트 하나를 더 줘야 마지막 블록을 마저 푼다(Inflater 문서)
            byte[] input = Arrays.copyOf(raw, raw.length + 1);
            inf.setInput(input);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(raw.length * 4, 1024));
            byte[] buf = new byte[64 * 1024];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) {
                        throw new IOException("압축이 중간에 끊겼습니다(incomplete or truncated stream)");
                    }
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("압축 풀기 실패: " + e.getMessage(), e);
        } finally {
            inf.end();
        }
    }

    /** 레코드 하나. */
    static final class Record {
        final int tag;
        final int level;
        final byte[] payload;

        Record(int tag, int level, byte[] payload) {
            this.tag = tag;
            this.level = level;
            this.payload = payload;
        }
    }

    static List<Record> records(byte[] data) throws IOException {
        return records(data, false);
    }

    /** lenient면 길이를 못 읽는 끝 레코드에서 그냥 멈춘다(미리보기 -- Python hwpview 제너레이터와 같음). */
    static List<Record> records(byte[] data, boolean lenient) throws IOException {
        List<Record> out = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int i = 0;
        int size = data.length;
        while (i + 4 <= size) {
            int header = b.getInt(i);
            i += 4;
            int tag = header & 0x3FF;
            int level = (header >>> 10) & 0x3FF;
            long length = (header >>> 20) & 0xFFF;
            if (length == 0xFFF) {
                if (i + 4 > size) {
                    if (lenient) {
                        break;
                    }
                    throw new IOException("레코드 길이를 읽을 수 없습니다(파일 끝)");
                }
                length = b.getInt(i) & 0xFFFFFFFFL;
                i += 4;
            }
            int end = (int) Math.min((long) i + length, size);   // 끝이 잘린 레코드는 있는 만큼(Python 슬라이스와 같음)
            out.add(new Record(tag, level, Arrays.copyOfRange(data, Math.min(i, size), end)));
            i = (int) Math.min((long) i + length, Integer.MAX_VALUE);
        }
        return out;
    }

    // ── 미리보기(서식 포함) ── sample/viewer-kit/python/app/hwpview.py의 _hwp_* ──────────

    private static final int ID_MAPPINGS = HWPTAG_BEGIN + 1;
    private static final int FACE_NAME = HWPTAG_BEGIN + 3;
    private static final int BORDER_FILL = HWPTAG_BEGIN + 4;
    private static final int CHAR_SHAPE = HWPTAG_BEGIN + 5;
    private static final int PARA_SHAPE = HWPTAG_BEGIN + 9;
    private static final int PARA_HEADER = HWPTAG_BEGIN + 50;
    private static final int PARA_CHAR_SHAPE = HWPTAG_BEGIN + 52;

    private static final String[] HWP5_ALIGN = {"justify", "left", "right", "center", "distribute", "distribute_space"};
    private static final String[] HWP5_STROKE = {"none", "solid", "dashed", "dotted", "dashed", "dashed", "dashed",
        "double", "double", "double", "double", "solid", "solid", "solid", "solid", "solid", "solid"};

    /**
     * 미리보기 블록. 서식표(DocInfo의 글꼴·글자 모양·문단 모양·테두리/배경)는 styles에 채운다.
     * 암호·배포용 문서는 본문이 암호화돼 있어 IOException.
     */
    static List<Block> previewBlocks(byte[] file, Limit limit, Styles styles) throws IOException {
        CompoundFile cf = new CompoundFile(file);
        CompoundFile.Entry header = cf.find("FileHeader");
        if (header != null) {
            byte[] h = cf.read(header);
            int flags = h.length >= 40 ? i32(h, 36) : 0;
            if ((flags & 0x2) != 0) {
                throw new IOException("암호가 걸린 문서입니다.");
            }
            if ((flags & 0x4) != 0) {
                throw new IOException("배포용 문서입니다(본문이 암호화돼 있음).");
            }
            CompoundFile.Entry docInfo = cf.find("DocInfo");
            if (docInfo != null && docInfo.isStream()) {
                byte[] raw = cf.read(docInfo);
                try {
                    docInfo(h.length > 36 && (h[36] & 1) != 0 ? inflateRaw(raw) : raw, styles);
                } catch (IOException e) {
                    // 서식표를 못 읽어도 글자·표는 보여준다
                }
            }
        }
        List<Block> body = new ArrayList<>();
        for (Section s : sections(file)) {
            new Walker(body, limit).walk(records(s.data, true));
            if (limit.truncated) {
                break;
            }
        }
        return body;
    }

    private static int u8(byte[] p, int i) {
        return p[i] & 0xFF;
    }

    private static int u16(byte[] p, int i) {
        if (i + 2 > p.length) {
            throw new IndexOutOfBoundsException();
        }
        return (p[i] & 0xFF) | ((p[i + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] p, int i) {
        if (i + 4 > p.length) {
            throw new IndexOutOfBoundsException();
        }
        return (p[i] & 0xFF) | ((p[i + 1] & 0xFF) << 8) | ((p[i + 2] & 0xFF) << 16) | ((p[i + 3] & 0xFF) << 24);
    }

    private static long u32(byte[] p, int i) {
        return i32(p, i) & 0xFFFFFFFFL;
    }

    /** DocInfo에서 글꼴·글자 모양·문단 모양·테두리/배경을 읽어 CSS로. 번호는 나오는 순서(테두리/배경만 1부터). */
    static void docInfo(byte[] data, Styles css) throws IOException {
        int[] counts = new int[0];
        List<String> faces = new ArrayList<>();
        long nc = 0;
        long np = 0;
        long nb = 0;
        for (Record rec : records(data, true)) {
            byte[] p = rec.payload;
            try {
                if (rec.tag == ID_MAPPINGS) {
                    counts = new int[p.length / 4];
                    for (int k = 0; k < counts.length; k++) {
                        counts[k] = i32(p, k * 4);
                    }
                } else if (rec.tag == FACE_NAME) {
                    int n = u16(p, 1);
                    int end = Math.min(3 + n * 2, p.length);
                    faces.add(decodeUtf16Replace(Arrays.copyOfRange(p, Math.min(3, end), end)));
                } else if (rec.tag == BORDER_FILL) {
                    nb++;   // 칸이 1부터 센 번호로 가리킨다
                    Css.Side[] sides = new Css.Side[4];
                    for (int k = 0; k < 4; k++) {
                        int kind = u8(p, 2 + k * 6);
                        int width = u8(p, 3 + k * 6);
                        String color = Css.colorref(u32(p, 4 + k * 6));
                        sides[k] = new Css.Side(kind < HWP5_STROKE.length ? HWP5_STROKE[kind] : "solid",
                                Css.BORDER_MM[Math.min(width, 15)], color != null ? color : "#000000");
                    }
                    String bg = null;
                    if (p.length >= 40 && (u32(p, 32) & 0x1) != 0) {
                        bg = Css.colorref(u32(p, 36));
                    }
                    css.b.put(nb, Css.borderCss(sides, bg));
                } else if (rec.tag == CHAR_SHAPE) {
                    int faceId = u16(p, 0);
                    int rel = u8(p, 28);
                    int base = i32(p, 42);
                    long attr = u32(p, 46);
                    String color = Css.colorref(u32(p, 52));
                    String shade = p.length >= 64 ? Css.colorref(u32(p, 60)) : null;
                    int hangul = counts.length > 1 ? Math.max(0, Math.min(counts[1], faces.size())) : faces.size();
                    css.c.put(nc, Css.charCss(
                            Css.round(base / 100.0 * (rel != 0 ? rel : 100) / 100, 1),
                            faceId < hangul ? faces.get(faceId) : null,
                            (attr & 0x2) != 0, (attr & 0x1) != 0, ((attr >> 2) & 0x3) != 0, ((attr >> 18) & 0x7) != 0,
                            color, shade, (attr & (1L << 15)) != 0, (attr & (1L << 16)) != 0));
                    nc++;
                } else if (rec.tag == PARA_SHAPE) {
                    long attr = u32(p, 0);
                    int left = i32(p, 4);
                    int right = i32(p, 8);
                    int indent = i32(p, 12);
                    int prev = i32(p, 16);
                    int next = i32(p, 20);
                    int line = i32(p, 24);
                    int align = (int) ((attr >> 2) & 0x7);
                    // HWP5는 여백·간격을 두 배로 저장한다(pyhwp: doubled_margin_*)
                    css.p.put(np, Css.paraCss(align < HWP5_ALIGN.length ? HWP5_ALIGN[align] : null,
                            Css.pt(left / 2.0), Css.pt(right / 2.0), Css.pt(indent / 2.0),
                            Css.pt(prev / 2.0), Css.pt(next / 2.0), (attr & 0x3) == 0 ? Long.valueOf(line) : null));
                    np++;
                }
            } catch (IndexOutOfBoundsException e) {
                // 짧은 레코드는 건너뛴다(Python struct.error)
            }
        }
    }

    /** UTF-16LE로 풀되 깨진 부분은 U+FFFD로(Python errors="replace"). */
    private static String decodeUtf16Replace(byte[] payload) {
        CharsetDecoder dec = StandardCharsets.UTF_16LE.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try {
            return dec.decode(ByteBuffer.wrap(payload, 0, payload.length & ~1)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return "";
        }
    }

    /**
     * 문단 글자(PARA_TEXT)를 글자 모양 구간별로 나눈다. 0~31은 제어 문자라 따로 처리한다. 넓은 컨트롤(8글자)은
     * 건너뛰고, 탭·줄바꿈·특수 빈칸은 바꿔 넣는다. 글자는 UTF-16 단위로 모았다가 한 번에 푼다(서로게이트 쌍이 안 깨지게).
     * shapes: [시작 위치, 글자모양 번호] -- 위치는 제어 문자 자리까지 센 UTF-16 단위.
     */
    static List<Paragraph.Run> paraRuns(byte[] payload, List<long[]> shapes) {
        Paragraph.Runs runs = new Paragraph.Runs();
        ByteArrayOutputStream units = new ByteArrayOutputStream();
        Map<Long, Long> bounds = new HashMap<>();
        for (long[] s : shapes) {
            bounds.put(s[0], s[1]);
        }
        Long[] cur = {shapes.isEmpty() ? null : shapes.get(0)[1]};
        int n = payload.length / 2;
        int i = 0;
        while (i < n) {
            boundary(bounds, i, cur, units, runs);
            int code = (payload[i * 2] & 0xFF) | ((payload[i * 2 + 1] & 0xFF) << 8);
            if (WIDE_CTRL.contains(code)) {
                if (code == 9) {           // 탭
                    units.write(' ');
                    units.write(0);
                }
                // 8글자 컨트롤 안쪽에 걸친 구간 시작도 놓치지 않는다
                for (int j = i + 1; j < Math.min(i + 8, n); j++) {
                    boundary(bounds, j, cur, units, runs);
                }
                i += 8;
                continue;
            }
            if (code == 10) {              // 줄 바꿈
                units.write('\n');
                units.write(0);
            } else if (code == 24) {
                units.write('-');
                units.write(0);
            } else if (code == 30 || code == 31) {   // 묶음 빈칸/고정폭 빈칸
                units.write(' ');
                units.write(0);
            } else if (code >= 32) {
                units.write(payload, i * 2, 2);
            }
            i++;
        }
        flushUnits(units, cur[0], runs);
        return runs.trimmed();
    }

    private static void boundary(Map<Long, Long> bounds, long pos, Long[] cur, ByteArrayOutputStream units,
                                 Paragraph.Runs runs) {
        Long cs = bounds.get(pos);
        if (cs != null && !cs.equals(cur[0])) {
            flushUnits(units, cur[0], runs);
            cur[0] = cs;
        }
    }

    private static void flushUnits(ByteArrayOutputStream units, Long cs, Paragraph.Runs runs) {
        if (units.size() > 0) {
            runs.add(Text.fixSymbols(decodeUtf16Replace(units.toByteArray())), cs);
            units.reset();
        }
    }

    /** 스택 항목: ctrl(컨트롤 머리, 값=컨트롤 id) / table(값=Table) / list(값=문단을 넣을 목록, null이면 버림). */
    private static final class Frame {
        final String kind;
        final int level;
        final String ctrlId;
        final Table table;
        final List<Block> list;

        Frame(String kind, int level, String ctrlId, Table table, List<Block> list) {
            this.kind = kind;
            this.level = level;
            this.ctrlId = ctrlId;
            this.table = table;
            this.list = list;
        }
    }

    /**
     * 표에 캡션("(단위: 원)" 같은 표 제목)이 달리면 CTRL_HEADER('tbl ') 아래에 캡션 LIST_HEADER(+문단)가 TABLE보다
     * 먼저, 같은 단계로 온다. 그 캡션 목록이 스택 맨 위에 남아 있으면 TABLE이 표 컨트롤 바로 아래로 안 보여서 표로
     * 안 잡히고 칸 글자가 전부 본문 문단으로 풀린다. TABLE과 같은 단계의 목록은 여기서 끝났으므로 걷어낸다.
     */
    private static boolean dropCaption(Deque<Frame> stack, int level) {
        while (!stack.isEmpty() && "list".equals(stack.peek().kind) && stack.peek().level >= level) {
            stack.pop();
        }
        return !stack.isEmpty();
    }

    /**
     * 레코드는 (태그, 단계)의 평평한 나열이다. 표는 CTRL_HEADER('tbl ') 아래 TABLE과 칸마다 LIST_HEADER가 같은
     * 단계로 이어지고, 칸의 문단은 그 LIST_HEADER와 같은 단계(PARA_HEADER)/한 단계 아래(PARA_TEXT)에 온다.
     * ctrl은 더 깊은 단계 동안, table/list는 같거나 깊은 단계 동안 유효하다.
     * 문단 하나 = PARA_HEADER(문단 모양) -> PARA_TEXT(글자) -> PARA_CHAR_SHAPE(글자 모양 구간).
     */
    private static final class Walker {
        private final List<Block> body;
        private final Limit limit;
        private final Deque<Frame> stack = new ArrayDeque<>();
        private long paraShape;
        private byte[] paraText;
        private List<Block> paraTarget;   // 이 문단을 넣을 곳(PARA_HEADER 때의 위치)
        private boolean paraOpen;

        Walker(List<Block> body, Limit limit) {
            this.body = body;
            this.limit = limit;
        }

        /** 맨 위에서 가장 가까운 list의 목록(없으면 본문). list 값이 null(머리말 등)이면 null. */
        private List<Block> container() {
            for (Frame f : stack) {   // ArrayDeque push/peek: 앞쪽이 맨 위
                if ("list".equals(f.kind)) {
                    return f.list;
                }
            }
            return body;
        }

        private void emit(List<long[]> shapes) {
            List<Block> target = paraTarget;
            if (!paraOpen || target == null) {
                paraText = null;
                paraOpen = false;
                return;
            }
            if (paraText == null) {
                // 글자 없는 문단: 본문에서만 빈 줄로(표 칸 안의 빈 문단은 버린다). 빈 줄은 연달아 넣지 않는다.
                if (target == body && (body.isEmpty() || !isEmptyParagraph(body.get(body.size() - 1)))) {
                    if (limit.topBlock()) {
                        body.add(Paragraph.empty(paraShape));
                    }
                }
            } else {
                List<Paragraph.Run> runs = paraRuns(paraText, shapes);
                String text = Paragraph.join(runs);
                if (!Text.pyStrip(text).isEmpty() && limit.take(text) && (target != body || limit.topBlock())) {
                    target.add(new Paragraph(text, paraShape, runs));
                }
            }
            paraText = null;
            paraOpen = false;
        }

        void walk(List<Record> records) throws IOException {
            List<long[]> none = new ArrayList<>();
            for (Record rec : records) {
                int tag = rec.tag;
                int level = rec.level;
                while (!stack.isEmpty()) {
                    Frame top = stack.peek();
                    if ("ctrl".equals(top.kind) && level > top.level) {
                        break;
                    }
                    if (("table".equals(top.kind) || "list".equals(top.kind)) && level >= top.level
                            && !(tag == LIST_HEADER && "list".equals(top.kind) && level == top.level)) {
                        break;
                    }
                    stack.pop();
                }

                byte[] p = rec.payload;
                if (tag == PARA_HEADER) {
                    if (paraOpen) {
                        emit(none);
                    }
                    paraShape = p.length >= 10 ? u16(p, 8) : 0;
                    paraTarget = container();
                    paraOpen = true;
                } else if (tag == PARA_TEXT) {
                    paraText = p;
                } else if (tag == PARA_CHAR_SHAPE) {
                    List<long[]> shapes = new ArrayList<>();
                    for (int k = 0; k + 8 <= p.length; k += 8) {
                        shapes.add(new long[]{u32(p, k), u32(p, k + 4)});
                    }
                    emit(shapes);
                } else if (tag == CTRL_HEADER) {
                    if (paraOpen) {   // 문단 글자 뒤에 오는 표 등: 문단부터 내보낸다
                        emit(none);
                    }
                    // 컨트롤 id는 4바이트를 거꾸로 읽은 글자("tbl ", "head", "foot" ...)
                    StringBuilder id = new StringBuilder();
                    for (int k = Math.min(4, p.length) - 1; k >= 0; k--) {
                        id.append((char) (p[k] & 0xFF));
                    }
                    stack.push(new Frame("ctrl", level, id.toString(), null, null));
                } else if (tag == TABLE && dropCaption(stack, level) && "ctrl".equals(stack.peek().kind)
                        && "tbl ".equals(stack.peek().ctrlId)) {
                    if (p.length < 8) {
                        throw new IOException("표 레코드가 너무 짧습니다");
                    }
                    Table table = new Table(u16(p, 4), u16(p, 6));
                    List<Block> target = container();
                    if (target != null && (target != body || limit.topBlock())) {
                        target.add(table);
                    }
                    stack.push(new Frame("table", level, null, table, null));
                } else if (tag == LIST_HEADER) {
                    if (paraOpen) {
                        emit(none);
                    }
                    Frame parent = stack.peek();
                    if (parent != null && "table".equals(parent.kind) && p.length >= 16) {
                        Cell cell = new Cell();
                        cell.c = u16(p, 8);
                        cell.r = u16(p, 10);
                        cell.cs = Math.max(u16(p, 12), 1);
                        cell.rs = Math.max(u16(p, 14), 1);
                        long attr = u32(p, 2);
                        cell.va = new String[]{"top", "middle", "bottom"}[(int) Math.min((attr >> 5) & 0x3, 2)];
                        if (p.length >= 20) {
                            cell.w = u32(p, 16);
                        }
                        if (p.length >= 34) {
                            cell.bf = (long) u16(p, 32);
                        }
                        parent.table.cells.add(cell);
                        stack.push(new Frame("list", level, null, null, cell.blocks));
                    } else if (parent != null && "ctrl".equals(parent.kind) && SKIP_CTRLS.contains(parent.ctrlId)) {
                        stack.push(new Frame("list", level, null, null, null));
                    } else {
                        // 글상자·각주 등: 본문 흐름에 그대로 넣는다
                        stack.push(new Frame("list", level, null, null, container()));
                    }
                }
                if (limit.truncated) {
                    return;
                }
            }
            if (paraOpen) {
                emit(none);
            }
        }
    }

    static boolean isEmptyParagraph(Block b) {
        return b instanceof Paragraph && ((Paragraph) b).isEmpty();
    }

    // ── 검색용 글자 뽑기(hwp_loader.py) ─────────────────────────────

    /**
     * 섹션의 문단 글자(PARA_TEXT)만 이어 붙인다. 검색용 로더는 넓은 컨트롤을 건너뛰지 않고 32 미만 글자만 버려서
     * 표 칸 경계가 사라지거나 컨트롤 정보가 한자처럼 섞일 수 있다 -- Python 로더와 똑같이 두었다(같은 글자가 저장되게).
     */
    static String sectionText(byte[] data) throws IOException {
        List<String> texts = new ArrayList<>();
        for (Record rec : records(data)) {
            if (rec.tag != PARA_TEXT) {
                continue;
            }
            String raw = decodeUtf16Ignore(rec.payload);
            StringBuilder chars = new StringBuilder();
            for (int k = 0; k < raw.length(); k++) {
                char ch = raw.charAt(k);
                if (ch == 10 || ch == 13) {
                    chars.append('\n');
                } else if (ch >= 32) {
                    chars.append(ch);
                }
            }
            texts.add(chars.toString());
        }
        return String.join("\n", texts);
    }

    /** UTF-16LE로 풀되 깨진 부분은 버린다(Python errors="ignore"). */
    private static String decodeUtf16Ignore(byte[] payload) {
        CharsetDecoder dec = StandardCharsets.UTF_16LE.newDecoder()
                .onMalformedInput(CodingErrorAction.IGNORE)
                .onUnmappableCharacter(CodingErrorAction.IGNORE);
        try {
            return dec.decode(ByteBuffer.wrap(payload)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return "";
        }
    }

    static List<TextPage> textPages(byte[] file) throws IOException {
        List<TextPage> pages = new ArrayList<>();
        for (Section s : sections(file)) {
            String text = sectionText(s.data);
            if (!Text.pyStrip(text).isEmpty()) {
                pages.add(new TextPage(s.no + 1, text));
            }
        }
        return pages;
    }
}
