#!/usr/bin/env python3
"""
Telegram / Hermes notifier for XGIMI Dynamic Engine .deng scanner.

Zero external dependencies (Python 3 stdlib only). Reads credentials from a
key=value env file (e.g. /config/notify.env) WITHOUT executing it as shell code,
formats concise German status messages per movie/episode (OK or FAIL), and
never prints or logs secret values.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Callable


def parse_env_file(path: Path) -> dict[str, str]:
    """Safely parses KEY=VALUE lines from an env file without shell execution."""
    out: dict[str, str] = {}
    if not path.is_file():
        return out
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[7:].strip()
        if "=" not in line:
            continue
        k, v = line.split("=", 1)
        key = k.strip()
        val = v.strip()
        if not key:
            continue
        if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
            val = val[1:-1]
        out[key] = val
    return out


def redact_secrets(text: str, cfg: dict[str, str]) -> str:
    """Scrubs configured tokens/URLs before writing anything to logs or stderr."""
    clean = text
    for k in ("TELEGRAM_BOT_TOKEN", "HERMES_WEBHOOK_URL", "HERMES_WEBHOOK_TOKEN"):
        secret = cfg.get(k, "")
        if secret and len(secret) >= 6:
            clean = clean.replace(secret, "<redacted>")
    return re.sub(r"bot[0-9]{5,}:[A-Za-z0-9_-]{10,}", "bot<redacted>", clean)


def format_event(ev: dict[str, object]) -> str:
    """Formats a single scan event as a concise German Telegram message."""
    ok = bool(ev.get("ok"))
    cat = str(ev.get("category") or "Film").strip()
    if cat not in ("Film", "Serie"):
        cat = "Film"
    title = str(ev.get("display_title") or ev.get("title") or Path(str(ev.get("path") or "Unbekannt")).stem).strip()
    detail = str(ev.get("detail") or "").strip()

    if ok:
        parts: list[str] = []
        hdr = ev.get("hdr")
        if hdr is True:
            parts.append("HDR10→SDR")
        elif hdr is False:
            parts.append("SDR")
        hw = str(ev.get("hw") or "").strip()
        if hw:
            parts.append(hw)
        cov = ev.get("cover")
        if cov is True:
            parts.append("Cover")
        elif cov is False:
            parts.append("ohne Cover")
        dur = ev.get("elapsed_s")
        if isinstance(dur, (int, float)) and dur >= 0:
            parts.append(f"{dur:.0f} s")
        meta = ", ".join(parts)
        if meta:
            return f"✅ {cat} angelegt: {title} ({meta})"
        if detail:
            return f"✅ {cat} angelegt: {title} — {detail}"
        return f"✅ {cat} angelegt: {title}"

    short_err = re.sub(r"\s+", " ", detail)[:220] if detail else "Unbekannter Fehler"
    return f"❌ Fehler ({cat}): {title} — {short_err}"


def should_notify_event(ev: dict[str, object], mode: str, ready_flag: Path | None) -> bool:
    """Decides whether a single event should be sent based on notify mode and initial-build flag."""
    ok = bool(ev.get("ok"))
    m = (mode or "after-initial").strip().lower()
    if m == "off":
        return False
    if m == "errors-only":
        return not ok
    if m == "always":
        return True
    # Default: "after-initial" -> errors only during initial DB build; OK + FAIL once ready_flag exists
    if not ok:
        return True
    return bool(ready_flag is not None and ready_flag.is_file())


def build_delivery_request(
    msg: str,
    cfg: dict[str, str],
    telegram_api_base: str = "https://api.telegram.org",
) -> tuple[str, urllib.request.Request] | None:
    """Builds the HTTP request for either Hermes Webhook or Telegram Bot API."""
    webhook = cfg.get("HERMES_WEBHOOK_URL", "").strip()
    if webhook:
        headers = {"Content-Type": "application/json"}
        bearer = cfg.get("HERMES_WEBHOOK_TOKEN", "").strip()
        if bearer:
            headers["Authorization"] = f"Bearer {bearer}"
        payload = json.dumps({"text": msg}, ensure_ascii=False).encode("utf-8")
        return "webhook", urllib.request.Request(webhook, data=payload, headers=headers, method="POST")

    token = cfg.get("TELEGRAM_BOT_TOKEN", "").strip()
    chat_id = cfg.get("TELEGRAM_CHAT_ID", "").strip()
    if token and chat_id:
        form: dict[str, str] = {"chat_id": chat_id, "text": msg}
        thread_id = cfg.get("TELEGRAM_THREAD_ID", "").strip()
        if thread_id:
            form["message_thread_id"] = thread_id
        data = urllib.parse.urlencode(form).encode("utf-8")
        url = f"{telegram_api_base.rstrip('/')}/bot{token}/sendMessage"
        return "telegram", urllib.request.Request(
            url,
            data=data,
            headers={"Content-Type": "application/x-www-form-urlencoded"},
            method="POST",
        )
    return None


def send_message(
    msg: str,
    cfg: dict[str, str],
    *,
    timeout: float = 10.0,
    mock_out: Path | None = None,
    opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
    telegram_api_base: str = "https://api.telegram.org",
) -> tuple[bool, str]:
    """Delivers one notification via mock sink (for offline tests) or configured HTTP transport."""
    if mock_out is not None:
        mock_out.parent.mkdir(parents=True, exist_ok=True)
        entry = {"ts": int(time.time()), "text": msg}
        with mock_out.open("a", encoding="utf-8") as fh:
            fh.write(json.dumps(entry, ensure_ascii=False) + "\n")
        return True, "mock"

    built = build_delivery_request(msg, cfg, telegram_api_base=telegram_api_base)
    if built is None:
        return False, "not configured (set TELEGRAM_BOT_TOKEN + TELEGRAM_CHAT_ID or HERMES_WEBHOOK_URL)"

    kind, req = built
    try:
        if opener is not None:
            status, body = opener(req, timeout)
        else:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                status = resp.status
                body = resp.read(512)
        if 200 <= status < 300:
            return True, kind
        return False, redact_secrets(f"{kind} HTTP {status}: {body.decode('utf-8', 'replace')[:160]}", cfg)
    except Exception as e:
        return False, redact_secrets(f"{kind} error: {e}", cfg)


def append_queue(queue_file: Path | None, msg: str, reason: str) -> None:
    if queue_file is None:
        return
    queue_file.parent.mkdir(parents=True, exist_ok=True)
    ts = time.strftime("%Y-%m-%d %H:%M:%S")
    with queue_file.open("a", encoding="utf-8") as fh:
        fh.write(f"[{ts}] ({reason})\n{msg}\n---\n")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Send concise Hermes/Telegram alerts for XGIMI .deng scan events.")
    ap.add_argument("--env-file", default=os.environ.get("DENG_NOTIFY_ENV", "/config/notify.env"))
    ap.add_argument("--mode", default=os.environ.get("DENG_NOTIFY_MODE", "after-initial"),
                    choices=["after-initial", "always", "errors-only", "off"])
    ap.add_argument("--ready-flag", default=os.environ.get("DENG_READY_FLAG", "/data/initial-build-complete"))
    ap.add_argument("--queue-file", help="Optional fallback log file if delivery fails or is unconfigured")
    ap.add_argument("--mock-out", help="Offline test mode: append delivered messages as JSONL instead of HTTP")
    ap.add_argument("--events", help="Path to JSONL event file from scan-nas.py --event-log")
    ap.add_argument("--stdin", action="store_true", help="Read JSONL scan events from stdin")
    ap.add_argument("--message", help="Send a single plain text message (bypasses event mode filter)")
    ap.add_argument("--test", action="store_true", help="Send a test confirmation message")
    args = ap.parse_args(argv)

    cfg = parse_env_file(Path(args.env_file)) if args.env_file else {}
    # Allow explicit process env overrides if present
    for k in ("HERMES_WEBHOOK_URL", "HERMES_WEBHOOK_TOKEN", "TELEGRAM_BOT_TOKEN", "TELEGRAM_CHAT_ID", "TELEGRAM_THREAD_ID"):
        if k not in cfg and os.environ.get(k):
            cfg[k] = os.environ[k]

    mock_out = Path(args.mock_out) if args.mock_out else (
        Path(os.environ["DENG_NOTIFY_MOCK_OUT"]) if os.environ.get("DENG_NOTIFY_MOCK_OUT") else None
    )
    queue_file = Path(args.queue_file) if args.queue_file else None
    ready_flag = Path(args.ready_flag) if args.ready_flag else None

    if args.test:
        ok, info = send_message(
            "✅ XGIMI Dynamic Engine: Hermes-Telegram-Benachrichtigung ist aktiv.",
            cfg,
            mock_out=mock_out,
        )
        if ok:
            print(f"Test notification sent ({info}).")
            return 0
        print(f"Test notification failed: {info}", file=sys.stderr)
        return 1

    if args.message:
        ok, info = send_message(args.message, cfg, mock_out=mock_out)
        if not ok:
            append_queue(queue_file, args.message, info)
            print(f"[deng-notify] Warning: {info}", file=sys.stderr)
            return 1
        return 0

    raw_lines: list[str] = []
    if args.events:
        p = Path(args.events)
        if p.is_file():
            raw_lines.extend(p.read_text(encoding="utf-8", errors="replace").splitlines())
    if args.stdin:
        raw_lines.extend(sys.stdin.read().splitlines())

    had_error = False
    for raw in raw_lines:
        s = raw.strip()
        if not s:
            continue
        try:
            ev = json.loads(s)
        except json.JSONDecodeError:
            continue
        if not isinstance(ev, dict):
            continue
        if not should_notify_event(ev, args.mode, ready_flag):
            continue
        msg = format_event(ev)
        ok, info = send_message(msg, cfg, mock_out=mock_out)
        if not ok:
            had_error = True
            append_queue(queue_file, msg, info)
            print(f"[deng-notify] Warning: {info}", file=sys.stderr)
    return 1 if had_error else 0


if __name__ == "__main__":
    raise SystemExit(main())
