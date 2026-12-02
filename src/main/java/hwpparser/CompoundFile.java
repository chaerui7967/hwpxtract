package hwpparser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * OLE2 복합 문서(Compound File Binary) 읽기. HWP5(.hwp)는 이 상자 안에 FileHeader, BodyText/Section0 같은
 * 스트림을 담는다. Python 쪽은 olefile 라이브러리가 하던 일인데, 외부 라이브러리 없이 JDK만으로 쓰려고 필요한 만큼만 구현했다.
 *
 * <p>구조: 512바이트 헤더 -> 섹터(512 또는 4096바이트)들. 섹터 연결은 FAT 표, 4096바이트보다 작은 스트림은
 * 루트의 "미니 스트림" 안에 64바이트 단위로(미니 FAT) 들어 있다. 디렉터리 항목(128바이트)은 이름·종류·시작 섹터·크기와
 * 형제(왼쪽/오른쪽)·자식 번호로 트리를 이룬다.
 */
public final class CompoundFile {

    static final byte[] SIGNATURE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    private static final int END_OF_CHAIN = 0xFFFFFFFE;
    private static final int FREE_SECT = 0xFFFFFFFF;
    private static final int NO_STREAM = 0xFFFFFFFF;
    private static final int TYPE_STORAGE = 1;
    private static final int TYPE_STREAM = 2;
    private static final int TYPE_ROOT = 5;

    /** 디렉터리 항목 하나(스트림 또는 폴더). */
    public static final class Entry {
        final int id;
        public final String name;
        final int type;
        final int left;
        final int right;
        final int child;
        final int start;
        final long size;

        Entry(int id, String name, int type, int left, int right, int child, int start, long size) {
            this.id = id;
            this.name = name;
            this.type = type;
            this.left = left;
            this.right = right;
            this.child = child;
            this.start = start;
            this.size = size;
        }

        public boolean isStream() {
            return type == TYPE_STREAM;
        }

        public boolean isStorage() {
            return type == TYPE_STORAGE || type == TYPE_ROOT;
        }
    }

    private final byte[] data;
    private final int sectorSize;
    private final int miniSectorSize;
    private final long miniCutoff;
    private final int[] fat;
    private final int[] miniFat;
    private final List<Entry> entries = new ArrayList<>();
    private byte[] miniStream;

    public CompoundFile(byte[] data) throws IOException {
        this.data = data;
        if (data.length < 512 || !startsWith(data, SIGNATURE)) {
            throw new IOException("not an OLE2 structured storage file");
        }
        ByteBuffer h = ByteBuffer.wrap(data, 0, 512).order(ByteOrder.LITTLE_ENDIAN);
        int sectorShift = h.getShort(0x1E) & 0xFFFF;
        int miniShift = h.getShort(0x20) & 0xFFFF;
        if (sectorShift < 7 || sectorShift > 16 || miniShift > sectorShift) {
            throw new IOException("OLE2 헤더가 이상합니다(섹터 크기)");
        }
        sectorSize = 1 << sectorShift;
        miniSectorSize = 1 << miniShift;
        int numFatSectors = h.getInt(0x2C);
        int firstDirSector = h.getInt(0x30);
        miniCutoff = h.getInt(0x38) & 0xFFFFFFFFL;
        int firstMiniFat = h.getInt(0x3C);
        int numMiniFat = h.getInt(0x40);
        int firstDifat = h.getInt(0x44);
        int numDifat = h.getInt(0x48);

        // 1) FAT 섹터 번호 목록(DIFAT): 헤더 안 109개 + 이어지는 DIFAT 섹터들
        List<Integer> fatSectors = new ArrayList<>();
        for (int i = 0; i < 109 && fatSectors.size() < numFatSectors; i++) {
            int s = h.getInt(0x4C + i * 4);
            if (s >= 0) {
                fatSectors.add(s);
            }
        }
        int difat = firstDifat;
        int perDifat = sectorSize / 4 - 1;
        Set<Integer> seen = new HashSet<>();
        for (int n = 0; n < numDifat && difat >= 0 && seen.add(difat); n++) {
            ByteBuffer b = sector(difat);
            for (int i = 0; i < perDifat && fatSectors.size() < numFatSectors; i++) {
                int s = b.getInt(i * 4);
                if (s >= 0) {
                    fatSectors.add(s);
                }
            }
            difat = b.getInt(perDifat * 4);
        }

        // 2) FAT 표
        int perSector = sectorSize / 4;
        fat = new int[fatSectors.size() * perSector];
        for (int k = 0; k < fatSectors.size(); k++) {
            ByteBuffer b = sector(fatSectors.get(k));
            for (int i = 0; i < perSector; i++) {
                fat[k * perSector + i] = b.getInt(i * 4);
            }
        }

        // 3) 미니 FAT 표
        byte[] miniFatBytes = numMiniFat > 0 ? readChain(firstMiniFat, -1) : new byte[0];
        ByteBuffer mf = ByteBuffer.wrap(miniFatBytes).order(ByteOrder.LITTLE_ENDIAN);
        miniFat = new int[miniFatBytes.length / 4];
        for (int i = 0; i < miniFat.length; i++) {
            miniFat[i] = mf.getInt(i * 4);
        }

        // 4) 디렉터리
        byte[] dir = readChain(firstDirSector, -1);
        ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
        for (int off = 0, id = 0; off + 128 <= dir.length; off += 128, id++) {
            int nameLen = d.getShort(off + 0x40) & 0xFFFF;
            int type = dir[off + 0x42] & 0xFF;
            String name = "";
            if (nameLen >= 2 && nameLen <= 64) {
                name = new String(dir, off, nameLen - 2, StandardCharsets.UTF_16LE);
            }
            long size = sectorSize == 512 ? (d.getInt(off + 0x78) & 0xFFFFFFFFL) : d.getLong(off + 0x78);
            entries.add(new Entry(id, name, type, d.getInt(off + 0x44), d.getInt(off + 0x48), d.getInt(off + 0x4C),
                    d.getInt(off + 0x74), size));
        }
        if (entries.isEmpty() || entries.get(0).type != TYPE_ROOT) {
            throw new IOException("OLE2 루트 항목이 없습니다");
        }
    }

