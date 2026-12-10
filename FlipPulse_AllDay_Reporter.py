import argparse
import json
import platform
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime


def copy_to_clipboard(text: str) -> bool:
    sys_name = platform.system().lower()
    try:
        if "windows" in sys_name:
            subprocess.run(["clip"], input=text.encode("utf-16le"), check=True)
            return True
        if "darwin" in sys_name:
            subprocess.run(["pbcopy"], input=text.encode("utf-8"), check=True)
            return True
        for cmd in (["xclip", "-selection", "clipboard"], ["xsel", "-b", "-i"]):
            try:
                subprocess.run(cmd, input=text.encode("utf-8"), check=True)
                return True
            except FileNotFoundError:
                continue
    except Exception:
        return False
    return False


def fetch_state(bridge_url: str, timeout: float = 5.0) -> dict:
    url = bridge_url.rstrip("/") + "/api/state"
    req = urllib.request.Request(url, headers={"User-Agent": "FlipPulseAllDayReporter/1.5"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def format_chat_report(state: dict, sample_count: int, anomalies: list[str], started_at: str) -> str:
    now_str = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    ver = state.get("appVersion", "?")
    stage = state.get("botStage", "?")
    scanning = bool(state.get("isScanning", False))
    ws_ok = bool(state.get("wsConnected", False))
    dead_cnt = int(state.get("deadCoinsCount", 0) or 0)

    shield = state.get("shield") or {}
    req_10s = shield.get("reqLast10s", 0)
    max_req = shield.get("maxReqPer10s", 18)
    daily_pnl = float(shield.get("dailyPnlPct", 0.0) or 0.0)
    kill_on = bool(shield.get("dailyKillTriggered", False))

    ai = state.get("aiMemory") or {}
    learned = int(ai.get("totalLearned", 0) or 0)
    wr = float(ai.get("winrate", 0.0) or 0.0)
    pf = float(ai.get("profitFactor", 0.0) or 0.0)

    real_stats = state.get("realStats") or {}
    real_total = int(real_stats.get("total", 0) or 0)
    real_usd = float(real_stats.get("totalUsd", 0.0) or 0.0)
    pnl_1d = float(real_stats.get("pnl1dUsd", 0.0) or 0.0)
    pnl_7d = float(real_stats.get("pnl7dUsd", 0.0) or 0.0)
    pnl_30d = float(real_stats.get("pnl30dUsd", 0.0) or 0.0)

    open_real = state.get("realOpenTrades") or []
    watches = state.get("watchingLimits") or []
    radar = state.get("radar") or []

    enters = [r for r in radar if not r.get("isDeadCoin") and r.get("signalStage") == "ENTER" and r.get("freshnessStatus") == "FRESH"]
    prepares = [r for r in radar if not r.get("isDeadCoin") and r.get("signalStage") == "PREPARE"]
    enters.sort(key=lambda x: x.get("aiScore", 0), reverse=True)
    prepares.sort(key=lambda x: x.get("aiScore", 0), reverse=True)

    lines = [
        f"📋 ЗВІТ FLIPPULSE AI ({now_str})",
        f"• Моніторинг з: {started_at} | Знімків за день: {sample_count}",
        f"• Версія: v{ver} | Сканер: {'АКТИВНИЙ' if scanning else 'ПАУЗА'} | WS: {'ONLINE' if ws_ok else 'OFFLINE'}",
        f"• Щит: {req_10s}/{max_req} req/10s | День: {daily_pnl:+.2f}% | Kill-Switch: {'ТАК' if kill_on else 'НІ'}",
        f"• Мертвих монет відсіяно: {dead_cnt} | Свіжих входів (ENTER): {len(enters)} | Підготовок: {len(prepares)}",
        f"• ШІ мозок: {learned} навч. | WR {wr:.1f}% | PF {pf:.2f}",
        f"• Реал статистика (SQLite): {real_total} закр. | 24г: {pnl_1d:+.2f}$ | 7д: {pnl_7d:+.2f}$ | 30д: {pnl_30d:+.2f}$ | Разом: {real_usd:+.2f}$",
        f"• Відкритих реал угод: {len(open_real)} | Ліміток під контролем: {len(watches)}",
    ]

    if enters:
        e_str = ", ".join(
            f"{x.get('symbol')} {x.get('direction')} @ {x.get('entryPrice')} (SL {x.get('stopLoss')}, TP2 {x.get('takeProfit2')}, AI {x.get('aiScore')}%)"
            for x in enters[:4]
        )
        lines.append(f"• Свіжі сигнали ENTER: {e_str}")
    elif prepares:
        p_str = ", ".join(
            f"{x.get('symbol')} ({x.get('prepareSide')}, до пулу {float(x.get('distanceToSweepPct', 0.0)):.2f}%, AI {x.get('aiScore')}%)"
            for x in prepares[:4]
        )
        lines.append(f"• Підготовка (чекаємо закол): {p_str}")
    else:
        lines.append("• Сигнали зараз: чистого ENTER/PREPARE немає — анти-Фомо утримує від зайвих входів")

    if open_real:
        pos_str = "; ".join(
            f"{t.get('symbol')} {t.get('direction')} ({float(t.get('rMultiple', 0.0)):+.2f}R, {t.get('adviceCode', 'HOLD')})"
            for t in open_real[:4]
        )
        lines.append(f"• Активні реал угоди: {pos_str}")

    if watches:
        w_str = "; ".join(
            f"{w.get('symbol')} @ {w.get('limitPrice')} [{w.get('verdict', 'WAIT')}]"
            for w in watches[:4]
        )
        lines.append(f"• Лімітки: {w_str}")

    if anomalies:
        lines.append(f"• Помічені збої/особливості ({len(anomalies)}): " + " | ".join(anomalies[-3:]))
    else:
        lines.append("• Помічені збої/особливості: 0 (стабільна робота)")

    lines.append(f"• Поточний крок бота: {stage}")
    return "\n".join(lines)


def inspect_snapshot_anomalies(state: dict, prev_state: dict | None) -> list[str]:
    found = []
    if not state.get("wsConnected", False):
        found.append("WS відключено")
    shield = state.get("shield") or {}
    if int(shield.get("reqLast10s", 0) or 0) > int(shield.get("maxReqPer10s", 18) or 18):
        found.append("Перевищено ліміт запитів Щита")
    for r in (state.get("radar") or []):
        if r.get("signalStage") == "ENTER" and r.get("isDeadCoin"):
            found.append(f"Сигнал ENTER на мертвій монеті {r.get('symbol')}")
        if r.get("signalStage") == "ENTER" and float(r.get("entryPrice", 0.0) or 0.0) <= 0.0:
            found.append(f"ENTER без ціни входу на {r.get('symbol')}")
    if prev_state is not None:
        prev_l = int((prev_state.get("aiMemory") or {}).get("totalLearned", 0) or 0)
        cur_l = int((state.get("aiMemory") or {}).get("totalLearned", 0) or 0)
        if cur_l < prev_l:
            found.append(f"Скидання лічильника навчань ШІ ({prev_l} -> {cur_l})")
    return found


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Незалежний спостерігач FlipPulse AI: моніторить роботу протягом дня та готує звіт для чату."
    )
    parser.add_argument("--url", default="http://127.0.0.1:8787", help="Адреса PC Bridge телефону")
    parser.add_argument("--poll-sec", type=int, default=30, help="Інтервал опитування в секундах")
    parser.add_argument("--report-every-min", type=float, default=60.0, help="Інтервал формування звіту в хвилинах")
    parser.add_argument("--log-file", default="flippulse_day_report.txt", help="Файл для збереження звітів")
    parser.add_argument("--clipboard", action="store_true", help="Автоматично копіювати кожен новий звіт у буфер обміну (Ctrl+V у чат)")
    parser.add_argument("--once", action="store_true", help="Зробити один звіт зараз і завершити")
    args = parser.parse_args()

    started_at = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    sample_count = 0
    all_anomalies: list[str] = []
    prev_state: dict | None = None
    last_report_ts = 0.0
    report_interval_sec = max(5.0, args.report_every_min * 60.0)

    print(f"Запущено незалежний аналізатор FlipPulse AI v1.5 -> {args.url}")
    print(f"Інтервал опитування: {args.poll_sec}с | Звіт кожні: {args.report_every_min} хв | Буфер обміну: {'ТАК' if args.clipboard else 'НІ'}\n")

    while True:
        try:
            state = fetch_state(args.url)
            sample_count += 1
            all_anomalies.extend(inspect_snapshot_anomalies(state, prev_state))
            prev_state = state

            now_ts = time.time()
            if args.once or (now_ts - last_report_ts >= report_interval_sec):
                last_report_ts = now_ts
                rep = format_chat_report(state, sample_count, all_anomalies, started_at)
                print("=" * 64)
                print(rep)
                print("=" * 64)
                sys.stdout.flush()
                try:
                    with open(args.log_file, "a", encoding="utf-8") as lf:
                        lf.write(rep + "\n" + ("=" * 64) + "\n")
                except OSError:
                    pass
                if args.clipboard:
                    copied = copy_to_clipboard(rep)
                    if copied:
                        print("[Звіт скопійовано в буфер обміну — натисни Ctrl+V у чаті]")
                if args.once:
                    return 0
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError) as exc:
            print(f"[{datetime.now().strftime('%H:%M:%S')}] Немає зв'язку з {args.url}: {exc}")
            sys.stdout.flush()
            if args.once:
                return 1

        time.sleep(max(3, args.poll_sec))


if __name__ == "__main__":
    raise SystemExit(main())
