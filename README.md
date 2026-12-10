# FlipPulse AI v1.7.0 — 30 монет 0-Fee MEXC + Живий контроль комісій + Android OTA + PC Autofill

Проєкт налаштовано під профіль GitHub **`https://github.com/vysochak1-collab`** (`app/flippulse-ota.jks` для OTA-оновлень прямо на телефоні).

## Що нового у v1.7.0

1. **30 ліквідних монет 0-Fee за замовчуванням** у Watchlist:
   `BTC_USDT,ETH_USDT,SOL_USDT,BNB_USDT,XRP_USDT,DOGE_USDT,ADA_USDT,AVAX_USDT,SUI_USDT,LINK_USDT,DOT_USDT,LTC_USDT,BCH_USDT,NEAR_USDT,APT_USDT,TON_USDT,TRX_USDT,UNI_USDT,AAVE_USDT,OP_USDT,ARB_USDT,ENA_USDT,HYPE_USDT,PEPE_USDT,WIF_USDT,TIA_USDT,INJ_USDT,RENDER_USDT,WLD_USDT,SEI_USDT`
2. **Живе визначення комісії MEXC для кожної монети (`MexcApiClient.kt`):**
   - За **1 груповий запит** `GET /api/v1/contract/detail` додаток завантажує реальні `makerFeeRate` та `takerFeeRate` для всіх ф'ючерсів MEXC (оновлюється кожні 30 хв).
   - На картках графіка, радара, ПК-монітора й Telegram відображається статус **`0% FEE`** або **`FEE X%/Y%`**.
   - У налаштуваннях додано перемикач **«Тільки 0-Fee монети»** і кнопку **«🔄 Авто-підбір 30 монет 0-Fee з MEXC»**.
3. **Комісійно-точний калькулятор і `FEE_BLOCK` (`FlipAiEngine.kt`):**
   - Якщо на монеті є комісія, вона автоматично враховується в ризику стоп-лосса (`effectiveStopPct`) та показується **Чистий TP2 після комісій**.
   - Якщо комісія з'їдає `> 20%` від цілі `TP2`, сигнал автоматично блокується статусом **`FEE_BLOCK`**.
4. **Оптимізація під 30 монет без перевищення лімітів Anti-Ban:**
   - Плавна посимвольна підписка WebSocket `sub.ticker` (інтервал `110мс`, усі 30 монет у реальному часі).
   - Пріоритетний стартовий прогрів усіх 30 пулів ліквідності (~60 с), кеш спот-обсягів `90 с`, навантаження REST `< 15 req / 10s` (менше 5% від ліміту MEXC).
5. **У комплекті:** оновлене розширення **`MEXC-PC-Autofill-Extension`** (v1.7.1, прямий зв'язок із телефоном + фікс мовних редіректів MEXC).
