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

  function isValidNum(v) {
    if (v === null || v === undefined) return false;
    const s = String(v).trim();
    if (!s || s === "--" || s === "NaN") return false;
    const n = Number(s);
    return Number.isFinite(n) && n > 0;
  }

  function isVisible(el) {
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    const st = window.getComputedStyle(el);
    return rect.width > 18 && rect.height > 12 && st.visibility !== "hidden" && st.display !== "none" && st.opacity !== "0";
  }

  /**
   * Dual-engine React 18 / AntD input setter:
   * 1) Tries native value setter + _valueTracker reset + InputEvent("beforeinput"/"input") + change + blur
   * 2) Verifies el.value actually stuck; if React rejected it, falls back to execCommand("selectAll") + execCommand("insertText")!
   */
  function setMexcInputValue(inputEl, rawVal) {
    if (!inputEl || !isValidNum(rawVal)) return false;
    const strVal = String(rawVal).trim();
    try {
      inputEl.scrollIntoView({ block: "nearest", inline: "nearest" });
    } catch (e) {}

    try {
      inputEl.focus();
      inputEl.click();
      const prevVal = inputEl.value;
      const desc = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, "value");
      if (desc && desc.set) {
        desc.set.call(inputEl, strVal);
      } else {
        inputEl.value = strVal;
      }
      if (inputEl._valueTracker) {
        inputEl._valueTracker.setValue(prevVal === strVal ? "" : prevVal);
      }
      inputEl.dispatchEvent(new InputEvent("beforeinput", { bubbles: true, cancelable: true, data: strVal, inputType: "insertText" }));
      inputEl.dispatchEvent(new InputEvent("input", { bubbles: true, data: strVal, inputType: "insertText" }));
      inputEl.dispatchEvent(new Event("change", { bubbles: true }));

      // Fallback if React controlled input wiped or refused the synthetic setter
      if (inputEl.value !== strVal) {
        inputEl.focus();
        try {
          inputEl.select();
        } catch (e) {}
        document.execCommand("selectAll", false, null);
        document.execCommand("insertText", false, strVal);
        inputEl.dispatchEvent(new Event("input", { bubbles: true }));
        inputEl.dispatchEvent(new Event("change", { bubbles: true }));
      }
      inputEl.dispatchEvent(new Event("blur", { bubbles: true }));
      return inputEl.value.length > 0;
    } catch (e) {
      return false;
    }
  }

  /**
   * Finds the EXACT MEXC right-side order panel by anchoring on the "Open Long" / "Відкрити лонг" button
   * and walking up its DOM parents — works in BOTH Market and Limit mode, any language, any zoom!
   */
  function getOrderPanelRoot() {
    const orderBtns = Array.from(document.querySelectorAll("button, div[role='button']")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      if (!isVisible(el)) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "open long" || t === "buy/long" || t === "відкрити лонг" || t === "открыть лонг" || t === "купити/лонг" || t === "купить/лонг";
    });

    for (const btn of orderBtns) {
      let cur = btn;
      for (let depth = 0; depth < 12 && cur && cur.parentElement; depth++) {
        cur = cur.parentElement;
        const r = cur.getBoundingClientRect();
        const txt = (cur.innerText || "").toLowerCase();
        const hasTabs = (txt.includes("limit") || txt.includes("ліміт") || txt.includes("лимит")) &&
                        (txt.includes("market") || txt.includes("ринок") || txt.includes("рынок"));
        const hasOpenShort = txt.includes("open short") || txt.includes("sell/short") || txt.includes("відкрити шорт") || txt.includes("открыть шорт");
        if (hasTabs && hasOpenShort && r.width >= 210 && r.width <= 620 && r.height >= 260) {
          return cur;
        }
      }
    }

    // Secondary fallback: rightmost panel containing Isolated/Cross + TP/SL
    const panels = Array.from(document.querySelectorAll("aside, section, div")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      const r = el.getBoundingClientRect();
      if (r.left < window.innerWidth * 0.45 || r.width < 210 || r.width > 560 || r.height < 280) return false;
      const txt = (el.innerText || "").toLowerCase();
      return (txt.includes("isolated") || txt.includes("cross") || txt.includes("ізольована") || txt.includes("изолированная")) &&
             (txt.includes("tp/sl") || txt.includes("open long") || txt.includes("відкрити лонг"));
    });
    if (panels.length > 0) {
      // Pick the SMALLEST enclosing container (innermost = exact order panel!)
      panels.sort((a, b) => (a.getBoundingClientRect().width * a.getBoundingClientRect().height) - (b.getBoundingClientRect().width * b.getBoundingClientRect().height));
      return panels[0];
    }
    return null;
  }

  /**
   * Automatically switches MEXC order panel from Market -> Limit if Limit tab isn't active yet.
   */
  function ensureLimitTab(root) {
    if (!root) return false;
    const candidates = Array.from(root.querySelectorAll("span, div, button, a")).filter((el) => {
      if (!isVisible(el) || el.children.length > 1) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "limit" || t === "ліміт" || t === "лимит";
    });
    if (candidates.length === 0) return false;

    // Check if there is already a visible Price input inside the panel
    const panelInputs = getPanelTextInputs(root);
    const hasPriceAlready = panelInputs.some((inp) => {
      const ctx = getOwnRowContext(inp);
      return (ctx.includes("price") || ctx.includes("ціна") || ctx.includes("цена")) && !ctx.includes("take profit") && !ctx.includes("stop loss");
    });
    if (hasPriceAlready) return false;

    candidates[0].click();
    return true;
  }

  /**
   * Reliably expands MEXC's TP/SL section (handles both native checkbox and AntD custom span wrappers!).
   */
  function ensureTpSlExpanded(root) {
    if (!root) return false;
    const existingInputs = getPanelTextInputs(root);
    const hasTpOrSl = existingInputs.some((inp) => {
      const ctx = getOwnRowContext(inp);
      return ctx.includes("take profit") || ctx.includes("stop loss") || ctx.includes("тейк") || ctx.includes("стоп") || /\btp\b/.test(ctx) || /\bsl\b/.test(ctx);
    });
    if (hasTpOrSl) return false;

    const nodes = Array.from(root.querySelectorAll("label, span, div")).filter((el) => {
      if (!isVisible(el)) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "tp/sl" || t === "tp / sl" || t === "long tp/sl" || t === "short tp/sl" || t === "тейк-профіт/стоп-лосс" || t === "тейк-профит/стоп-лосс";
    });
    for (const el of nodes) {
      const cb = el.querySelector('input[type="checkbox"]') || (el.parentElement && el.parentElement.querySelector('input[type="checkbox"]'));
      if (cb) {
        if (!cb.checked) {
          cb.click();
          return true;
        }
      } else {
        // AntD custom checkbox without inner input -> click the label directly!
        el.click();
        return true;
      }
    }
    return false;
  }

  function getPanelTextInputs(root) {
    if (!root) return [];
    return Array.from(root.querySelectorAll("input")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      if (el.disabled || el.readOnly) return false;
      if (["checkbox", "radio", "hidden", "range", "search", "submit", "button"].includes(el.type)) return false;
      return isVisible(el);
    });
  }

  /**
   * Tight row-level context extractor (stops BEFORE merging sibling fields like Price + Quantity!).
   */
  function getOwnRowContext(inputEl) {
    const parts = [
      inputEl.placeholder || "",
      inputEl.getAttribute("aria-label") || "",
      inputEl.name || "",
      inputEl.id || ""
    ];
    let cur = inputEl;
    for (let i = 0; i < 4 && cur && cur.parentElement; i++) {
      const parent = cur.parentElement;
      // Stop climbing as soon as parent encloses MORE THAN ONE text input (that means we hit the whole form!)
      const innerTextInputs = Array.from(parent.querySelectorAll("input")).filter(
        (x) => !["checkbox", "radio", "hidden", "range"].includes(x.type) && isVisible(x)
      );
      if (innerTextInputs.length > 1) break;
      cur = parent;
      const txt = (cur.innerText || "").replace(/\s+/g, " ").trim();
      if (txt.length > 0 && txt.length <= 90) parts.push(txt);
    }
    // Also check immediately preceding label sibling above the input wrapper
    if (cur && cur.previousElementSibling) {
      const prevTxt = (cur.previousElementSibling.innerText || "").replace(/\s+/g, " ").trim();
      if (prevTxt.length > 0 && prevTxt.length <= 60) parts.push(prevTxt);
    }
    return parts.join(" ").toLowerCase();
  }

  function fillFieldsOnce(root, payload) {
    const inputs = getPanelTextInputs(root);
    const filled = [];
    let priceInp = null;
    let qtyInp = null;
    let tpInp = null;
    let slInp = null;

    const symBase = (payload.sym || detectCurrentSymbol() || "BTC_USDT").split("_")[0].toLowerCase();

    // Pass 1: Label-based exact classification using isolated single-row context
    for (const inp of inputs) {
      const ctx = getOwnRowContext(inp);
      if (!tpInp && (ctx.includes("take profit") || ctx.includes("тейк") || ctx.includes("tp price") || /\btp\b/.test(ctx)) && !ctx.includes("roi") && !ctx.includes("%")) {
        tpInp = inp;
        continue;
      }
      if (!slInp && (ctx.includes("stop loss") || ctx.includes("стоп") || ctx.includes("sl price") || /\bsl\b/.test(ctx)) && !ctx.includes("roi") && !ctx.includes("%")) {
        slInp = inp;
        continue;
      }
      if (!priceInp && (ctx.includes("price") || ctx.includes("ціна") || ctx.includes("цена")) && !ctx.includes("trigger") && !ctx.includes("тригер") && !ctx.includes("take") && !ctx.includes("stop")) {
        priceInp = inp;
        continue;
      }
      if (!qtyInp && (ctx.includes("quantity") || ctx.includes("amount") || ctx.includes("cost") || ctx.includes("value") || ctx.includes("кількість") || ctx.includes("количество") || ctx.includes("сума") || ctx.includes("сумма") || ctx.includes("обсяг") || ctx.includes("объем") || ctx.includes("маржа"))) {
        qtyInp = inp;
        continue;
      }
    }

    // Pass 2: Safe positional fallback inside the verified MEXC order panel (Top 2 inputs in Limit mode = Price & Quantity)
    const remaining = inputs.filter((x) => x !== priceInp && x !== qtyInp && x !== tpInp && x !== slInp);
    if (!priceInp && remaining.length >= 2) {
      priceInp = remaining.shift();
    }
    if (!qtyInp && remaining.length >= 1) {
      qtyInp = remaining.shift();
    }

    if (priceInp && isValidNum(payload.entry)) {
      if (setMexcInputValue(priceInp, payload.entry)) filled.push("Ціна " + payload.entry);
    }

    if (qtyInp) {
      const qCtx = getOwnRowContext(qtyInp);
      let val = payload.usdt;
      let unit = "USDT";
      if (qCtx.includes("cost") || qCtx.includes("маржа") || qCtx.includes("вартість") || qCtx.includes("стоимость")) {
        val = payload.margin;
        unit = "Маржа";
      } else if (qCtx.includes(symBase) && !qCtx.includes("usdt")) {
        val = payload.qty;
        unit = symBase.toUpperCase();
      }
      if (isValidNum(val) && setMexcInputValue(qtyInp, val)) {
        filled.push("Обсяг " + val + " " + unit);
      }
    }

    if (tpInp && isValidNum(payload.tp)) {
      if (setMexcInputValue(tpInp, payload.tp)) filled.push("TP " + payload.tp);
    }
    if (slInp && isValidNum(payload.sl)) {
      if (setMexcInputValue(slInp, payload.sl)) filled.push("SL " + payload.sl);
    }

    const missing = [];
    if (!priceInp) missing.push("Ціна");
    if (!qtyInp) missing.push("Обсяг");
    if (!tpInp) missing.push("TP");
    if (!slInp) missing.push("SL");
    return { totalInputs: inputs.length, filled, missing };
  }

  /**
   * Orchestrates 3-step async fill:
   * 1) Finds exact MEXC order panel
   * 2) Switches Market -> Limit if needed
   * 3) Expands TP/SL if collapsed -> waits for React mount -> fills all 4 fields!
   */
  function runAutofillSequence(silent) {
    if (!activePayload || !isValidNum(activePayload.entry)) {
      if (!silent) updateHudStatus("Немає цифр сигналу — натисни «Синхр.» або відкрий пару з PC_FlipDesk / Telegram.");
      return;
    }
    const root = getOrderPanelRoot();
    if (!root) {
      if (!silent) updateHudStatus("Не знайдено праву панель ордерів MEXC (розгорни вікно браузера на повний екран).");
      return;
    }

    const switchedLimit = ensureLimitTab(root);
    const delay1 = switchedLimit ? 300 : 30;

    setTimeout(() => {
      const root2 = getOrderPanelRoot() || root;
      const expandedTpSl = ensureTpSlExpanded(root2);
      const delay2 = expandedTpSl ? 360 : 40;

      setTimeout(() => {
        const root3 = getOrderPanelRoot() || root2;
        const res = fillFieldsOnce(root3, activePayload);
        if (res.filled.length > 0) {
          let msg = "✅ Вставлено (" + res.filled.length + "/" + Math.max(res.totalInputs, 2) + "): " + res.filled.join(" | ");
          if (res.missing.length > 0) msg += " · перевір: " + res.missing.join(", ");
          updateHudStatus(msg);
        } else if (!silent) {
          updateHudStatus("Знайдено " + res.totalInputs + " полів, але MEXC не прийняв значення. Клікни по плитках вище щоб скопіювати.");
        }
      }, delay2);
    }, delay1);
  }

  function helpSetLeverage(lev) {
    if (!isValidNum(lev)) return;
    const root = getOrderPanelRoot();
    if (!root) {
      updateHudStatus("Відкрий панель ордерів і вистав плече " + lev + "x Isolated вручну.");
      return;
    }
    const btns = Array.from(root.querySelectorAll("button, span, div")).filter((el) => {
      if (el.closest("#flippulse-hud") || !isVisible(el) || el.children.length > 1) return false;
      return /^\d{1,3}x$/i.test((el.textContent || "").trim());
    });
    if (btns.length > 0) {
      btns[0].click();
      setTimeout(() => {
        const modalInputs = Array.from(document.querySelectorAll('div[role="dialog"] input, .ant-modal input'))
          .filter((el) => isVisible(el) && el.type !== "range");
        if (modalInputs.length > 0) {
          setMexcInputValue(modalInputs[0], String(lev));
          updateHudStatus("Плече " + lev + "x вставлено у вікно — натисни Confirm (Підтвердити)!");
        } else {
          updateHudStatus("Обери " + lev + "x Isolated у відкритому вікні плеча MEXC.");
        }
      }, 380);
    } else {
      updateHudStatus("Натисни на кнопку плеча (напр. 20X) праворуч угорі та вистав " + lev + "x Isolated.");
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
      openOrUpdateHud(activePayload);
    };
    document.body.appendChild(fab);
  }

  /**
   * Creates HUD once and updates text nodes IN-PLACE so background 3s sync NEVER wipes
   * the IP input box while the user is typing or pasting!
   */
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
          '<div class="fp-title" id="fp-title-el">⚡ FLIPPULSE</div>' +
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
          '<div class="fp-log" id="fp-hud-status">Введи адресу PC Bridge з телефону або відкрий пару з PC_FlipDesk / Telegram.</div>' +
          '<div class="fp-btns">' +
            '<button class="fp-btn" id="fp-fill-btn">⚡ Заповнити форму</button>' +
            '<button class="fp-btn amber" id="fp-lev-btn">Плече</button>' +
          '</div>' +
          '<div class="fp-safe">🛡 Anti-Ban: ордер НЕ відправляється автоматично · клік на плитку копіює цифру</div>' +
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
      document.getElementById("fp-fill-btn").onclick = () => runAutofillSequence(false);
      document.getElementById("fp-lev-btn").onclick = () => {
        if (activePayload && isValidNum(activePayload.lev)) helpSetLeverage(activePayload.lev);
      };
      document.getElementById("fp-sync-btn").onclick = () => {
        const val = (document.getElementById("fp-bridge-in").value || "").trim().replace(/\/$/, "");
        bridgeUrl = val;
        if (chrome.storage && chrome.storage.local) {
          chrome.storage.local.set({ fp_bridge_url: val });
        }
        if (!bridgeTimer && bridgeUrl) {
          bridgeTimer = setInterval(() => pullFromPhoneBridge(false), 3000);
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

    // In-place update of classes and values (never touches #fp-bridge-in focus!)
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
        const effDir = sig.direction && sig.direction !== "NEUTRAL" ? sig.direction : (sig.prepareSide || "LONG");
        activePayload = {
          sym: sig.symbol || curSym,
          dir: effDir,
          stage: sig.signalStage || "SCAN",
          entry: fmtNum(sig.entryPrice),
          sl: fmtNum(sig.stopLoss),
          tp: fmtNum(sig.takeProfit2),
          margin: pl.marginUsdt ? Number(pl.marginUsdt).toFixed(2) : "10.00",
          usdt: pl.notionalUsdt ? Number(pl.notionalUsdt).toFixed(1) : "50.0",
          qty: pl.qtyCoins ? Number(pl.qtyCoins).toFixed(5) : "0.001",
          lev: String(pl.recommendedLeverage || 5)
        };
        if (hudOpen) {
          openOrUpdateHud(activePayload);
          if (manualClick) runAutofillSequence(false);
        } else if (sig.signalStage === "ENTER" || sig.signalStage === "PREPARE") {
          openOrUpdateHud(activePayload);
          runAutofillSequence(true);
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
            bridgeTimer = setInterval(() => pullFromPhoneBridge(false), 3000);
          }
        }
      });
    }

    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      openOrUpdateHud(p);
      setTimeout(() => runAutofillSequence(true), 1100);
    }
  }

  window.addEventListener("hashchange", () => {
    const p = parseHashPayload();
    if (p) {
      activePayload = p;
      openOrUpdateHud(p);
      setTimeout(() => runAutofillSequence(true), 900);
    }
  });

  init();
})();
