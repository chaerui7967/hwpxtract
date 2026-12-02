package hwpparser;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 명령줄 실행: hwp/hwpx 파일(또는 폴더)을 읽어 결과를 파일로 저장한다.
 *
 * <pre>
 * java -jar hwp-parser.jar [--out 결과폴더] 파일또는폴더...
 * </pre>
 *
 * 파일마다 &lt;결과폴더&gt;/&lt;파일이름&gt;/ 아래에:
 * <ul>
 *   <li>preview.html -- 브라우저로 여는 미리보기(문단·표)</li>
 *   <li>preview.json -- 미리보기 데이터(챗봇 미리보기 API의 "preview"와 같은 모양)</li>
 *   <li>text.json    -- 검색용으로 뽑은 글자(챗봇이 조각으로 나눠 벡터DB·DB에 저장하기 전 단계)</li>
 *   <li>text.txt     -- text.json을 사람이 읽기 쉽게</li>
 * </ul>
 * 그리고 &lt;결과폴더&gt;/index.html에 전체 목록.
 */
public final class Main {

    public static void main(String[] args) throws IOException {
        PrintStream out = new PrintStream(System.out, true, "UTF-8");
        File outDir = new File("out");
        List<File> inputs = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if ("--out".equals(args[i]) && i + 1 < args.length) {
                outDir = new File(args[++i]);
            } else if ("-h".equals(args[i]) || "--help".equals(args[i])) {
                usage(out);
                return;
            } else {
                inputs.add(new File(args[i]));
            }
        }
        List<File> files = new ArrayList<>();
        for (File f : inputs) {
            collect(f, files, out);
        }
        if (files.isEmpty()) {
            usage(out);
            System.exit(1);
        }
        Files.createDirectories(outDir.toPath());

        StringBuilder index = new StringBuilder();
        index.append("<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><title>hwp 파서 결과</title><style>")
             .append(ResultWriter.INDEX_STYLE).append("</style></head><body><h1>hwp/hwpx 파서 결과</h1>")
             .append(ResultWriter.INDEX_HEADER);

        int ok = 0;
        Set<String> used = new HashSet<>();
        for (File f : files) {
            String name = folderName(f, used);
            File dir = new File(outDir, name);
            ResultWriter.Summary s = ResultWriter.write(f, dir);
            if (s.ok) {
                ok++;
            }
            out.printf(Locale.ROOT, "[%s] %s%n    형식 %s, 읽은 방법 %s, 블록 %d, 표 %d, 검색글자 %s, %dms%n    -> %s%n",
                    s.status, f.getName(), s.format, s.parsedBy, s.blocks, s.tables, s.textInfo, s.ms,
                    new File(dir, "preview.html").getPath());
            index.append(ResultWriter.indexRow(name, f.getName(), s));
        }
        index.append("</table></body></html>");
        write(new File(outDir, "index.html"), index.toString());
        out.printf("%n%d개 중 %d개 미리보기 성공. 결과 목록: %s%n", files.size(), ok, new File(outDir, "index.html").getAbsolutePath());
    }

    private static void usage(PrintStream out) {
        out.println("사용법: java -jar hwp-parser.jar [--out 결과폴더] 파일또는폴더...");
        out.println("  폴더를 주면 안의 .hwp/.hwpx/.hwt/.hml 파일을 모두(하위 폴더 포함) 읽습니다.");
    }

    private static void collect(File f, List<File> files, PrintStream out) {
        if (f.isDirectory()) {
            File[] list = f.listFiles();
            if (list == null) {
                return;
            }
            Arrays.sort(list);
            for (File c : list) {
                if (c.isDirectory()) {
                    collect(c, files, out);
                } else {
                    String ext = HwpParser.ext(c);
                    if (HwpParser.hwpExt(ext)) {
                        files.add(c);
                    }
                }
            }
        } else if (f.isFile()) {
            files.add(f);
        } else {
            out.println("없는 파일: " + f.getPath());
        }
    }

    /** 결과 폴더 이름: 파일 이름에서 폴더에 못 쓰는 글자를 바꾸고, 겹치면 번호를 붙인다. */
    private static String folderName(File f, Set<String> used) {
        String base = f.getName().replaceAll("[\\\\/:*?\"<>|]", "_");
        String name = base;
        for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
            name = base + " (" + n + ")";
        }
        return name;
    }

    private static void write(File f, String s) throws IOException {
        ResultWriter.write(f, s);
    }
}
