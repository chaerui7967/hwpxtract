package hwpparser.web;

import hwpparser.HtmlView;
import hwpparser.HwpParser;
import hwpparser.Json;
import hwpparser.Preview;
import hwpparser.ResultWriter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.Part;

/**
 * 톰캣에서 도는 hwp/hwpx 파서 웹 화면 + 첨부 뷰어(sample/첨부뷰어_kit 기능을 Java로).
 *
 * <pre>
 * GET  /                               올리기 화면 + 올린 파일 목록(보기 -> 뷰어 창)
 * POST /upload                         파일 올리기(여러 개 가능) -> 파싱 -> 결과 폴더에 저장 -> 목록에서 뷰어로 열기
 * POST /api/preview                    파일 하나를 받아 JSON으로 바로 돌려준다(저장 안 함)
 * GET  /result/{id}/download[?inline=1] 원본 내려받기(inline=1이면 PDF를 브라우저 안에서 -- pdf.js 뷰어가 읽는다)
 * GET  /result/{id}/preview[?mode=simple]
 *                                      HWP·HWPX·HWX: kordoc 원본 모양 -> 안 되면 글자·표·서식 미리보기(Java 파서)
 *                                      한글 XML: 글자·표·서식 미리보기. mode=simple이면 처음부터 글자·표 미리보기
 * GET  /result/{id}/{파일}              저장된 결과(preview.html, preview.json, text.json, text.txt, original)
 * GET  /pdfjs/viewer.html?file=...     내장 PDF 뷰어(pdf.js 6.5.438). 나머지 /pdfjs/... 는 WEB-INF/viewer/pdfjs.zip에서
 * GET  /viewer/viewer.js, viewer.css   뷰어 창 스크립트·스타일
 * </pre>
 *
 * 설정(시스템 속성 -> web.xml context-param 순):
 * <ul>
 *   <li>hwp.results   -- 결과 저장 폴더(없으면 임시폴더/hwp-results)</li>
 *   <li>kordoc.home   -- kordoc 엔진 폴더(node-v*-win-x64/node.exe + node_modules/kordoc). 또는 kordoc.node, kordoc.cli로 직접.
 *                        없으면 원본 모양 없이 글자·표 미리보기만 한다.</li>
 *   <li>preview.cache -- 원본 모양 HTML 저장 폴더(없으면 결과 폴더/.preview-cache)</li>
 * </ul>
 */
