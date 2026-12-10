(function () {
  "use strict";

  let activePayload = null;
  let bridgeUrl = "";
  let bridgeTimer = null;
  let hudOpen = false;

  function isMexcFuturesPage() {
    const href = window.location.href.toLowerCase();
    return href.includes("futures.mexc.com") || href.includes("/futures/") || href.includes("/exchange/");
  }

  function detectCurrentSymbol() {
    const m = window.location.pathname.match(/([A-Z0-9]+_[A-Z0-9]+)/i);
    return m ? m[1].toUpperCase() : "";
  }

  // React 16/17/18 + AntD compatible input setter (resets _valueTracker so React commits the change!)
  function setReactInputValue(inputEl, value) {
    if (!inputEl) return false;
    try {
      const strVal = String(value);
      const lastVal = inputEl.value;
      inputEl.focus();
      const proto = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, "value");
      if (proto && proto.set) {
        proto.set.call(inputEl, strVal);
      } else {
        inputEl.value = strVal;
      }
      if (inputEl._valueTracker) {
        inputEl._valueTracker.setValue(lastVal);
      }
      inputEl.dispatchEvent(new Event("input", { bubbles: true }));
      inputEl.dispatchEvent(new Event("change", { bubbles: true }));
      inputEl.dispatchEvent(new KeyboardEvent("keyup", { bubbles: true }));
      return true;
    } catch (e) {
      return false;
    }
  }

  function isVisible(el) {
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    const st = window.getComputedStyle(el);
    return rect.width > 18 && rect.height > 12 && st.visibility !== "hidden" && st.display !== "none";
  }

  function getFieldContextText(inputEl) {
    let cur = inputEl;
    let combined = [
      inputEl.placeholder || "",
      inputEl.getAttribute("aria-label") || "",
      inputEl.name || "",
      inputEl.id || ""
    ].join(" ");
    for (let i = 0; i < 4 && cur && cur.parentElement; i++) {
      cur = cur.parentElement;
      const txt = (cur.innerText || "").replace(/\s+/g, " ").trim().slice(0, 140);
      combined += " " + txt;
      if (txt.length >= 6 && txt.length <= 85) break;
    }
    return combined.toLowerCase();
  }

  function getOrderPanelRoot() {
    const candidates = Array.from(document.querySelectorAll("aside, section, div")).filter((el) => {
      const r = el.getBoundingClientRect();
      return r.left > window.innerWidth * 0.50 && r.width >= 220 && r.width <= 520 && r.height >= 320;
    });
    for (const c of candidates) {
      const txt = (c.innerText || "").toLowerCase();
      const hasOrderBtn = txt.includes("open long") || txt.includes("відкрити лонг") || txt.includes("открыть лонг") || txt.includes("buy/long") || txt.includes("купити/лонг");
      const hasPrice = txt.includes("price") || txt.includes("ціна") || txt.includes("цена");
      if (hasOrderBtn && hasPrice) return c;
    }
    return document.body;
  }

  function expandTpSlIfCollapsed(root) {
    const nodes = Array.from(root.querySelectorAll("label, span, div"));
    for (const el of nodes) {
      const t = (el.textContent || "").trim().toLowerCase();
      if (t === "tp/sl" || t === "long tp/sl" || t === "short tp/sl" || t === "tp / sl" || t.includes("тейк-профіт") || t.includes("тейк-профит")) {
        const cb = el.querySelector('input[type="checkbox"]') || (el.parentElement && el.parentElement.querySelector('input[type="checkbox"]'));
        if (cb && !cb.checked) {
          cb.click();
          return true;
        }
      }
    }
    return false;
  }

  function autofillMexcForm(payload) {
    if (!payload) return { filled: [], missing: ["Немає даних сигналу"] };

    const root = getOrderPanelRoot();
    const expandedNow = expandTpSlIfCollapsed(root);

    const inputs = Array.from(root.querySelectorAll("input")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      if (el.disabled || el.readOnly) return false;
      if (["checkbox", "radio", "hidden", "range", "search"].includes(el.type)) return false;
      return isVisible(el);
    });

    const filled = [];
    let priceDone = false;
    let qtyDone = false;
    let tpDone = false;
    let slDone = false;

    const symBase = (payload.sym || detectCurrentSymbol() || "BTC_USDT").split("_")[0].toLowerCase();

    for (const inp of inputs) {
      const ctx = getFieldContextText(inp);

      // 1. Take Profit
      if (!tpDone && payload.tp && (ctx.includes("take profit") || ctx.includes("тейк") || ctx.includes("tp price") || /\btp\b/.test(ctx))) {
        if (setReactInputValue(inp, payload.tp)) {
          tpDone = true;
          filled.push("TP: " + payload.tp);
        }
        continue;
      }

      // 2. Stop Loss
      if (!slDone && payload.sl && (ctx.includes("stop loss") || ctx.includes("стоп") || ctx.includes("sl price") || /\bsl\b/.test(ctx))) {
        if (setReactInputValue(inp, payload.sl)) {
          slDone = true;
          filled.push("SL: " + payload.sl);
        }
        continue;
      }

      // 3. Price (Limit)
      if (!priceDone && payload.entry && (ctx.includes("price") || ctx.includes("ціна") || ctx.includes("цена")) && !ctx.includes("trigger") && !ctx.includes("тригер")) {
        if (setReactInputValue(inp, payload.entry)) {
          priceDone = true;
          filled.push("Ціна: " + payload.entry);
        }
        continue;
      }

      // 4. Quantity / Margin / Cost / Value
      if (!qtyDone && (ctx.includes("quantity") || ctx.includes("amount") || ctx.includes("cost") || ctx.includes("value") || ctx.includes("кількість") || ctx.includes("количество") || ctx.includes("сума") || ctx.includes("сумма") || ctx.includes("обсяг") || ctx.includes("объем") || ctx.includes("маржа"))) {
        let valToUse = payload.usdt;
        let labelUnit = "USDT";
        if (ctx.includes("cost") || ctx.includes("маржа") || ctx.includes("вартість") || ctx.includes("стоимость")) {
          valToUse = payload.margin;
          labelUnit = "Маржа";
        } else if (ctx.includes(symBase) && !ctx.includes("usdt")) {
          valToUse = payload.qty;
          labelUnit = symBase.toUpperCase();
        }
        if (valToUse && setReactInputValue(inp, valToUse)) {
          qtyDone = true;
          filled.push("Обсяг: " + valToUse + " " + labelUnit);
        }
        continue;
      }
    }

    // If TP/SL was just expanded, retry TP/SL inputs after 250ms
    if (expandedNow && (!tpDone || !slDone)) {
      setTimeout(() => {
        if (activePayload) runFillWithReport(true);
      }, 300);
    }

    const missing = [];
    if (!priceDone) missing.push("Ціна (перевір Limit)");
    if (!qtyDone) missing.push("Обсяг");
    if (!tpDone) missing.push("TP");
    if (!slDone) missing.push("SL");
    return { filled, missing };
  }

  function helpSetLeverage(lev) {
    const root = getOrderPanelRoot();
    const btns = Array.from(root.querySelectorAll("button, span, div")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      const t = (el.textContent || "").trim();
      return /^\d{1,3}x$/i.test(t) && isVisible(el);
    });
    if (btns.length > 0) {
      btns[0].click();
      setTimeout(() => {
        const modalInputs = Array.from(document.querySelectorAll('div[role="dialog"] input, .ant-modal input'))
          .filter((el) => isVisible(el) && el.type !== "range");
        if (modalInputs.length > 0) {
          setReactInputValue(modalInputs[0], String(lev));
          updateHudStatus("Плече " + lev + "x підставлено — натисни Confirm (Підтвердити)!");
        } else {
          updateHudStatus("Обери " + lev + "x Isolated у відкритому вікні плеча.");
        }
      }, 350);
    } else {
      updateHudStatus("Натисни на іконку плеча (напр. 10x) праворуч угорі та вистав " + lev + "x Isolated.");
    }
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
    fab.onclick = () => {
      hudOpen = true;
      renderHud(activePayload);
    };
    document.body.appendChild(fab);
  }

  function renderHud(payload) {
    const old = document.getElementById("flippulse-hud");
    if (old) old.remove();
    const fab = document.getElementById("fp-toggle-fab");
    if (fab) fab.style.display = "none";
    hudOpen = true;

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

    const hud = document.createElement("div");
    hud.id = "flippulse-hud";
    if (p.stage === "PREPARE") hud.classList.add("fp-prep");
    else if (p.dir === "SHORT") hud.classList.add("fp-short");

    const dirColor = p.dir === "SHORT" ? "#f87171" : (p.dir === "LONG" ? "#34d399" : "#38bdf8");
    const stageTxt = p.stage === "PREPARE" ? "🟡 ПІДГОТОВКА" : (p.stage === "ENTER" ? "🟢 ВХІД ЗАРАЗ" : "⚡ FLIPPULSE");

    hud.innerHTML =
      '<div class="fp-head">' +
        '<div class="fp-title">' + stageTxt + ' · ' + p.sym + ' <span style="color:' + dirColor + ';">' + p.dir + '</span></div>' +
        '<button class="fp-close" id="fp-close-btn" title="Згорнути">×</button>' +
      '</div>' +
      '<div class="fp-body">' +
        '<div class="fp-bridge-row">' +
          '<input class="fp-input" id="fp-bridge-in" type="text" placeholder="IP телефону: http://192.168.x.x:8787" value="' + (bridgeUrl || "") + '" />' +
          '<button class="fp-btn dark" id="fp-sync-btn">Синхр.</button>' +
        '</div>' +
        '<div class="fp-grid">' +
          '<div class="fp-cell" data-copy="' + p.lev + '"><span>Плече ISO</span><b style="color:#fbbf24;">' + p.lev + 'x</b></div>' +
          '<div class="fp-cell" data-copy="' + p.margin + '"><span>Маржа ($)</span><b style="color:#38bdf8;">$' + p.margin + '</b></div>' +
          '<div class="fp-cell" data-copy="' + p.usdt + '"><span>Позиція ($)</span><b>$' + p.usdt + '</b></div>' +
          '<div class="fp-cell" data-copy="' + p.entry + '"><span>Вхід Maker</span><b>' + p.entry + '</b></div>' +
          '<div class="fp-cell" data-copy="' + p.sl + '"><span>Стоп SL</span><b style="color:#f87171;">' + p.sl + '</b></div>' +
          '<div class="fp-cell" data-copy="' + p.tp + '"><span>Ціль TP2</span><b style="color:#34d399;">' + p.tp + '</b></div>' +
        '</div>' +
        '<div class="fp-log" id="fp-hud-status">' + (payload ? "Готово до автозаповнення форми MEXC." : "Введи адресу PC Bridge з додатку на телефоні та натисни «Синхр.» (або перейди з PC_FlipDesk / Telegram).") + '</div>' +
        '<div class="fp-btns">' +
          '<button class="fp-btn" id="fp-fill-btn">⚡ Заповнити форму</button>' +
          '<button class="fp-btn amber" id="fp-lev-btn">Плече ' + p.lev + 'x</button>' +
        '</div>' +
        '<div class="fp-safe">🛡 Anti-Ban: ордер НЕ відправляється автоматично · клік на плитку копіює цифру</div>' +
      '</div>';

    document.body.appendChild(hud);

    document.getElementById("fp-close-btn").onclick = () => {
      hud.remove();
      hudOpen = false;
      ensureFab();
      const f = document.getElementById("fp-toggle-fab");
      if (f) f.style.display = "block";
    };
    document.getElementById("fp-fill-btn").onclick = () => runFillWithReport(false);
    document.getElementById("fp-lev-btn").onclick = () => {
      if (activePayload && activePayload.lev && activePayload.lev !== "--") helpSetLeverage(activePayload.lev);
    };
    document.getElementById("fp-sync-btn").onclick = () => {
      const val = (document.getElementById("fp-bridge-in").value || "").trim().replace(/\/$/, "");
      bridgeUrl = val;
      if (chrome.storage && chrome.storage.local) {
        chrome.storage.local.set({ fp_bridge_url: val });
      }
      pullFromPhoneBridge(true);
    };
    hud.querySelectorAll(".fp-cell").forEach((cell) => {
      cell.onclick = () => {
        const v = cell.getAttribute("data-copy");
        if (v && v !== "--") {
          copyText(v, cell);
          updateHudStatus("Скопійовано: " + v);
        }
      };
    });
  }

  function runFillWithReport(silent) {
    if (!activePayload) {
      updateHudStatus("Немає активного сигналу — натисни «Синхр.» або відкрий пару з PC_FlipDesk / Telegram.");
      return;
    }
    const res = autofillMexcForm(activePayload);
    if (res.filled.length > 0) {
      let msg = "✅ Заповнено: " + res.filled.join(" | ");
      if (res.missing.length > 0) msg += " (перевір: " + res.missing.join(", ") + ")";
      updateHudStatus(msg);
    } else if (!silent) {
      updateHudStatus("Поля не знайдено: переконайся, що на MEXC вибрано вкладку «Limit» (Ліміт) праворуч.");
    }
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
        let sig = radar.find((r) => r.symbol === curSym) || s.activeSignal || radar[0];
        if (!sig) {
          if (manualClick) updateHudStatus("Зʼєднано з телефоном! Очікуємо дані по " + (curSym || "парах") + "...");
          return;
        }
        const pl = sig.positionPlan || {};
        const effDir = sig.direction && sig.direction !== "NEUTRAL" ? sig.direction : (sig.prepareSide || "LONG");
        activePayload = {
          sym: sig.symbol || curSym,
          dir: effDir,
          stage: sig.signalStage || "SCAN",
          entry: fmtNum(sig.entryPrice),
          sl: fmtNum(sig.stopLoss),
          tp: fmtNum(sig.takeProfit2),
          margin: pl.marginUsdt ? Number(pl.marginUsdt).toFixed(2) : "25.00",
          usdt: pl.notionalUsdt ? Number(pl.notionalUsdt).toFixed(1) : "125.0",
          qty: pl.qtyCoins ? Number(pl.qtyCoins).toFixed(5) : "0.001",
          lev: String(pl.recommendedLeverage || 5)
        };
        if (hudOpen) {
          renderHud(activePayload);
          if (manualClick) runFillWithReport(false);
        } else if (sig.signalStage === "ENTER" || sig.signalStage === "PREPARE") {
          renderHud(activePayload);
          runFillWithReport(true);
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
          if (!bridgeTimer) {
            bridgeTimer = setInterval(() => pullFromPhoneBridge(false), 3000);
          }
        }
      });
    }

    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      renderHud(p);
      setTimeout(() => runFillWithReport(true), 1000);
      setTimeout(() => runFillWithReport(true), 2400);
    }
  }

  window.addEventListener("hashchange", () => {
    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      renderHud(p);
      setTimeout(() => runFillWithReport(true), 800);
    }
  });

  init();
})();
