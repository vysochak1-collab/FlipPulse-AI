chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (!msg) return false;
  if (msg.type === "FP_SEND_ACTION") {
    const baseUrl = String(msg.url || "").trim().replace(/\/$/, "");
    fetch(baseUrl + "/api/action?type=" + encodeURIComponent(msg.action) + "&symbol=" + encodeURIComponent(msg.symbol), { cache: "no-store" })
      .then(async (r) => sendResponse(await r.json()))
      .catch((e) => sendResponse({ ok: false, msg: String(e) }));
    return true;
  }
  if (msg.type !== "FP_FETCH_BRIDGE") return false;
  const baseUrl = String(msg.url || "").trim().replace(/\/$/, "");
  if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
    sendResponse({ ok: false, error: "Введи адресу виду http://192.168.x.x:8787" });
    return false;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 3500);

  fetch(baseUrl + "/api/state", { cache: "no-store", signal: controller.signal })
    .then(async (resp) => {
      clearTimeout(timer);
      if (!resp.ok) {
        sendResponse({ ok: false, error: "HTTP " + resp.status });
        return;
      }
      const data = await resp.json();
      sendResponse({ ok: true, data });
    })
    .catch((err) => {
      clearTimeout(timer);
      sendResponse({
        ok: false,
        error: err && err.name === "AbortError" ? "Таймаут (перевір Wi-Fi і додаток на телефоні)" : String(err)
      });
    });

  return true;
});