public class ParserServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Pattern ID = Pattern.compile("[0-9A-Za-z-]{1,64}");
    private static final List<String> RESULT_FILES = Arrays.asList("preview.html", "preview.json", "text.json", "text.txt");
    /** 미리보기 응답 CSP(글자·표 미리보기는 스크립트·그림 없이 인라인 스타일만). */
    private static final String SIMPLE_CSP = "default-src 'none'; style-src 'unsafe-inline'";

    private static final Map<String, String> PDFJS_TYPES = new HashMap<>();

    static {
        String[] t = {".mjs", "text/javascript", ".js", "text/javascript", ".css", "text/css", ".html", "text/html; charset=UTF-8",
            ".wasm", "application/wasm", ".svg", "image/svg+xml", ".png", "image/png", ".gif", "image/gif",
            ".bcmap", "application/octet-stream", ".pfb", "application/octet-stream", ".ttf", "font/ttf",
            ".icc", "application/vnd.iccprofile"};
        for (int i = 0; i < t.length; i += 2) {
            PDFJS_TYPES.put(t[i], t[i + 1]);
        }
    }

    private File results;
    private transient KordocRenderer kordoc;   // 엔진이 없으면 null
    private volatile Map<String, byte[]> pdfjs;

    @Override
    public void init() throws ServletException {
        String dir = setting("hwp.results");
        if (dir.isEmpty()) {
            dir = new File(System.getProperty("java.io.tmpdir"), "hwp-results").getPath();
        }
        results = new File(dir).getAbsoluteFile();
        if (!results.isDirectory() && !results.mkdirs()) {
            throw new ServletException("결과 폴더를 만들 수 없습니다: " + results);
        }
        log("hwp 파서 결과 폴더: " + results);

        String cache = setting("preview.cache");
        Path cacheDir = (cache.isEmpty() ? new File(results, ".preview-cache") : new File(cache)).getAbsoluteFile().toPath();
        Path node = null;
        Path cli = null;
        if (!setting("kordoc.node").isEmpty() && !setting("kordoc.cli").isEmpty()) {
            node = new File(setting("kordoc.node")).toPath();
            cli = new File(setting("kordoc.cli")).toPath();
        } else if (!setting("kordoc.home").isEmpty()) {
            Path[] found = KordocRenderer.findEngine(new File(setting("kordoc.home")));
            if (found != null) {
                node = found[0];
                cli = found[1];
            }
        }
        if (node != null) {
            kordoc = new KordocRenderer(node, cli, cacheDir);
            log("kordoc 엔진: " + node + " / " + cli + " (원본 모양 저장: " + cacheDir + ")");
        } else {
            log("kordoc 엔진 없음 -- 한글 미리보기는 글자·표·서식만 (kordoc.home을 주면 원본 모양)");
        }
    }

    /** 시스템 속성 -> web.xml context-param. 없으면 "". */
    private String setting(String key) {
        String v = System.getProperty(key);
        if (v == null || v.trim().isEmpty()) {
            v = getServletContext().getInitParameter(key);
        }
        return v == null ? "" : v.trim();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setHeader("X-Content-Type-Options", "nosniff");
        String path = path(req);
        if (path.isEmpty() || "/".equals(path) || "/index.html".equals(path) || "/result/index.html".equals(path)
                || "/result".equals(path) || "/result/".equals(path)) {
            if (!path.isEmpty() && !"/".equals(path)) {
                resp.sendRedirect(req.getContextPath() + "/");
                return;
            }
            index(req, resp);
        } else if (path.startsWith("/result/")) {
            result(path.substring("/result/".length()), req, resp);
        } else if ("/pdfjs/viewer.html".equals(path)) {
            resource("/WEB-INF/viewer/pdfjs_viewer.html", "text/html; charset=UTF-8", resp);
        } else if (path.startsWith("/pdfjs/")) {
            pdfjsFile(path.substring("/pdfjs/".length()), resp);
        } else if ("/viewer/viewer.js".equals(path)) {
            resource("/WEB-INF/viewer/viewer.js", "text/javascript; charset=UTF-8", resp);
        } else if ("/viewer/viewer.css".equals(path)) {
            resource("/WEB-INF/viewer/viewer.css", "text/css; charset=UTF-8", resp);
        } else {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        req.setCharacterEncoding("UTF-8");   // 한글 파일 이름이 깨지지 않게(getParts 전에)
        String path = path(req);
        if ("/upload".equals(path)) {
            upload(req, resp);
        } else if ("/api/preview".equals(path)) {
            apiPreview(req, resp);
        } else {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private static String path(HttpServletRequest req) {
        return req.getRequestURI().substring(req.getContextPath().length());
    }

    // ---------------------------------------------------------------- 올리기

    private void upload(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        List<String> ids = new ArrayList<>();
        for (Part part : req.getParts()) {
            String name = fileName(part);
            if (!"file".equals(part.getName()) || name.isEmpty()) {
                continue;
            }
            String id = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date()) + "-"
                    + UUID.randomUUID().toString().substring(0, 8);
            File dir = new File(results, id);
            Files.createDirectories(dir.toPath());
            // 원본은 원래 이름으로 저장해야 확장자 판별과 doc_meta.title이 CLI와 똑같이 나온다
            File src = storedFile(dir, name);
            try (InputStream in = part.getInputStream()) {
                Files.copy(in, src.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            ResultWriter.Summary s = ResultWriter.write(src, dir);
            saveMeta(dir, name, src.getName(), s, KordocRenderer.sha256(src));
            log(String.format("[%s] %s -> %s (%dms)", s.status, name, dir, s.ms));
            ids.add(id);
        }
        // 하나면 목록에서 바로 뷰어로 연다
        resp.sendRedirect(req.getContextPath() + "/" + (ids.size() == 1 ? "?open=" + ids.get(0) : ""));
    }

    /** 파일 하나를 받아 저장 없이 JSON으로 돌려준다: {"file": 이름, "format": ..., "preview": {...}} */
    private void apiPreview(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        Part part = req.getPart("file");
        String name = part == null ? "" : fileName(part);
        resp.setContentType("application/json; charset=UTF-8");
        if (name.isEmpty()) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\": \"file 필드로 파일을 보내 주세요\"}");
            return;
        }
        File tmpDir = Files.createTempDirectory("hwp-api").toFile();
        File src = storedFile(tmpDir, name);
        try {
            try (InputStream in = part.getInputStream()) {
                Files.copy(in, src.toPath());
            }
            HwpParser.Format format = HwpParser.detect(src);
            Preview p = HwpParser.preview(src);
            resp.getWriter().write("{\"file\": " + Json.quote(name) + ", \"format\": \"" + format
                    + "\", \"preview\": " + p.toJson(false) + "}");
        } finally {
            Files.deleteIfExists(src.toPath());
            Files.deleteIfExists(tmpDir.toPath());
        }
    }

    /**
     * 올린 파일을 저장할 자리: 원래 이름 그대로. 다만 리눅스에서 로케일이 UTF-8이 아니면(systemd 서비스에 LANG이 없을 때 등)
     * JVM이 한글 파일 이름을 디스크 이름으로 못 바꿔 InvalidPathException이 난다 -> 그때는 "original.확장자"로 저장하고
     * 원래 이름은 meta.properties(file)에만 둔다. (LANG=C.UTF-8 등으로 띄우면 원래 이름 그대로 저장된다)
     */
    private static File storedFile(File dir, String name) {
        File f = new File(dir, name);
        try {
            Path p = f.toPath();
            if (p.getFileName().toString().equals(name)) {
                return f;
            }
        } catch (java.nio.file.InvalidPathException e) {
            // 아래로
        }
        String ext = ext(name).replaceAll("[^0-9a-z]", "");
        return new File(dir, ext.isEmpty() ? "original" : "original." + ext);
    }

    /** 결과 폴더의 원본 파일(meta의 stored, 없으면 옛 결과처럼 file 이름). */
    private static File original(File dir, Properties m) {
        String stored = m.getProperty("stored", m.getProperty("file", ""));
        return stored.isEmpty() ? null : new File(dir, stored);
    }

    /** 브라우저가 보낸 파일 이름에서 경로를 떼고, 폴더에 못 쓰는 글자를 바꾼다. */
    private static String fileName(Part part) {
        String n = part.getSubmittedFileName();
        if (n == null) {
            return "";
        }
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1).trim();
        n = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_");
        if (n.equals(".") || n.equals("..")) {
            return "";
        }
        return n.length() > 200 ? n.substring(n.length() - 200) : n;
    }

    // ---------------------------------------------------------------- 목록

    private void saveMeta(File dir, String name, String stored, ResultWriter.Summary s, String sha256) throws IOException {
        Properties m = new Properties();
        m.setProperty("file", name);
        m.setProperty("stored", stored);
        m.setProperty("format", String.valueOf(s.format));
        m.setProperty("status", s.status);
        m.setProperty("parsedBy", s.parsedBy);
        m.setProperty("blocks", String.valueOf(s.blocks));
        m.setProperty("tables", String.valueOf(s.tables));
        m.setProperty("textInfo", s.textInfo);
        m.setProperty("ms", String.valueOf(s.ms));
        m.setProperty("ok", String.valueOf(s.ok));
        m.setProperty("sha256", sha256);
        m.setProperty("time", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        try (Writer w = Files.newBufferedWriter(new File(dir, "meta.properties").toPath(), StandardCharsets.UTF_8)) {
            m.store(w, null);
        }
    }

    private Properties meta(File dir) {
        Properties m = new Properties();
        File f = new File(dir, "meta.properties");
        if (f.isFile()) {
            try (Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
                m.load(r);
            } catch (IOException e) {
                // 목록에서만 쓰므로 무시
            }
        }
        return m;
    }

    private void index(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String ctx = req.getContextPath();
        String engine = kordoc == null ? null : kordoc.version();
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>hwp 파서 (톰캣)</title><style>")
          .append(ResultWriter.INDEX_STYLE)
          .append(".box{background:#f4f6fa;border:1px solid #dde1e8;border-radius:8px;padding:16px;margin:12px 0 24px;max-width:760px}")
          .append("button{padding:6px 16px;font-size:14px}.sub{color:#5d6677;font-size:13px}code{background:#eef0f4;padding:1px 4px}")
          .append(".eng{display:inline-block;padding:1px 8px;border-radius:10px;font-size:12px}.on{background:#e3f6ec;color:#1b6b43}.off{background:#f1f1f1;color:#5d6677}")
          .append("</style><link rel=\"stylesheet\" href=\"").append(esc(ctx)).append("/viewer/viewer.css\">")
          .append("<script src=\"").append(esc(ctx)).append("/viewer/viewer.js\" defer></script>")
          .append("</head><body><h1>hwp/hwpx 파서 (톰캣)</h1>")
          .append("<p class=\"sub\">서버: ").append(esc(getServletContext().getServerInfo()))
          .append(" · 결과 저장 폴더: <code>").append(esc(results.getPath())).append("</code><br>원본 모양 미리보기: ");
        if (engine != null) {
            sb.append("<span class=\"eng on\">kordoc ").append(esc(engine)).append("</span>");
        } else {
            sb.append("<span class=\"eng off\">엔진 없음</span> 글자·표·서식 미리보기만 (kordoc.home 설정 시 원본 모양)");
        }
        sb.append("</p>")
          .append("<form class=\"box\" method=\"post\" action=\"").append(esc(ctx))
          .append("/upload\" enctype=\"multipart/form-data\"><b>파일 올리기</b> (.hwp/.hwpx/.hml/.hwx/.pdf, 여러 개 가능)<br><br>")
          .append("<input type=\"file\" name=\"file\" multiple accept=\".hwp,.hwpx,.hwt,.hml,.hwx,.pdf\" required> ")
          .append("<button type=\"submit\">올리기</button>")
          .append("<p class=\"sub\">올린 파일은 파싱 결과(preview.html, preview.json, text.json, text.txt)와 함께 저장되고, ")
          .append("목록의 <b>보기</b>를 누르면 뷰어 창으로 엽니다(한글 문서: 원본 모양 ↔ 글자·표만, PDF: 내장 PDF 뷰어). ")
          .append("저장 없이 JSON만 받으려면 <code>POST ").append(esc(ctx)).append("/api/preview</code> (필드 이름 file).</p></form>");

        File[] dirs = results.listFiles(f -> f.isDirectory() && ID.matcher(f.getName()).matches());
        if (dirs == null || dirs.length == 0) {
            sb.append("<p class=\"sub\">아직 올린 파일이 없습니다.</p>");
        } else {
            Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));   // 최근 것 먼저
            sb.append("<h2>올린 파일 (").append(dirs.length).append("개, 최근 순)</h2>")
              .append(ResultWriter.INDEX_HEADER.replace("<th>파일</th>", "<th>올린 시각</th><th>보기</th><th>파일(파싱 결과)</th>"));
            for (File d : dirs) {
                Properties m = meta(d);
                ResultWriter.Summary s = new ResultWriter.Summary();
                s.format = parseFormat(m.getProperty("format"));
                s.status = m.getProperty("status", "?");
                s.parsedBy = m.getProperty("parsedBy", "-");
                s.blocks = parseInt(m.getProperty("blocks"));
                s.tables = parseInt(m.getProperty("tables"));
                s.textInfo = m.getProperty("textInfo", "-");
                s.ms = parseInt(m.getProperty("ms"));
                s.ok = Boolean.parseBoolean(m.getProperty("ok"));
                String name = m.getProperty("file", d.getName());
                File src = original(d, m);
                String view = "<a class=\"view\" href=\"result/" + d.getName() + "/download\" data-fv data-id=\"" + d.getName()
                        + "\" data-name=\"" + esc(name) + "\" data-size=\"" + size(src == null ? 0 : src.length()) + "\">보기</a>";
                String row = ResultWriter.indexRow("result/" + d.getName(), name, s);
                sb.append(row.replaceFirst("<tr>", java.util.regex.Matcher.quoteReplacement(
                        "<tr><td>" + esc(m.getProperty("time", "")) + "</td><td>" + view + "</td>")));
            }
            sb.append("</table>");
        }
        // 뷰어 창(sample/첨부뷰어_kit/web/viewer_dialog.html)
        sb.append("<dialog class=\"se-dialog pv-dialog fv-dialog\" id=\"file-viewer\" aria-labelledby=\"fv-title\" data-pdfjs=\"")
          .append(esc(ctx)).append("/pdfjs/viewer.html\">")
          .append("<div class=\"pv-head\"><h3 id=\"fv-title\" class=\"pv-title\"></h3><span class=\"fv-size\"></span>")
          .append("<button type=\"button\" class=\"btn fv-mode\" hidden title=\"원본 모양 미리보기와 글자·표만 옮긴 미리보기를 바꿔 봅니다\">글자·표만</button>")
          .append("<a class=\"btn primary fv-dl\" href=\"#\" download>⬇ 다운로드</a>")
          .append("<a class=\"btn fv-new\" href=\"#\" target=\"_blank\" rel=\"noopener\">새 창</a>")
          .append("<button type=\"button\" class=\"se-close\" data-close-dialog aria-label=\"닫기\">✕</button></div>")
          .append("<div class=\"pv-body\"><iframe class=\"pv-frame fv-frame\" title=\"첨부 보기\" hidden></iframe>")
          .append("<div class=\"pv-none fv-none\" hidden><p class=\"fv-none-msg\">화면에서 볼 수 없는 형식입니다.</p>")
          .append("<p class=\"sub fv-none-name\"></p><a class=\"btn primary fv-dl\" href=\"#\" download>⬇ 다운로드</a></div></div></dialog>");
        sb.append("</body></html>");
        resp.setContentType("text/html; charset=UTF-8");
        resp.getWriter().write(sb.toString());
    }

    private static String size(long n) {
        if (n < 1024) {
            return n + " B";
        }
        if (n < 1024 * 1024) {
            return (n + 512) / 1024 + " KB";
        }
        return String.format(Locale.ROOT, "%.1f MB", n / 1024.0 / 1024.0);
    }

    private static HwpParser.Format parseFormat(String s) {
        try {
            return HwpParser.Format.valueOf(s);
        } catch (RuntimeException e) {
            return HwpParser.Format.UNKNOWN;
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- 결과·다운로드·미리보기

    private void result(String rest, HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int slash = rest.indexOf('/');
        String id = slash < 0 ? rest : rest.substring(0, slash);
        String file = slash < 0 ? "" : rest.substring(slash + 1);
        File dir = new File(results, id);
        if (!ID.matcher(id).matches() || !dir.isDirectory()) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        Properties m = meta(dir);
        String name = m.getProperty("file", "");
        File original = original(dir, m);
        if ("original".equals(file) || "download".equals(file)) {
            if (original == null || !original.isFile()) {
                resp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            download(req, resp, original, name);
            return;
        }
        if ("preview".equals(file)) {
            if (original == null || !original.isFile()) {
                resp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            preview(req, resp, original, name, m.getProperty("sha256", ""));
            return;
        }
        if (!RESULT_FILES.contains(file)) {   // 정해진 이름만 -- 경로 조작 막기
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        File f = new File(dir, file);
        if (!f.isFile()) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        resp.setContentType(file.endsWith(".html") ? "text/html; charset=UTF-8"
                : file.endsWith(".json") ? "application/json; charset=UTF-8" : "text/plain; charset=UTF-8");
        send(f.toPath(), resp);
    }

    /** 내려받기. inline=1이고 PDF면 브라우저 안에서 보이게(pdf.js 뷰어가 이 주소를 읽는다). */
    private void download(HttpServletRequest req, HttpServletResponse resp, File f, String name) throws IOException {
        boolean inline = "1".equals(req.getParameter("inline")) && HwpParser.detect(f) == HwpParser.Format.PDF;
        resp.setContentType(inline ? "application/pdf" : "application/octet-stream");
        resp.setHeader("Content-Disposition", contentDisposition(name, inline));
        send(f.toPath(), resp);
    }

    /**
     * 한글 문서 미리보기(sample/첨부뷰어_kit python/app/routers/files.py preview_attachment).
     * auto  : kordoc(원본 모양) -> 안 되면 글자·표·기본 서식 미리보기
     * simple: 처음부터 글자·표 미리보기(뷰어의 '글자·표만' 버튼)
     */
    private void preview(HttpServletRequest req, HttpServletResponse resp, File src, String name, String sha256) throws IOException {
        HwpParser.Format kind = HwpParser.detect(src);
        boolean layout = kind == HwpParser.Format.HWX
                || ((kind == HwpParser.Format.HWP5 || kind == HwpParser.Format.ZIP) && HwpParser.hwpExt(ext(name)));
        if (layout && kordoc != null && !"simple".equals(req.getParameter("mode"))) {
            try {
                KordocRenderer.Result r = kordoc.render(src, sha256);
                if (r.ok()) {
                    resp.setContentType("text/html; charset=UTF-8");
                    resp.setHeader("Content-Security-Policy", KordocRenderer.CSP);
                    resp.setHeader("Cache-Control", "no-cache");
                    resp.setHeader("X-Preview-Engine", "kordoc");
                    send(r.html, resp);
                    return;
                }
                log("[미리보기] kordoc 대신 글자·표 미리보기: " + name + " - " + r.reason);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                log("[미리보기] kordoc 실패: " + name, e);
            }
        }
        Preview p = HwpParser.preview(src);
        byte[] html = HtmlView.document(p).getBytes(StandardCharsets.UTF_8);
        resp.setContentType("text/html; charset=UTF-8");
        resp.setHeader("Content-Security-Policy", SIMPLE_CSP);
        resp.setHeader("X-Preview-Engine", "simple");
        resp.setContentLength(html.length);
        try (OutputStream out = resp.getOutputStream()) {
            out.write(html);
        }
    }

    private static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /** 한글 파일 이름이 깨지지 않게: ASCII 대체 이름 + RFC 5987 filename*=UTF-8''... */
    static String contentDisposition(String name, boolean inline) throws IOException {
        String clean = name.replaceAll("[\\r\\n\"\\\\/]", "").trim();
        if (clean.isEmpty()) {
            clean = "file";
        }
        StringBuilder ascii = new StringBuilder();
        for (char ch : clean.toCharArray()) {
            ascii.append(ch >= 0x20 && ch < 0x7F ? ch : '_');
        }
        return (inline ? "inline" : "attachment") + "; filename=\"" + ascii + "\"; filename*=UTF-8''"
                + URLEncoder.encode(clean, "UTF-8").replace("+", "%20");
    }

    private static void send(Path f, HttpServletResponse resp) throws IOException {
        resp.setContentLengthLong(Files.size(f));
        try (OutputStream out = resp.getOutputStream()) {
            Files.copy(f, out);
        }
    }

    // ---------------------------------------------------------------- 뷰어 파일

    /** WAR 안 WEB-INF/viewer/ 의 파일(정해진 이름만). */
    private void resource(String path, String type, HttpServletResponse resp) throws IOException {
        try (InputStream in = getServletContext().getResourceAsStream(path)) {
            if (in == null) {
                resp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            byte[] b = readAll(in);
            resp.setContentType(type);
            resp.setHeader("Cache-Control", "no-cache");
            resp.setContentLength(b.length);
            resp.getOutputStream().write(b);
        }
    }

    /** pdf.js 파일. WEB-INF/viewer/pdfjs.zip(약 300개 파일)을 처음 한 번 메모리에 풀어 두고 이름으로만 꺼낸다. */
    private void pdfjsFile(String name, HttpServletResponse resp) throws IOException {
        Map<String, byte[]> files = pdfjs;
        if (files == null) {
            synchronized (this) {
                if (pdfjs == null) {
                    pdfjs = loadPdfjs();
                }
                files = pdfjs;
            }
        }
        byte[] b = files.get(name);
        if (b == null) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        int dot = name.lastIndexOf('.');
        String type = PDFJS_TYPES.get(dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT));
        resp.setContentType(type != null ? type : "application/octet-stream");
        resp.setHeader("Cache-Control", "public, max-age=604800");
        resp.setContentLength(b.length);
        resp.getOutputStream().write(b);
    }

    private Map<String, byte[]> loadPdfjs() throws IOException {
        Map<String, byte[]> m = new HashMap<>();
        try (InputStream in = getServletContext().getResourceAsStream("/WEB-INF/viewer/pdfjs.zip")) {
            if (in == null) {
                log("pdf.js 파일(WEB-INF/viewer/pdfjs.zip)이 없습니다 -- PDF 뷰어를 쓸 수 없습니다");
                return Collections.emptyMap();
            }
            try (ZipInputStream zin = new ZipInputStream(in)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if (!e.isDirectory()) {
                        m.put(e.getName(), readAll(zin));
                    }
                }
            }
        }
        return m;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
