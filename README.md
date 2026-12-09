# FlipPulse AI v1.6 — Перевірений на реальних API та угодах MEXC (Android OTA + PC Autofill)

Проєкт налаштовано під профіль GitHub **`https://github.com/vysochak1-collab`** (`app/flippulse-ota.jks` для оновлень прямо на телефоні).

## Що виправлено після прогону на реальних схемах MEXC та реальних угодах (v1.6)

1. **WebSocket `sub.ticker` + `"gzip": false` (`MexcWsStream.kt`):** загальний канал `push.tickers` на MEXC не містить `holdVol` (OI), `fundingRate` та `amount24`. У v1.6 додано посимвольну підписку `sub.ticker` (з реальним OI і фандингом), декодер бінарних GZIP-фреймів та захист від занулення OI у `MexcApiClient.kt`.
2. **Актуальний ендпоінт виставлення ордера (`MexcApiClient.kt`):** оновлено з застарілого `/api/v1/private/order/submit` на актуальний офіційний **`POST /api/v1/private/order/create`**.
3. **Усунено Race Condition подвійного закриття позиції (`FlipMonitorService.kt`):** додано атомарне блокування `positionLock` — WebSocket і REST-цикл більше не можуть двічі закрити ту саму угоду й подвоїти PnL або навчання ШІ.
4. **Точний перерахунок `contractSize` у `deals` і стакані + прапор ліквідацій `O=2` (`MexcApiClient.kt`, `FlipAiEngine.kt`):** обсяги угод і стінок тепер множаться на реальний `contractSize`, а прапор закриття позицій `O=2` дає ранній сигнал виснаження ще в перші 3 хвилини після запуску.
5. **Захист кешу специфікації контракту (`MexcApiClient.kt`):** при збої мережі fallback-значення більше не кешуються — ордер по DOGE/XRP/SOL ніколи не округлиться за тіком BTC.
6. **Реалістичне виконання Maker-ліміток у `PAPER_AUTO` + чисте перемикання ТФ (`FlipMonitorService.kt`):** лімітка чекає реального дотику ціни і скасовується, якщо ціна втекла > `0.35%` без заповнення.
