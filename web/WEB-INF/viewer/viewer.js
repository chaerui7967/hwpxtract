// 첨부 뷰어 (sample/첨부뷰어_kit/web/viewer.js 를 이 웹 앱 주소에 맞게 옮김)
//  - 링크: <a href="…/result/{id}/download" data-fv data-name="원래이름.hwp" data-size="27 KB">
//  - PDF            -> pdf.js 내장 뷰어  …/pdfjs/viewer.html?file=<다운로드주소?inline=1>
//  - HWP·HWPX·HWX·HML -> …/result/{id}/preview  (원본 모양(kordoc) -> 안 되면 글자·표·서식 미리보기)
//  - 그 밖은 그냥 다운로드
(function () {
  var VIEW = ["pdf", "hwp", "hwpx", "hwx", "hwt", "hml"];

  function fvOpen(a) {
    var d = document.getElementById("file-viewer");
    if (!d) return false;
    var dl = a.href, name = a.dataset.name || a.textContent.trim();
    var ext = (name.split(".").pop() || "").toLowerCase();
    var frame = d.querySelector(".fv-frame"), none = d.querySelector(".fv-none"), nw = d.querySelector(".fv-new");
    if (!d.open) {
      d.showModal();
      // 창 크기가 자리 잡은 뒤 불러와야 PDF '페이지 맞춤'이 맞다
      setTimeout(function () { fvOpen(a); }, 120);
      return true;
    }
    d.querySelector(".pv-title").textContent = name;
    d.querySelector(".pv-title").title = name;
    d.querySelector(".fv-size").textContent = a.dataset.size || "";
    d.querySelectorAll(".fv-dl").forEach(function (x) { x.href = dl; });
    frame.hidden = true; none.hidden = true; nw.hidden = true;
    var mb = d.querySelector(".fv-mode"); mb.hidden = true; mb.dataset.src = ""; mb.dataset.simple = "0";
    frame.src = "about:blank";
    var sep = dl.indexOf("?") < 0 ? "?" : "&";
    if (ext === "pdf") {
      frame.hidden = false;
      frame.src = d.dataset.pdfjs + "?file=" + encodeURIComponent(dl + sep + "inline=1");
      nw.href = dl + sep + "inline=1"; nw.hidden = false;
    } else if (VIEW.indexOf(ext) >= 0) {
      // 원본 모양(kordoc) -> 안 되면 서버가 글자·표 미리보기로 대신 보낸다. 처음 여는 문서는 몇 초 걸릴 수 있다
      var pv = dl.replace(/\/download.*$/, "/preview");
      frame.hidden = false; frame.src = pv;
      nw.href = pv; nw.hidden = false;
      mb.hidden = false; mb.dataset.src = pv; mb.textContent = "글자·표만";
    } else {
      none.hidden = false;
      d.querySelector(".fv-none-msg").textContent = "화면에서 볼 수 없는 형식입니다. 다운로드해서 여세요.";
      d.querySelector(".fv-none-name").textContent = name;
    }
    return true;
  }

  document.addEventListener("click", function (ev) {
    var a = ev.target.closest && ev.target.closest("a[data-fv]");
    if (!a || ev.ctrlKey || ev.metaKey || ev.shiftKey || ev.button !== 0) return;
    var ext = ((a.dataset.name || "").split(".").pop() || "").toLowerCase();
    if (VIEW.indexOf(ext) < 0) return;   // 뷰어 대상이 아니면 그냥 다운로드
    if (fvOpen(a)) ev.preventDefault();
  });

  // [글자·표만] <-> [원본 모양]
  document.addEventListener("click", function (ev) {
    var b = ev.target.closest && ev.target.closest("#file-viewer .fv-mode");
    if (!b || !b.dataset.src) return;
    var simple = b.dataset.simple !== "1";
    b.dataset.simple = simple ? "1" : "0";
    b.textContent = simple ? "원본 모양" : "글자·표만";
    var src = b.dataset.src + (simple ? "?mode=simple" : "");
    var d = document.getElementById("file-viewer");
    d.querySelector(".fv-frame").src = src;
    d.querySelector(".fv-new").href = src;
  });

  // 닫기 버튼, 닫을 때 비우기
  document.addEventListener("click", function (ev) {
    var c = ev.target.closest && ev.target.closest("[data-close-dialog]");
    if (c) { var dlg = c.closest("dialog"); if (dlg) dlg.close(); }
  });
  document.addEventListener("close", function (ev) {
    if (ev.target && ev.target.id === "file-viewer") {
      var f = ev.target.querySelector(".fv-frame"); if (f) f.src = "about:blank";
    }
  }, true);

  // PDF 뷰어 안에서 Esc -> 창 닫기
  window.addEventListener("message", function (ev) {
    if (ev.origin !== location.origin || !ev.data || ev.data.pv !== "close") return;
    var d = document.getElementById("file-viewer");
    if (d && d.open) d.close();
  });

  // 올린 직후(?open={id}) 그 파일을 바로 연다
  var open = new URLSearchParams(location.search).get("open");
  if (open) {
    var a = document.querySelector('a[data-fv][data-id="' + open.replace(/[^0-9A-Za-z-]/g, "") + '"]');
    if (a) fvOpen(a);
    history.replaceState(null, "", location.pathname);
  }
})();
