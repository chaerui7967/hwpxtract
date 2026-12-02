package hwpparser.web;

import hwpparser.HwpParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * kordoc(Node.js, MIT)의 레이아웃 렌더로 HWP·HWPX·HWX를 원본 모양 HTML로 만든다.
 * sample/첨부뷰어_kit 의 java/src/kr/viewer/KordocRenderer.java(원본은 python/app/kordocview.py)를 옮겼다.
 *
 * <pre>
 * node &lt;kordoc&gt;/dist/cli.js render &lt;파일&gt; --format html -o &lt;결과.html&gt; --silent   (KORDOC_OFFLINE=1)
 * </pre>
 * <ul>
 *   <li>결과는 cacheDir/&lt;SHA-256&gt;_k&lt;kordoc판&gt;.html 로 저장해 두고 다시 쓴다(판이 바뀌면 새로 만든다).</li>
 *   <li>실패도 .failed로 적어 같은 파일을 매번 다시 그리지 않는다.</li>
 *   <li>같은 파일을 동시에 여러 번 요청해도 한 번만 그린다(파일별 잠금). 90초 넘으면 끊는다.</li>
 *   <li>저장분이 1GB를 넘으면 오래된 것부터 지운다.</li>
 *   <li>한글 XML(HWPML)은 kordoc 렌더가 지원하지 않는다 -> 부르는 쪽이 글자·표 미리보기로 대신한다.</li>
 * </ul>
 */
public final class KordocRenderer {

    /** kordoc 결과 HTML 응답에 붙이는 CSP(결과에는 스크립트가 없고 그림은 data: URI). */
    public static final String CSP =
            "default-src 'none'; img-src data:; font-src data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'";

    /** 렌더 결과. html이 null이면 reason에 이유. */
    public static final class Result {
        public final Path html;
        public final String reason;

        Result(Path html, String reason) {
            this.html = html;
            this.reason = reason;
        }

        public boolean ok() {
            return html != null;
        }
    }

    private final Path node;
    private final Path cli;
    private final Path cacheDir;
    private final long timeoutSec;
    private final long cacheLimitBytes;
    private volatile String version;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private static final AtomicLong SEQ = new AtomicLong();

    public KordocRenderer(Path node, Path cli, Path cacheDir) {
        this(node, cli, cacheDir, 90, 1024L * 1024 * 1024);
    }

    public KordocRenderer(Path node, Path cli, Path cacheDir, long timeoutSec, long cacheLimitBytes) {
        this.node = node;
        this.cli = cli;
        this.cacheDir = cacheDir;
        this.timeoutSec = timeoutSec;
        this.cacheLimitBytes = cacheLimitBytes;
    }

    /**
     * 엔진 폴더에서 node.exe와 cli.js를 찾는다. 모양(sample/첨부뷰어_kit/engine 과 같음):
     * <pre>
     * home/node-v22.x.x-win-x64/node.exe   (또는 home/node/node.exe, home/node.exe)
     * home/node_modules/kordoc/dist/cli.js
     * </pre>
     * 한 단계 아래 폴더(home/engine/...)도 본다. 못 찾으면 null.
     */
    public static Path[] findEngine(File home) {
        if (home == null || !home.isDirectory()) {
            return null;
        }
        List<File> roots = new ArrayList<>();
        roots.add(home);
        File[] subs = home.listFiles(File::isDirectory);
        if (subs != null) {
            Arrays.sort(subs);
            roots.addAll(Arrays.asList(subs));
        }
        for (File r : roots) {
            File cli = new File(r, "node_modules/kordoc/dist/cli.js");
            if (!cli.isFile()) {
                continue;
            }
            List<File> nodes = new ArrayList<>();
            File[] dirs = r.listFiles(f -> f.isDirectory() && (f.getName().equals("node") || f.getName().startsWith("node-v")));
            if (dirs != null) {
                Arrays.sort(dirs);
                for (File d : dirs) {
                    nodes.add(new File(d, "node.exe"));
                    nodes.add(new File(d, "bin/node"));
                }
            }
            nodes.add(new File(r, "node.exe"));
            for (File n : nodes) {
                if (n.isFile()) {
                    return new Path[]{n.toPath(), cli.toPath()};
                }
            }
        }
        return null;
    }

