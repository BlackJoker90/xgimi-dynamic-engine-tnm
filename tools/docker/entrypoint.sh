#!/bin/sh
set -u

THREADS="${DENG_THREADS:-3}"
TARGET_NITS="${DENG_TARGET_NITS:-160}"
IDLE_SLEEP="${DENG_IDLE_SLEEP:-120}"
DATA_DIR="/data"
ERR_QUEUE="$DATA_DIR/pending-errors.log"
NOTIFY_ENV="/config/notify.env"

mkdir -p "$DATA_DIR"

send_alert() {
  TITLE="$1"
  BODY="$2"
  TS="$(date '+%Y-%m-%d %H:%M:%S')"
  {
    echo "[$TS] $TITLE"
    echo "$BODY"
    echo "---"
  } >> "$ERR_QUEUE"

  if [ -f "$NOTIFY_ENV" ]; then
    # shellcheck disable=SC1090
    . "$NOTIFY_ENV"
    MSG="[$TITLE]
$BODY"
    if [ -n "${HERMES_WEBHOOK_URL:-}" ]; then
      curl -fsS -m 10 -X POST -H "Content-Type: application/json" \
        -d "$(python3 -c 'import json,sys; print(json.dumps({"text": sys.argv[1]}))' "$MSG")" \
        "$HERMES_WEBHOOK_URL" >/dev/null 2>&1 || true
    elif [ -n "${TELEGRAM_BOT_TOKEN:-}" ] && [ -n "${TELEGRAM_CHAT_ID:-}" ]; then
      curl -fsS -m 10 -X POST "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/sendMessage" \
        --data-urlencode "chat_id=${TELEGRAM_CHAT_ID}" \
        --data-urlencode "text=${MSG}" >/dev/null 2>&1 || true
    fi
  fi
}

echo "[xgimi-deng] Checking Intel QuickSync VAAPI (${DENG_VAAPI_DEVICE:-/dev/dri/renderD128})..."
vainfo --display drm --device "${DENG_VAAPI_DEVICE:-/dev/dri/renderD128}" 2>&1 | grep -E "Driver version|VAProfile(H264|HEVC)" | head -n 10 || true

echo "[xgimi-deng] Starting 24/7 LAN Lookahead Matcher on :8788..."
python3 /app/nas-matcher.py /media/Filme /media/Serien --host 0.0.0.0 --port 8788 --refresh-sec 60 &
MATCHER_PID=$!

trap 'kill "$MATCHER_PID" 2>/dev/null || true; exit 0' TERM INT

sleep 2
echo "[xgimi-deng] Starting 24/7 QuickSync .deng Scanner (threads=${THREADS}, target_nits=${TARGET_NITS})..."

while true; do
  # Auto-restart matcher if it ever exits
  if ! kill -0 "$MATCHER_PID" 2>/dev/null; then
    echo "[xgimi-deng] Restarting nas-matcher.py..."
    python3 /app/nas-matcher.py /media/Filme /media/Serien --host 0.0.0.0 --port 8788 --refresh-sec 60 &
    MATCHER_PID=$!
    sleep 1
  fi

  TMP_ERR="/tmp/deng-err.$$.txt"
  OUT_LOG="/tmp/deng-run.$$.log"
  RC_FILE="/tmp/deng-rc.$$.txt"
  rm -f "$TMP_ERR" "$OUT_LOG" "$RC_FILE"

  ( nice -n 10 python3 /app/scan-nas.py \
      /media/Filme /media/Serien \
      --newest-first \
      --max-files 25 \
      --workers 1 \
      --threads "$THREADS" \
      --fast-bin /usr/local/bin/deng-fast \
      --target-nits "$TARGET_NITS" \
      --notify-matcher http://127.0.0.1:8788 \
      --error-report "$TMP_ERR" 2>&1; echo $? > "$RC_FILE" ) | tee "$OUT_LOG"
  RC="$(cat "$RC_FILE" 2>/dev/null || echo 1)"

  if [ "$RC" -ne 0 ] || [ -s "$TMP_ERR" ]; then
    DETAIL="$(if [ -s "$TMP_ERR" ]; then head -n 20 "$TMP_ERR"; else tail -n 15 "$OUT_LOG"; fi)"
    send_alert "XGIMI .deng Docker-Scanner Fehler (exit=$RC)" "$DETAIL"
  fi

  if grep -q "All up to date" "$OUT_LOG" 2>/dev/null; then
    rm -f "$TMP_ERR" "$OUT_LOG" "$RC_FILE"
    sleep "$IDLE_SLEEP"
  else
    rm -f "$TMP_ERR" "$OUT_LOG" "$RC_FILE"
    sleep 5
  fi
done