    public Entry root() {
        return entries.get(0);
    }

    /** 폴더(storage) 바로 아래 항목들. 형제는 이름 순 트리(왼쪽/오른쪽)로 이어져 있어서 그 트리를 다 돈다. */
    public List<Entry> children(Entry storage) {
        List<Entry> out = new ArrayList<>();
        collect(storage.child, out, new HashSet<Integer>());
        return out;
    }

    private void collect(int id, List<Entry> out, Set<Integer> seen) {
        if (id == NO_STREAM || id < 0 || id >= entries.size() || !seen.add(id)) {
            return;
        }
        Entry e = entries.get(id);
        collect(e.left, out, seen);
        out.add(e);
        collect(e.right, out, seen);
    }

    /** 경로("BodyText", "Section0" 처럼 단계별 이름)로 항목 찾기. 이름은 대소문자를 가리지 않는다(OLE2 규칙). */
    public Entry find(String... path) {
        Entry cur = root();
        for (String part : path) {
            Entry next = null;
            for (Entry c : children(cur)) {
                if (c.name.equalsIgnoreCase(part)) {
                    next = c;
                    break;
                }
            }
            if (next == null) {
                return null;
            }
            cur = next;
        }
        return cur;
    }

    /** 스트림 내용 전체. */
    public byte[] read(Entry e) throws IOException {
        if (!e.isStream()) {
            throw new IOException("스트림이 아닙니다: " + e.name);
        }
        if (e.size < miniCutoff) {
            return readMini(e.start, e.size);
        }
        return readChain(e.start, e.size);
    }

    private byte[] readMini(int start, long size) throws IOException {
        if (miniStream == null) {
            Entry r = root();
            miniStream = readChain(r.start, r.size);
        }
        byte[] out = new byte[(int) size];
        int pos = 0;
        int s = start;
        Set<Integer> seen = new HashSet<>();
        while (pos < size) {
            if (s < 0 || s >= miniFat.length || !seen.add(s)) {
                throw new IOException("미니 스트림 연결이 끊겼습니다");
            }
            int off = s * miniSectorSize;
            int n = (int) Math.min(miniSectorSize, size - pos);
            if (off + n > miniStream.length) {
                throw new IOException("미니 스트림 범위를 벗어났습니다");
            }
            System.arraycopy(miniStream, off, out, pos, n);
            pos += n;
            s = miniFat[s];
        }
        return out;
    }

    /** FAT로 이어진 섹터들을 읽는다. size가 -1이면 체인 끝까지. */
    private byte[] readChain(int start, long size) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(size > 0 ? (int) size : sectorSize);
        int s = start;
        Set<Integer> seen = new HashSet<>();
        while (s != END_OF_CHAIN && s != FREE_SECT && (size < 0 || out.size() < size)) {
            if (s < 0 || s >= fat.length || !seen.add(s)) {
                throw new IOException("섹터 연결이 끊겼습니다(" + s + ")");
            }
            long off = (long) (s + 1) * sectorSize;
            if (off >= data.length) {
                throw new IOException("섹터가 파일 밖을 가리킵니다(" + s + ")");
            }
            int n = (int) Math.min(sectorSize, data.length - off);
            if (size >= 0) {
                n = (int) Math.min(n, size - out.size());
            }
            out.write(data, (int) off, n);
            s = fat[s];
        }
        if (size >= 0 && out.size() < size) {
            throw new IOException("스트림이 예상보다 짧습니다");
        }
        return out.toByteArray();
    }

    private ByteBuffer sector(int s) throws IOException {
        long off = (long) (s + 1) * sectorSize;
        if (s < 0 || off + sectorSize > data.length) {
            throw new IOException("섹터가 파일 밖을 가리킵니다(" + s + ")");
        }
        return ByteBuffer.wrap(data, (int) off, sectorSize).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
