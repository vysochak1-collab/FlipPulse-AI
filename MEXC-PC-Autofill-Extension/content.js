(function () {
  "use strict";

  let activePayload = null;
  let bridgeUrl = "";
  let bridgeTimer = null;
  let hudOpen = false;
  let reqSeq = 1;
  const pendingReqs = {};

  function isMexcFuturesPage() {
    const href = window.location.href.toLowerCase();
    return href.includes("futures.mexc.com") || href.includes("/futures/") || href.includes("/exchange/");
  }

  function detectCurrentSymbol() {
    const m = window.location.pathname.match(/([A-Z0-9]+_[A-Z0-9]+)/i);
    return m ? m[1].toUpperCase() : "";
  }

  function isValidNum(v) {
    if (v === null || v === undefined) return false;
    const s = String(v).trim();
    if (!s || s === "--" || s === "NaN") return false;
    const n = Number(s);
    return Number.isFinite(n) && n > 0;
  }

  window.addEventListener("message", (ev) => {
    if (ev.source !== window || !ev.data || ev.data.source !== "FP_PAGE_TO_EXT") return;
    const { reqId, result } = ev.data;
    if (pendingReqs[reqId]) {
      const cb = pendingReqs[reqId];
      delete pendingReqs[reqId];
      cb(result);
    }
  });

  function callMainWorld(action, data, cb) {
    const reqId = "fp_" + (reqSeq++) + "_" + Date.now();
    const timer = setTimeout(() => {
      if (pendingReqs[reqId]) {
        delete pendingReqs[reqId];
        cb({ ok: false, msg: "MAIN-world рушій не відповів — онови вкладку MEXC (F5) після оновлення розширення." });
      }
    }, 2500);
    pendingReqs[reqId] = (res) => {
      clearTimeout(timer);
      cb(res);
    };
    window.postMessage(Object.assign({ source: "FP_EXT_TO_PAGE", reqId, action }, data), "*");
  }

  function sendPhoneAction(action) {
    const sym = (activePayload && activePayload.sym) || detectCurrentSymbol();
    if (!bridgeUrl || !sym) {
      updateHudStatus("Введи IP телефону (PC Bridge) вище і натисни «Синхр.».");
      return;
    }
    chrome.runtime.sendMessage({ type: "FP_SEND_ACTION", url: bridgeUrl, action, symbol: sym }, (resp) => {
      updateHudStatus((resp && resp.msg) ? resp.msg : "Надіслано на телефон!");
    });
  }
  function updateHudStatus(msg) {
    const el = document.getElementById("fp-hud-status");
    if (el) el.textContent = msg;
  }

  function copyText(val, cellEl) {
    navigator.clipboard.writeText(String(val));
    if (cellEl) {
      const old = cellEl.style.borderColor;
      cellEl.style.borderColor = "#10b981";
      setTimeout(() => { cellEl.style.borderColor = old; }, 650);
    }
  }

  function fmtNum(p) {
    if (!p || isNaN(p)) return "--";
    const n = Number(p);
    if (n >= 1000) return n.toFixed(2);
    if (n >= 10) return n.toFixed(3);
    if (n >= 1) return n.toFixed(4);
    return n.toFixed(6);
  }

  function ensureFab() {
    if (!isMexcFuturesPage()) return;
    if (document.getElementById("fp-toggle-fab")) return;
    const fab = document.createElement("button");
    fab.id = "fp-toggle-fab";
    fab.textContent = "⚡ FlipPulse";
    fab.onclick = () => openOrUpdateHud(activePayload);
    document.body.appendChild(fab);
  }

  function isActionableSignal(p) {
    if (!p) return false;
    const stg = String(p.stage || "SCAN").toUpperCase();
    const dir = String(p.dir || "NONE").toUpperCase();
    if (stg !== "ENTER" && stg !== "PREPARE") return false;
    if (dir !== "LONG" && dir !== "SHORT") return false;
    return isValidNum(p.entry) && isValidNum(p.sl) && isValidNum(p.tp);
  }

  function runAutofill(silent) {
    if (!activePayload || !isActionableSignal(activePayload)) {
      if (!silent) updateHudStatus("⛔ ЗАРАЗ НЕМАЄ СИГНАЛУ (SCAN) — не заходь у ринок! Чекай 🟡 ПІДГОТОВКА або 🟢 ВХІД ЗАРАЗ.");
      return;
    }
    if (!silent) updateHudStatus("Перемикання на Limit (0% Maker) та вставка значень...");
    callMainWorld("AUTOFILL", { payload: activePayload }, (res) => {
      if (res && res.msg) {
        if (!silent || res.ok) updateHudStatus(res.msg);
      }
    });
  }

  function openOrUpdateHud(payload) {
    const p = payload || {
      sym: detectCurrentSymbol() || "BTC_USDT",
      dir: "ОЧІКУВАННЯ",
      stage: "SCAN",
      entry: "--",
      sl: "--",
      tp: "--",
      margin: "--",
      usdt: "--",
      qty: "--",
      lev: "--"
    };

    const fab = document.getElementById("fp-toggle-fab");
    if (fab) fab.style.display = "none";
    hudOpen = true;

    let hud = document.getElementById("flippulse-hud");
    if (!hud) {
      hud = document.createElement("div");
      hud.id = "flippulse-hud";
      hud.innerHTML =
        '<div class="fp-head">' +
          '<div class="fp-title" id="fp-title-el">⚡ FLIPPULSE v2.0.1</div>' +
          '<button class="fp-close" id="fp-close-btn" title="Згорнути">×</button>' +
        '</div>' +
        '<div class="fp-body">' +
          '<div class="fp-bridge-row">' +
            '<input class="fp-input" id="fp-bridge-in" type="text" placeholder="IP телефону: http://192.168.x.x:8787" />' +
            '<button class="fp-btn dark" id="fp-sync-btn">Синхр.</button>' +
          '</div>' +
          '<div class="fp-grid">' +
            '<div class="fp-cell" id="fp-c-lev"><span>Плече ISO</span><b id="fp-v-lev" style="color:#fbbf24;">--</b></div>' +
            '<div class="fp-cell" id="fp-c-margin"><span>Маржа ($)</span><b id="fp-v-margin" style="color:#38bdf8;">--</b></div>' +
            '<div class="fp-cell" id="fp-c-usdt"><span>Позиція ($)</span><b id="fp-v-usdt">--</b></div>' +
            '<div class="fp-cell" id="fp-c-entry"><span>Вхід Limit</span><b id="fp-v-entry">--</b></div>' +
            '<div class="fp-cell" id="fp-c-sl"><span>Стоп SL</span><b id="fp-v-sl" style="color:#f87171;">--</b></div>' +
            '<div class="fp-cell" id="fp-c-tp"><span>Ціль TP2</span><b id="fp-v-tp" style="color:#34d399;">--</b></div>' +
          '</div>' +
          '<div class="fp-log" id="fp-hud-status">Введи IP з телефону і натисни «Синхр.» (або перейди з PC_FlipDesk / Telegram).</div>' +
          '<div class="fp-btns">' +
            '<button class="fp-btn" id="fp-fill-btn">⚡ Заповнити форму</button>' +
            '<button class="fp-btn amber" id="fp-lev-btn">Плече</button>
          </div>
          <div class="fp-btns" style="margin-top:5px;">
            <button class="fp-btn dark" style="flex:1;" id="fp-take-btn">✅ Взяв угоду</button>
            <button class="fp-btn dark" style="flex:1;" id="fp-watch-btn">⏳ Очікую (ліміт)</button>' +
          '</div>' +
          '<div class="fp-safe">🛡 Anti-Ban v2.0.1 · MAIN-world React · ордер НЕ відправляється автоматично</div>' +
        '</div>';
      document.body.appendChild(hud);

      const bridgeInput = document.getElementById("fp-bridge-in");
      if (bridgeUrl) bridgeInput.value = bridgeUrl;

      document.getElementById("fp-close-btn").onclick = () => {
        hud.remove();
        hudOpen = false;
        ensureFab();
        const f = document.getElementById("fp-toggle-fab");
        if (f) f.style.display = "block";
      };
      document.getElementById("fp-fill-btn").onclick = () => runAutofill(false);
      document.getElementById("fp-take-btn").onclick = () => sendPhoneAction("TAKE_REAL");
      document.getElementById("fp-watch-btn").onclick = () => sendPhoneAction("WATCH_LIMIT");
      document.getElementById("fp-lev-btn").onclick = () => {
        if (activePayload && isValidNum(activePayload.lev)) {
          callMainWorld("LEVERAGE", { lev: activePayload.lev }, (res) => {
            if (res && res.msg) updateHudStatus(res.msg);
          });
        }
      };
      document.getElementById("fp-sync-btn").onclick = () => {
        const val = (document.getElementById("fp-bridge-in").value || "").trim().replace(/\/$/, "");
        bridgeUrl = val;
        if (chrome.storage && chrome.storage.local) {
          chrome.storage.local.set({ fp_bridge_url: val });
        }
        if (!bridgeTimer && bridgeUrl) {
          bridgeTimer = setInterval(() => { if (!document.hidden) pullFromPhoneBridge(false); }, 3000);
        }
        pullFromPhoneBridge(true);
      };
      ["lev", "margin", "usdt", "entry", "sl", "tp"].forEach((k) => {
        const cell = document.getElementById("fp-c-" + k);
        if (cell) {
          cell.onclick = () => {
            const v = activePayload && activePayload[k];
            if (v && v !== "--") {
              copyText(v, cell);
              updateHudStatus("Скопійовано: " + v);
            }
          };
        }
      });
    }

    hud.classList.remove("fp-short", "fp-prep");
    if (p.stage === "PREPARE") hud.classList.add("fp-prep");
    else if (p.dir === "SHORT") hud.classList.add("fp-short");

    const dirColor = p.dir === "SHORT" ? "#f87171" : (p.dir === "LONG" ? "#34d399" : "#38bdf8");
    const stageTxt = p.stage === "PREPARE" ? "🟡 ПІДГОТОВКА" : (p.stage === "ENTER" ? "🟢 ВХІД ЗАРАЗ" : "⚡ FLIPPULSE");
    document.getElementById("fp-title-el").innerHTML = stageTxt + " · " + p.sym + ' <span style="color:' + dirColor + ';">' + p.dir + "</span>";
    document.getElementById("fp-v-lev").textContent = p.lev + "x";
    document.getElementById("fp-v-margin").textContent = "$" + p.margin;
    document.getElementById("fp-v-usdt").textContent = "$" + p.usdt;
    document.getElementById("fp-v-entry").textContent = p.entry;
    document.getElementById("fp-v-sl").textContent = p.sl;
    document.getElementById("fp-v-tp").textContent = p.tp;
    document.getElementById("fp-lev-btn").textContent = "Плече " + p.lev + "x";
  }

  function pullFromPhoneBridge(manualClick) {
    if (!bridgeUrl) return;
    if (manualClick) updateHudStatus("Підключення до телефону (" + bridgeUrl + ")...");
    try {
      chrome.runtime.sendMessage({ type: "FP_FETCH_BRIDGE", url: bridgeUrl }, (resp) => {
        if (chrome.runtime.lastError || !resp || !resp.ok) {
          if (manualClick) {
            const err = (resp && resp.error) || (chrome.runtime.lastError && chrome.runtime.lastError.message) || "Немає звʼязку";
            updateHudStatus("Помилка звʼязку з телефоном: " + err);
          }
          return;
        }
        const s = resp.data || {};
        const curSym = detectCurrentSymbol();
        const radar = Array.isArray(s.radar) ? s.radar : [];
        const sig = radar.find((r) => r.symbol === curSym) || s.activeSignal || radar[0];
        if (!sig) {
          if (manualClick) updateHudStatus("Зʼєднано з телефоном! Очікуємо скан по " + (curSym || "парах") + "...");
          return;
        }
        const pl = sig.positionPlan || {};
        const stg = sig.signalStage || "SCAN";
        const effDir = (sig.direction && sig.direction !== "NEUTRAL") ? sig.direction : ((sig.prepareSide && sig.prepareSide !== "NONE") ? sig.prepareSide : "ОЧІКУВАННЯ");
        const isDead = !!sig.isDeadCoin;
        const actionable = !isDead && (stg === "ENTER" || stg === "PREPARE") && (effDir === "LONG" || effDir === "SHORT") && isValidNum(sig.entryPrice);
        activePayload = {
          sym: sig.symbol || curSym,
          dir: isDead ? "МЕРТВА" : effDir,
          stage: isDead ? "DEAD" : stg,
          entry: actionable ? fmtNum(sig.entryPrice) : "--",
          sl: actionable ? fmtNum(sig.stopLoss) : "--",
          tp: actionable ? fmtNum(sig.takeProfit2) : "--",
          margin: actionable && pl.marginUsdt ? Number(pl.marginUsdt).toFixed(2) : "--",
          usdt: actionable && pl.notionalUsdt ? Number(pl.notionalUsdt).toFixed(1) : "--",
          qty: actionable && pl.qtyCoins ? Number(pl.qtyCoins).toFixed(5) : "--",
          lev: actionable && pl.recommendedLeverage ? String(pl.recommendedLeverage) : "--"
        };
        if (hudOpen) {
          openOrUpdateHud(activePayload);
          if (manualClick) runAutofill(false);
        } else if (sig.signalStage === "ENTER" || sig.signalStage === "PREPARE") {
          openOrUpdateHud(activePayload);
          runAutofill(true);
        }
      });
    } catch (e) {}
  }

  function parseHashPayload() {
    const hash = window.location.hash || "";
    if (!hash.includes("fp_entry=")) return null;
    const params = new URLSearchParams(hash.replace(/^#/, ""));
    const payload = {
      sym: params.get("fp_sym") || detectCurrentSymbol(),
      dir: params.get("fp_dir") || "LONG",
      stage: params.get("fp_stage") || "ENTER",
      entry: params.get("fp_entry") || "",
      sl: params.get("fp_sl") || "",
      tp: params.get("fp_tp") || "",
      margin: params.get("fp_margin") || "",
      usdt: params.get("fp_usdt") || "",
      qty: params.get("fp_qty") || "",
      lev: params.get("fp_lev") || "5"
    };
    try {
      history.replaceState(null, "", window.location.pathname + window.location.search);
    } catch (e) {}
    return payload;
  }

  function init() {
    if (!isMexcFuturesPage()) return;
    ensureFab();

    if (chrome.storage && chrome.storage.local) {
      chrome.storage.local.get(["fp_bridge_url"], (res) => {
        if (res && res.fp_bridge_url) {
          bridgeUrl = res.fp_bridge_url;
          const inp = document.getElementById("fp-bridge-in");
          if (inp && !inp.value) inp.value = bridgeUrl;
          if (!bridgeTimer) {
            bridgeTimer = setInterval(() => { if (!document.hidden) pullFromPhoneBridge(false); }, 3000);
          }
        }
      });
    }

    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      openOrUpdateHud(p);
      setTimeout(() => runAutofill(true), 1200);
    }
  }

  window.addEventListener("hashchange", () => {
    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      openOrUpdateHud(p);
      setTimeout(() => runAutofill(true), 900);
    }
  });

  document.addEventListener('visibilitychange', () => { if (!document.hidden && bridgeUrl) pullFromPhoneBridge(false); });
  init();
})();
