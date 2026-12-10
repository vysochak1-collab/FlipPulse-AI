(function () {
  "use strict";
  if (window.__FP_MAIN_FILLER_LOADED__) return;
  window.__FP_MAIN_FILLER_LOADED__ = true;

  function cleanNum(v) {
    if (v === null || v === undefined) return "";
    const s = String(v).trim();
    if (!s || s === "--" || s === "NaN") return "";
    const n = Number(s);
    if (!Number.isFinite(n) || n <= 0) return "";
    // Strip useless trailing zeros (e.g. "0.816700" -> "0.8167", "150.00" -> "150")
    return s.includes(".") ? s.replace(/\.?0+$/, "") : s;
  }

  function isVisible(el) {
    if (!el) return false;
    const r = el.getBoundingClientRect();
    const st = window.getComputedStyle(el);
    return r.width > 16 && r.height > 10 && st.visibility !== "hidden" && st.display !== "none" && st.opacity !== "0";
  }

  /**
   * MAIN-WORLD React 16/17/18 + AntD input writer:
   * Because we run in world:"MAIN", we see React's real _valueTracker AND __reactProps$!
   */
  function writeReactInput(el, rawVal) {
    const val = cleanNum(rawVal);
    if (!el || !val) return false;
    try {
      el.focus();
      const prevVal = el.value;
      const propDesc = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, "value");
      const nativeSetter = propDesc && propDesc.set ? propDesc.set : null;

      // Step 1: Set native value + reset React's real MAIN-world _valueTracker
      if (nativeSetter) nativeSetter.call(el, val); else el.value = val;
      if (el._valueTracker) {
        el._valueTracker.setValue(prevVal === val ? "" : prevVal);
      }

      // Step 2: Dispatch real input & change events
      el.dispatchEvent(new InputEvent("input", { bubbles: true, cancelable: true, data: val, inputType: "insertText" }));
      el.dispatchEvent(new Event("change", { bubbles: true }));

      // Step 3: Directly invoke React's __reactProps$.onChange if present (handles custom AntD InputNumber!)
      const propsKey = Object.keys(el).find((k) => k.startsWith("__reactProps$") || k.startsWith("__reactEventHandlers$"));
      if (propsKey && el[propsKey] && typeof el[propsKey].onChange === "function") {
        // Re-ensure DOM value is set right before calling React handler
        if (el.value !== val) if (nativeSetter) nativeSetter.call(el, val); else el.value = val;
        try {
          el[propsKey].onChange({
            target: el,
            currentTarget: el,
            type: "change",
            nativeEvent: new InputEvent("input", { bubbles: true, data: val }),
            preventDefault: function () {},
            stopPropagation: function () {},
            persist: function () {}
          });
        } catch (e) {}
      }

      // Step 4: If value still wasn't accepted, use browser native insertText command
      if (!el.value || Number(el.value) !== Number(val)) {
        el.focus();
        try { el.select(); } catch (e) {}
        document.execCommand("selectAll", false, null);
        document.execCommand("insertText", false, val);
        el.dispatchEvent(new Event("input", { bubbles: true }));
      }
      return true;
    } catch (e) {
      return false;
    }
  }

  function findOrderPanel() {
    // Anchor on "Open Long" / "Відкрити лонг" / "Открыть лонг" button
    const btns = Array.from(document.querySelectorAll("button, div[role='button']")).filter((el) => {
      if (el.closest("#flippulse-hud") || !isVisible(el)) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "open long" || t === "buy/long" || t === "відкрити лонг" || t === "открыть лонг" || t === "купити/лонг" || t === "купить/лонг";
    });

    for (const btn of btns) {
      let cur = btn;
      for (let d = 0; d < 14 && cur && cur.parentElement; d++) {
        cur = cur.parentElement;
        const r = cur.getBoundingClientRect();
        const txt = (cur.innerText || "").toLowerCase();
        const hasTabs = (txt.includes("limit") || txt.includes("ліміт") || txt.includes("лимит")) &&
                        (txt.includes("market") || txt.includes("ринок") || txt.includes("рынок"));
        const hasShort = txt.includes("open short") || txt.includes("sell/short") || txt.includes("відкрити шорт") || txt.includes("открыть шорт");
        if (hasTabs && hasShort && r.width >= 200 && r.width <= 640 && r.height >= 240) {
          return cur;
        }
      }
    }

    // Fallback: rightmost container holding Isolated/Cross + Open Long
    const panels = Array.from(document.querySelectorAll("aside, section, div")).filter((el) => {
      if (el.closest("#flippulse-hud")) return false;
      const r = el.getBoundingClientRect();
      if (r.left < window.innerWidth * 0.45 || r.width < 200 || r.width > 580 || r.height < 260) return false;
      const txt = (el.innerText || "").toLowerCase();
      return (txt.includes("isolated") || txt.includes("cross") || txt.includes("ізольована") || txt.includes("изолированная")) &&
             (txt.includes("open long") || txt.includes("відкрити лонг") || txt.includes("tp/sl"));
    });
    if (panels.length > 0) {
      panels.sort((a, b) => (a.getBoundingClientRect().width * a.getBoundingClientRect().height) - (b.getBoundingClientRect().width * b.getBoundingClientRect().height));
      return panels[0];
    }
    return null;
  }

  function getTextInputs(root) {
    if (!root) return [];
    return Array.from(root.querySelectorAll("input")).filter((el) => {
      if (el.closest("#flippulse-hud") || el.disabled || el.readOnly) return false;
      if (["checkbox", "radio", "hidden", "range", "search", "submit", "button"].includes(el.type)) return false;
      return isVisible(el);
    });
  }

  function getRowLabel(el) {
    const parts = [
      el.placeholder || "",
      el.getAttribute("aria-label") || "",
      el.name || "",
      el.id || ""
    ];
    let cur = el;
    for (let i = 0; i < 4 && cur && cur.parentElement; i++) {
      const parent = cur.parentElement;
      const count = Array.from(parent.querySelectorAll("input")).filter(
        (x) => !["checkbox", "radio", "hidden", "range"].includes(x.type) && isVisible(x)
      ).length;
      if (count > 1) break;
      cur = parent;
      const t = (cur.innerText || "").replace(/\s+/g, " ").trim();
      if (t.length > 0 && t.length <= 90) parts.push(t);
    }
    if (cur && cur.previousElementSibling) {
      const pt = (cur.previousElementSibling.innerText || "").replace(/\s+/g, " ").trim();
      if (pt.length > 0 && pt.length <= 60) parts.push(pt);
    }
    return parts.join(" ").toLowerCase();
  }

  function findSliderTopY(root) {
    // MEXC always places the 0%..25%..50%..75%..100% slider RIGHT BELOW Price & Quantity and ABOVE TP/SL!
    const slider = root.querySelector('.ant-slider, [role="slider"], [class*="slider" i], [class*="Slider"]');
    if (slider && isVisible(slider)) {
      return slider.getBoundingClientRect().top;
    }
    // Fallback: look for the "25%" / "50%" text row
    const pctEl = Array.from(root.querySelectorAll("span, div")).find((el) => {
      return isVisible(el) && (el.textContent || "").trim() === "50%";
    });
    return pctEl ? pctEl.getBoundingClientRect().top : null;
  }

  function ensureLimitSelected(root) {
    if (!root) return false;
    const sliderY = findSliderTopY(root);
    const inputsAbove = getTextInputs(root).filter((el) => !sliderY || el.getBoundingClientRect().top < sliderY);
    // In Limit mode there are ALWAYS >= 2 inputs above the slider (Price + Quantity); in Market mode only 1!
    if (inputsAbove.length >= 2) return false;

    const limitTab = Array.from(root.querySelectorAll("span, div, button, a")).find((el) => {
      if (!isVisible(el) || el.children.length > 1) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "limit" || t === "ліміт" || t === "лимит";
    });
    if (limitTab) {
      limitTab.click();
      return true;
    }
    return false;
  }

  function ensureTpSlOpen(root) {
    if (!root) return false;
    const sliderY = findSliderTopY(root);
    const inputsBelow = sliderY ? getTextInputs(root).filter((el) => el.getBoundingClientRect().top > sliderY) : [];
    if (inputsBelow.length >= 2) return false;

    const tpSlNodes = Array.from(root.querySelectorAll("label, span, div")).filter((el) => {
      if (!isVisible(el)) return false;
      const t = (el.textContent || "").trim().toLowerCase();
      return t === "tp/sl" || t === "tp / sl" || t === "long tp/sl" || t === "short tp/sl" || t === "тейк-профіт/стоп-лосс" || t === "тейк-профит/стоп-лосс";
    });
    for (const el of tpSlNodes) {
      const cb = el.querySelector('input[type="checkbox"]') || (el.parentElement && el.parentElement.querySelector('input[type="checkbox"]'));
      if (cb) {
        if (!cb.checked) {
          cb.click();
          return true;
        }
      } else {
        el.click();
        return true;
      }
    }
    return false;
  }

  function executeFill(payload, doneCb) {
    const root = findOrderPanel();
    if (!root) {
      doneCb({ ok: false, msg: "Не знайдено праву панель ордерів MEXC (розгорни вікно браузера на повний екран)." });
      return;
    }

    const clickedLimit = ensureLimitSelected(root);
    setTimeout(() => {
      const root2 = findOrderPanel() || root;
      const clickedTpSl = ensureTpSlOpen(root2);

      setTimeout(() => {
        const root3 = findOrderPanel() || root2;
        const allInputs = getTextInputs(root3).sort((a, b) => a.getBoundingClientRect().top - b.getBoundingClientRect().top);
        const sliderY = findSliderTopY(root3);

        const aboveSlider = sliderY ? allInputs.filter((el) => el.getBoundingClientRect().top < sliderY) : allInputs.slice(0, 2);
        const belowSlider = sliderY ? allInputs.filter((el) => el.getBoundingClientRect().top > sliderY) : allInputs.slice(2);

        let priceInp = null;
        let qtyInp = null;
        let tpInp = null;
        let slInp = null;

        // Classify inputs ABOVE the slider (Price & Quantity)
        for (const inp of aboveSlider) {
          const ctx = getRowLabel(inp);
          if (!priceInp && (ctx.includes("price") || ctx.includes("ціна") || ctx.includes("цена")) && !ctx.includes("trigger")) {
            priceInp = inp;
          } else if (!qtyInp && (ctx.includes("quantity") || ctx.includes("amount") || ctx.includes("cost") || ctx.includes("value") || ctx.includes("кількість") || ctx.includes("количество") || ctx.includes("обсяг") || ctx.includes("объем") || ctx.includes("сума") || ctx.includes("маржа"))) {
            qtyInp = inp;
          }
        }
        // Bulletproof positional fallback above slider: 1st = Price, 2nd = Quantity!
        if (aboveSlider.length >= 2) {
          if (!priceInp) priceInp = aboveSlider[0] !== qtyInp ? aboveSlider[0] : aboveSlider[1];
          if (!qtyInp) qtyInp = aboveSlider.find((x) => x !== priceInp) || null;
        } else if (aboveSlider.length === 1 && !qtyInp) {
          qtyInp = aboveSlider[0];
        }

        // Classify inputs BELOW the slider (TP & SL, skipping ROI% / ROE% boxes!)
        const priceLikeBelow = belowSlider.filter((inp) => {
          const ctx = getRowLabel(inp);
          const ph = (inp.placeholder || "").toLowerCase();
          if (ph.includes("%") || ph.includes("roi") || ph.includes("roe") || ctx.includes("roi") || ctx.includes("roe")) return false;
          // If 2 inputs share the exact same Y row, keep only the LEFTMOST one (Price), skip right one (% change)
          const r = inp.getBoundingClientRect();
          const hasLeftSibling = belowSlider.some((other) => other !== inp && Math.abs(other.getBoundingClientRect().top - r.top) < 12 && other.getBoundingClientRect().left < r.left - 15);
          return !hasLeftSibling;
        });

        for (const inp of priceLikeBelow) {
          const ctx = getRowLabel(inp);
          if (!tpInp && (ctx.includes("take profit") || ctx.includes("тейк") || /\btp\b/.test(ctx))) tpInp = inp;
          else if (!slInp && (ctx.includes("stop loss") || ctx.includes("стоп") || /\bsl\b/.test(ctx))) slInp = inp;
        }
        // Positional fallback below slider: 1st left-column box = TP, 2nd left-column box = SL!
        if (!tpInp && priceLikeBelow.length >= 1) tpInp = priceLikeBelow[0];
        if (!slInp && priceLikeBelow.length >= 2) slInp = priceLikeBelow.find((x) => x !== tpInp) || null;

        const symBase = (payload.sym || "BTC_USDT").split("_")[0].toLowerCase();
        const targets = [];

        if (priceInp && cleanNum(payload.entry)) {
          writeReactInput(priceInp, payload.entry);
          targets.push({ name: "Ціна", el: priceInp, expected: cleanNum(payload.entry) });
        }

        if (qtyInp) {
          const qCtx = getRowLabel(qtyInp);
          let qVal = payload.usdt;
          let qUnit = "USDT";
          if (qCtx.includes("cost") || qCtx.includes("маржа") || qCtx.includes("вартість") || qCtx.includes("стоимость")) {
            qVal = payload.margin;
            qUnit = "Маржа";
          } else if (qCtx.includes(symBase) && !qCtx.includes("usdt")) {
            qVal = payload.qty;
            qUnit = symBase.toUpperCase();
          }
          if (cleanNum(qVal)) {
            writeReactInput(qtyInp, qVal);
            targets.push({ name: "Обсяг(" + qUnit + ")", el: qtyInp, expected: cleanNum(qVal) });
          }
        }

        if (tpInp && cleanNum(payload.tp)) {
          writeReactInput(tpInp, payload.tp);
          targets.push({ name: "TP", el: tpInp, expected: cleanNum(payload.tp) });
        }
        if (slInp && cleanNum(payload.sl)) {
          writeReactInput(slInp, payload.sl);
          targets.push({ name: "SL", el: slInp, expected: cleanNum(payload.sl) });
        }

        // Honest 180ms read-back verification (proves MEXC's React state actually KEPT the values!)
        setTimeout(() => {
          const stuck = [];
          const rejected = [];
          for (const t of targets) {
            const actual = (t.el.value || "").trim();
            if (actual.length > 0 && Number(actual) > 0) {
              stuck.push(t.name + ": " + actual);
            } else {
              rejected.push(t.name);
            }
          }
          let msg;
          if (stuck.length > 0) {
            msg = "✅ Вставлено (" + stuck.length + "): " + stuck.join(" | ");
            if (rejected.length > 0) msg += " · не прийнято: " + rejected.join(", ");
          } else {
            msg = "⚠️ Знайдено полів: " + allInputs.length + " (над слайдером: " + aboveSlider.length + ", під: " + belowSlider.length + "), але MEXC не прийняв значення. Клікни плитки вище для копіювання.";
          }
          doneCb({ ok: stuck.length > 0, msg, foundCount: allInputs.length });
        }, 180);
      }, clickedTpSl ? 380 : 60);
    }, clickedLimit ? 340 : 40);
  }

  function executeLeverage(lev, doneCb) {
    const val = cleanNum(lev);
    if (!val) {
      doneCb({ ok: false, msg: "Немає значення плеча." });
      return;
    }
    const root = findOrderPanel();
    if (!root) {
      doneCb({ ok: false, msg: "Вистав плече " + val + "x Isolated у правій панелі вручну." });
      return;
    }
    const levBtn = Array.from(root.querySelectorAll("button, span, div")).find((el) => {
      if (el.closest("#flippulse-hud") || !isVisible(el) || el.children.length > 1) return false;
      return /^\d{1,3}x$/i.test((el.textContent || "").trim());
    });
    if (!levBtn) {
      doneCb({ ok: false, msg: "Натисни на кнопку плеча (напр. 20X) праворуч угорі та вистав " + val + "x Isolated." });
      return;
    }
    levBtn.click();
    setTimeout(() => {
      const modalInputs = Array.from(document.querySelectorAll('div[role="dialog"] input, .ant-modal input, [class*="modal" i] input'))
        .filter((el) => isVisible(el) && el.type !== "range" && el.type !== "checkbox");
      if (modalInputs.length > 0) {
        writeReactInput(modalInputs[0], val);
        doneCb({ ok: true, msg: "✅ Плече " + val + "x вставлено у вікно — натисни Confirm (Підтвердити)!" });
      } else {
        doneCb({ ok: false, msg: "Обери " + val + "x Isolated у відкритому вікні плеча MEXC." });
      }
    }, 400);
  }

  // Listen to requests from isolated content.js
  window.addEventListener("message", (ev) => {
    if (ev.source !== window || !ev.data || ev.data.source !== "FP_EXT_TO_PAGE") return;
    const { reqId, action, payload, lev } = ev.data;
    const reply = (result) => {
      window.postMessage({ source: "FP_PAGE_TO_EXT", reqId, result }, "*");
    };
    if (action === "AUTOFILL") {
      executeFill(payload || {}, reply);
    } else if (action === "LEVERAGE") {
      executeLeverage(lev, reply);
    } else if (action === "PING") {
      reply({ ok: true, mainWorld: true });
    }
  });
})();
