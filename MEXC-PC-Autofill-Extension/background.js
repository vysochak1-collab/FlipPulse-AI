chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (!msg || msg.type !== "FP_FETCH_BRIDGE") return false;
  const baseUrl = String(msg.url || "").trim().replace(/\/$/, "");
  if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
    sendResponse({ ok: false, error: "Невірна адреса (потрібно http://192.168.x.x:8787)" });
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
      sendResponse({ ok: false, error: err && err.name === "AbortError" ? "Таймаут зʼєднання з телефоном" : String(err) });
    });

  return true; // keep message channel open for async response
});