    /** 엔진을 쓸 수 있으면 판 번호(예: "4.25.20"), 아니면 null. 한 번 성공하면 기억한다. */
    public String version() {
        if (version != null) {
            return version;
        }
        if (node == null || cli == null || !Files.isRegularFile(node) || !Files.isRegularFile(cli)) {
            return null;
        }
        try {
            Exec r = exec(Arrays.asList(node.toString(), cli.toString(), "--version"), 60, null);
            if (r.code == 0 && !r.out.trim().isEmpty()) {
                String[] lines = r.out.trim().split("\\R");
                version = lines[lines.length - 1].trim();
            }
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return version;
    }

    public Path node() {
        return node;
    }

    /**
     * @param src    저장된 파일(확장자가 없어도 된다 -- 내용으로 판단)
     * @param sha256 파일 해시(모르면 "" -> 여기서 계산)
     */
    public Result render(File src, String sha256) throws IOException, InterruptedException {
        String ver = version();
        if (ver == null) {
            return new Result(null, "kordoc 엔진(node, cli.js)을 찾지 못했습니다.");
        }
        String sha = (sha256 == null || sha256.isEmpty()) ? sha256(src) : sha256;
        String safeVer = ver.replaceAll("[^0-9A-Za-z.-]", "");
        Files.createDirectories(cacheDir);
        Path out = cacheDir.resolve(sha + "_k" + safeVer + ".html");
        Path failed = cacheDir.resolve(sha + "_k" + safeVer + ".failed");

        Object lock = locks.computeIfAbsent(sha, k -> new Object());
        synchronized (lock) {
            if (Files.isRegularFile(out) && Files.size(out) > 0) {
                touch(out);
                return new Result(out, "");
            }
            if (Files.isRegularFile(failed)) {
                return new Result(null, new String(Files.readAllBytes(failed), StandardCharsets.UTF_8));
            }
            // kordoc은 확장자로 형식을 고르므로, 내용에 맞는 확장자를 붙인 임시 사본을 만든다
            HwpParser.Format kind = HwpParser.detect(src);
            byte[] body = null;
            String ext;
            switch (kind) {
                case HWX:
                    body = HwpParser.hwxInner(Files.readAllBytes(src.toPath()));
                    if (body == null) {
                        return fail(failed, "전자결재 문서(.hwx) 안에서 한글 본문을 찾지 못했습니다.");
                    }
                    ext = ".hwp";
                    break;
                case HWP5:
                    ext = ".hwp";
                    break;
                case ZIP:
                    ext = ".hwpx";
                    break;
                default:
                    return fail(failed, "원본 모양 렌더는 HWP·HWPX·HWX만 됩니다(이 파일: " + kind + ").");
            }
            String tag = sha + "." + Long.toHexString(System.nanoTime()) + "-" + SEQ.incrementAndGet();
            Path tmpSrc = cacheDir.resolve(tag + ".src" + ext);
            Path tmpOut = cacheDir.resolve(tag + ".tmp.html");
            try {
                if (body != null) {
                    Files.write(tmpSrc, body);
                } else {
                    Files.copy(src.toPath(), tmpSrc, StandardCopyOption.REPLACE_EXISTING);
                }
                Exec r = exec(Arrays.asList(node.toString(), cli.toString(), "render", tmpSrc.toString(),
                        "--format", "html", "-o", tmpOut.toString(), "--silent"), timeoutSec, cacheDir.toFile());
                if (r.timedOut) {
                    return fail(failed, timeoutSec + "초 안에 끝나지 않았습니다.");
                }
                if (r.code != 0 || !Files.isRegularFile(tmpOut) || Files.size(tmpOut) == 0) {
                    String msg = r.out.trim().isEmpty() ? "종료 코드 " + r.code : r.out.trim();
                    return fail(failed, msg.length() > 500 ? msg.substring(msg.length() - 500) : msg);
                }
                Files.move(tmpOut, out, StandardCopyOption.REPLACE_EXISTING);
                prune();
                return new Result(out, "");
            } finally {
                Files.deleteIfExists(tmpSrc);
                Files.deleteIfExists(tmpOut);
            }
        }
    }

    /** 파일을 지울 때: 같은 해시를 쓰는 파일이 더 없으면 불러서 저장분을 지운다. */
    public void forget(String sha256) throws IOException {
        if (sha256 == null || !sha256.matches("[0-9a-f]{64}") || !Files.isDirectory(cacheDir)) {
            return;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(cacheDir, sha256 + "_*")) {
            for (Path p : ds) {
                Files.deleteIfExists(p);
            }
        }
    }

    private Result fail(Path failed, String reason) throws IOException {
        Files.write(failed, reason.getBytes(StandardCharsets.UTF_8));
        return new Result(null, reason);
    }

    /** 최근에 본 것이 늦게 지워지게 수정 시각을 갱신한다. */
    private static void touch(Path p) {
        try {
            Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
            // 정리 순서에만 쓰므로 무시
        }
    }

    /** 저장분이 한도를 넘으면 오래된 것부터 지운다. */
    private void prune() {
        try {
            List<Path> files = new ArrayList<>();
            long total = 0;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(cacheDir, "*.html")) {
                for (Path p : ds) {
                    files.add(p);
                    total += Files.size(p);
                }
            }
            if (total <= cacheLimitBytes) {
                return;
            }
            files.sort((a, b) -> {
                try {
                    return Files.getLastModifiedTime(a).compareTo(Files.getLastModifiedTime(b));
                } catch (IOException e) {
                    return 0;
                }
            });
            for (Path p : files) {
                if (total <= cacheLimitBytes) {
                    break;
                }
                long size = Files.size(p);
                Files.deleteIfExists(p);
                total -= size;
            }
        } catch (IOException ignored) {
            // 정리 실패는 무시
        }
    }

    // ── 프로세스 실행 ─────────────────────────────────────

    private static final class Exec {
        int code = -1;
        String out = "";
        boolean timedOut;
    }

    private static Exec exec(List<String> cmd, long timeoutSec, File cwd) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);   // 인자를 배열로(shell을 거치지 않음 -> 파일 이름에 따옴표·공백이 있어도 안전)
        pb.redirectErrorStream(true);
        pb.environment().put("KORDOC_OFFLINE", "1");   // 외부 통신 차단
        pb.environment().put("NO_COLOR", "1");
        if (cwd != null) {
            pb.directory(cwd);
        }
        Process p = pb.start();
        p.getOutputStream().close();
        Exec r = new Exec();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    synchronized (buf) {
                        if (buf.size() < 64 * 1024) {
                            buf.write(b, 0, n);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 프로세스가 끝나면 닫힌다
            }
        });
        reader.setDaemon(true);
        reader.start();
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            r.timedOut = true;
            return r;
        }
        reader.join(2000);
        r.code = p.exitValue();
        synchronized (buf) {
            r.out = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
        return r;
    }

    public static String sha256(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file.toPath())) {
                byte[] b = new byte[1 << 16];
                int n;
                while ((n = in.read(b)) > 0) {
                    md.update(b, 0, n);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) {
                sb.append(String.format("%02x", x));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
