(function () {
  "use strict";

  let activePayload = null;

  // React/AntD-safe native input value setter so MEXC state updates cleanly
  function setNativeInputValue(inputEl, value) {
    if (!inputEl) return false;
    try {
      inputEl.focus();
      const proto = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, "value");
      if (proto && proto.set) {
        proto.set.call(inputEl, String(value));
      } else {
        inputEl.value = String(value);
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
    return rect.width > 20 && rect.height > 14 && window.getComputedStyle(el).visibility !== "hidden";
  }

  function getFieldContextText(inputEl) {
    let cur = inputEl;
    let combined = (inputEl.placeholder || "") + " " + (inputEl.getAttribute("aria-label") || "") + " " + (inputEl.name || "");
    for (let i = 0; i < 4 && cur && cur.parentElement; i++) {
      cur = cur.parentElement;
      const txt = (cur.innerText || "").slice(0, 140);
      combined += " " + txt;
      if (txt.length > 10 && txt.length < 90) break;
    }
    return combined.toLowerCase();
  }

  function getOrderPanelRoot() {
    // MEXC Futures order panel is usually on the right side (x > window.innerWidth * 0.55)
    const candidates = Array.from(document.querySelectorAll("aside, section, div")).filter(el => {
      const r = el.getBoundingClientRect();
      return r.left > window.innerWidth * 0.55 && r.width >= 230 && r.width <= 460 && r.height >= 360;
    });
    for (const c of candidates) {
      const txt = (c.innerText || "").toLowerCase();
      if ((txt.includes("open long") || txt.includes("відкрити лонг") || txt.includes("открыть лонг") || txt.includes("long")) &&
          (txt.includes("price") || txt.includes("ціна") || txt.includes("цена"))) {
        return c;
      }
    }
    return document.body;
  }

  function expandTpSlIfCollapsed(root) {
    const labels = Array.from(root.querySelectorAll("label, span, div"));
    for (const el of labels) {
      const t = (el.textContent || "").trim().toLowerCase();
      if (t === "tp/sl" || t === "long tp/sl" || t === "short tp/sl" || t === "тейк-профит/стоп-лосс" || t === "tp / sl") {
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
    expandTpSlIfCollapsed(root);

    const inputs = Array.from(root.querySelectorAll("input"))
      .filter(el => !el.disabled && !el.readOnly && el.type !== "checkbox" && el.type !== "radio" && el.type !== "hidden" && isVisible(el));

    const filled = [];
    let priceDone = false;
    let qtyDone = false;
    let tpDone = false;
    let slDone = false;

    const symBase = (payload.sym || "BTC_USDT").split("_")[0].toLowerCase();

    for (const inp of inputs) {
      const ctx = getFieldContextText(inp);

      // 1. Take Profit input
      if (!tpDone && payload.tp && (ctx.includes("take profit") || ctx.includes("тейк") || ctx.includes("tp price") || /\btp\b/.test(ctx))) {
        if (setNativeInputValue(inp, payload.tp)) {
          tpDone = true;
          filled.push("TP: " + payload.tp);
        }
        continue;
      }

      // 2. Stop Loss input
      if (!slDone && payload.sl && (ctx.includes("stop loss") || ctx.includes("стоп") || ctx.includes("sl price") || /\bsl\b/.test(ctx))) {
        if (setNativeInputValue(inp, payload.sl)) {
          slDone = true;
          filled.push("SL: " + payload.sl);
        }
        continue;
      }

      // 3. Price input (Limit / Post-Only)
      if (!priceDone && payload.entry && (ctx.includes("price") || ctx.includes("ціна") || ctx.includes("цена")) && !ctx.includes("trigger") && !ctx.includes("тригер")) {
        if (setNativeInputValue(inp, payload.entry)) {
          priceDone = true;
          filled.push("Ціна: " + payload.entry);
        }
        continue;
      }

      // 4. Quantity / Cost / Value input
      if (!qtyDone && (ctx.includes("quantity") || ctx.includes("amount") || ctx.includes("cost") || ctx.includes("value") || ctx.includes("кількість") || ctx.includes("количество") || ctx.includes("сума") || ctx.includes("объем"))) {
        let valToUse = payload.usdt;
        let labelUnit = "USDT";
        if (ctx.includes("cost") || ctx.includes("маржа") || ctx.includes("вартість")) {
          valToUse = payload.margin;
          labelUnit = "Маржа USDT";
        } else if (ctx.includes(symBase) && !ctx.includes("usdt")) {
          valToUse = payload.qty;
          labelUnit = symBase.toUpperCase();
        }
        if (valToUse && setNativeInputValue(inp, valToUse)) {
          qtyDone = true;
          filled.push("Обсяг: " + valToUse + " " + labelUnit);
        }
        continue;
      }
    }

    const missing = [];
    if (!priceDone) missing.push("Ціна (перевір вкладку Limit)");
    if (!qtyDone) missing.push("Обсяг");
    if (!tpDone) missing.push("TP");
    if (!slDone) missing.push("SL");
    return { filled, missing };
  }

  // Safe helper: opens MEXC's leverage modal & types recommended leverage (user still confirms!)
  function helpSetLeverage(lev) {
    const root = getOrderPanelRoot();
    const btns = Array.from(root.querySelectorAll("button, span, div")).filter(el => {
      const t = (el.textContent || "").trim();
      return /^\d{1,3}x$/i.test(t) && isVisible(el);
    });
    if (btns.length > 0) {
      btns[0].click();
      setTimeout(() => {
        const modalInputs = Array.from(document.querySelectorAll('div[role="dialog"] input, .ant-modal input'))
          .filter(el => isVisible(el) && el.type !== "range");
        if (modalInputs.length > 0) {
          setNativeInputValue(modalInputs[0], String(lev));
          updateHudStatus("Плече " + lev + "x підставлено у вікно — натисни Confirm (Підтвердити)!");
        } else {
          updateHudStatus("Обери " + lev + "x Isolated у вікні плеча MEXC.");
        }
      }, 350);
    } else {
      updateHudStatus("Натисни на кнопку плеча (напр. 10x) праворуч угорі та вистав " + lev + "x Isolated.");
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

  function renderHud(payload) {
    const old = document.getElementById("flippulse-hud");
    if (old) old.remove();

    const hud = document.createElement("div");
    hud.id = "flippulse-hud";
    if (payload.stage === "PREPARE") hud.classList.add("fp-prep");
    else if (payload.dir === "SHORT") hud.classList.add("fp-short");

    const dirColor = payload.dir === "SHORT" ? "#f87171" : "#34d399";
    const stageTxt = payload.stage === "PREPARE" ? "🟡 ПІДГОТОВКА" : "⚡ АВТОЗАПОВНЕННЯ";

    hud.innerHTML =
      '<div class="fp-head">' +
        '<div class="fp-title">' + stageTxt + ' · ' + payload.sym + ' <span style="color:' + dirColor + ';">' + payload.dir + '</span></div>' +
        '<button class="fp-close" id="fp-close-btn" title="Сховати">×</button>' +
      '</div>' +
      '<div class="fp-body">' +
        '<div class="fp-grid">' +
          '<div class="fp-cell" data-copy="' + payload.lev + '"><span>Плече ISO</span><b style="color:#fbbf24;">' + payload.lev + 'x</b></div>' +
          '<div class="fp-cell" data-copy="' + payload.margin + '"><span>Маржа ($)</span><b style="color:#38bdf8;">$' + payload.margin + '</b></div>' +
          '<div class="fp-cell" data-copy="' + payload.usdt + '"><span>Позиція ($)</span><b>$' + payload.usdt + '</b></div>' +
          '<div class="fp-cell" data-copy="' + payload.entry + '"><span>Вхід Maker</span><b>' + payload.entry + '</b></div>' +
          '<div class="fp-cell" data-copy="' + payload.sl + '"><span>Стоп SL</span><b style="color:#f87171;">' + payload.sl + '</b></div>' +
          '<div class="fp-cell" data-copy="' + payload.tp + '"><span>Ціль TP2</span><b style="color:#34d399;">' + payload.tp + '</b></div>' +
        '</div>' +
        '<div class="fp-log" id="fp-hud-status">Заповнення форми MEXC...</div>' +
        '<div class="fp-btns">' +
          '<button class="fp-btn" id="fp-fill-btn">⚡ Заповнити форму</button>' +
          '<button class="fp-btn amber" id="fp-lev-btn">Плече ' + payload.lev + 'x</button>' +
        '</div>' +
        '<div class="fp-safe">🛡 Anti-Ban: ордер НЕ відправляється автоматично · клік на плитку копіює цифру</div>' +
      '</div>';

    document.body.appendChild(hud);

    document.getElementById("fp-close-btn").onclick = () => hud.remove();
    document.getElementById("fp-fill-btn").onclick = () => runFillWithReport();
    document.getElementById("fp-lev-btn").onclick = () => helpSetLeverage(payload.lev);
    hud.querySelectorAll(".fp-cell").forEach(cell => {
      cell.onclick = () => {
        copyText(cell.getAttribute("data-copy"), cell);
        updateHudStatus("Скопійовано: " + cell.getAttribute("data-copy"));
      };
    });
  }

  function runFillWithReport() {
    if (!activePayload) return;
    const res = autofillMexcForm(activePayload);
    if (res.filled.length > 0) {
      let msg = "✅ Заповнено: " + res.filled.join(" | ");
      if (res.missing.length > 0) msg += " (перевір: " + res.missing.join(", ") + ")";
      updateHudStatus(msg);
    } else {
      updateHudStatus("Форма MEXC ще завантажується — натисни «Заповнити форму» через 1с або клікни цифри вище.");
    }
  }

  function parseHashPayload() {
    const hash = window.location.hash || "";
    if (!hash.includes("fp_entry=")) return null;
    const params = new URLSearchParams(hash.replace(/^#/, ""));
    const payload = {
      sym: params.get("fp_sym") || "",
      dir: params.get("fp_dir") || "LONG",
      stage: params.get("fp_stage") || "ENTER",
      entry: params.get("fp_entry") || "",
      sl: params.get("fp_sl") || "",
      tp: params.get("fp_tp") || "",
      margin: params.get("fp_margin") || "",
      usdt: params.get("fp_usdt") || "",
      qty: params.get("fp_qty") || "",
      lev: params.get("fp_lev") || "5",
      risk: params.get("fp_risk") || ""
    };
    // Clean hash from URL bar immediately (keeps MEXC URL spotless)
    try {
      history.replaceState(null, "", window.location.pathname + window.location.search);
    } catch (e) {}
    return payload;
  }

  function handleIncomingPayload() {
    const p = parseHashPayload();
    if (!p) return;
    activePayload = p;
    renderHud(p);
    // Attempt autofill twice (after MEXC React panel mounts and after TP/SL expands)
    setTimeout(runFillWithReport, 900);
    setTimeout(runFillWithReport, 2100);
  }

  window.addEventListener("hashchange", handleIncomingPayload);
  handleIncomingPayload();
})();
