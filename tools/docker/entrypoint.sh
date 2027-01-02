#!/bin/sh
set -u

APP_DIR="${DENG_APP_DIR:-/app}"
THREADS="${DENG_THREADS:-2}"
TARGET_NITS="${DENG_TARGET_NITS:-160}"
IDLE_SLEEP="${DENG_IDLE_SLEEP:-120}"
DATA_DIR="${DENG_DATA_DIR:-/data}"
ERR_QUEUE="$DATA_DIR/pending-errors.log"
FAILED_DB="$DATA_DIR/failed-files.json"
READY_FLAG="${DENG_READY_FLAG:-$DATA_DIR/initial-build-complete}"
NOTIFY_ENV="${DENG_NOTIFY_ENV:-/config/notify.env}"
NOTIFY_MODE="${DENG_NOTIFY_MODE:-after-initial}"
FILME_DIR="${DENG_FILME_DIR:-/media/Filme}"
SERIEN_DIR="${DENG_SERIEN_DIR:-/media/Serien}"
FAST_BIN="${DENG_FAST_BIN:-/usr/local/bin/deng-fast}"

mkdir -p "$DATA_DIR"

if [ "${1:-}" = "--test-notify" ]; then
  exec python3 "$APP_DIR/deng-notify.py" --env-file "$NOTIFY_ENV" --test
fi

echo "[xgimi-deng] Checking Intel QuickSync VAAPI (${DENG_VAAPI_DEVICE:-/dev/dri/renderD128})..."
vainfo --display drm --device "${DENG_VAAPI_DEVICE:-/dev/dri/renderD128}" 2>&1 | grep -E "Driver version|VAProfile(H264|HEVC)" | head -n 10 || true

echo "[xgimi-deng] Starting 24/7 LAN Lookahead Matcher on :8788..."
python3 "$APP_DIR/nas-matcher.py" "$FILME_DIR" "$SERIEN_DIR" --host 0.0.0.0 --port 8788 --refresh-sec 60 &
MATCHER_PID=$!

trap 'kill "$MATCHER_PID" 2>/dev/null || true; exit 0' TERM INT

sleep 2
echo "[xgimi-deng] Starting 24/7 QuickSync .deng Scanner (Filme first, then Serien; threads=${THREADS}, target_nits=${TARGET_NITS}, notify=${NOTIFY_MODE})..."

run_scan() {
  SCAN_DIR="$1"
  TMP_ERR="/tmp/deng-err.$$.txt"
  EVT_LOG="/tmp/deng-evt.$$.jsonl"
  OUT_LOG="/tmp/deng-run.$$.log"
  RC_FILE="/tmp/deng-rc.$$.txt"
  rm -f "$TMP_ERR" "$EVT_LOG" "$OUT_LOG" "$RC_FILE"

  NOTIFY_CMD="python3 $APP_DIR/deng-notify.py --stdin --env-file $NOTIFY_ENV --mode $NOTIFY_MODE --ready-flag $READY_FLAG --queue-file $ERR_QUEUE"

  ( nice -n 10 python3 "$APP_DIR/scan-nas.py" \
      "$SCAN_DIR" \
      --newest-first \
      --max-files 25 \
      --workers 1 \
      --threads "$THREADS" \
      --fast-bin "$FAST_BIN" \
      --target-nits "$TARGET_NITS" \
      --notify-matcher http://127.0.0.1:8788 \
      --skip-failed "$FAILED_DB" \
      --error-report "$TMP_ERR" \
      --event-log "$EVT_LOG" \
      --on-event-cmd "$NOTIFY_CMD" 2>&1; echo $? > "$RC_FILE" ) | tee "$OUT_LOG"
  RC="$(cat "$RC_FILE" 2>/dev/null || echo 1)"

  # Report fatal scanner-level errors (e.g. missing mount) that produced no per-file event
  if [ "$RC" -ne 0 ] && [ ! -s "$EVT_LOG" ]; then
    DETAIL="$(if [ -s "$TMP_ERR" ]; then head -n 20 "$TMP_ERR"; else tail -n 15 "$OUT_LOG"; fi)"
    python3 "$APP_DIR/deng-notify.py" \
      --env-file "$NOTIFY_ENV" \
      --queue-file "$ERR_QUEUE" \
      --message "❌ XGIMI .deng Scanner Fehler ($SCAN_DIR, exit=$RC): $DETAIL" || true
    rm -f "$TMP_ERR" "$EVT_LOG" "$OUT_LOG" "$RC_FILE"
    sleep "$IDLE_SLEEP"
    return 1
  fi

  UP_TO_DATE=0
  if grep -q "All up to date" "$OUT_LOG" 2>/dev/null; then
    UP_TO_DATE=1
  fi
  rm -f "$TMP_ERR" "$EVT_LOG" "$OUT_LOG" "$RC_FILE"
  return $UP_TO_DATE
}

while true; do
  if ! kill -0 "$MATCHER_PID" 2>/dev/null; then
    echo "[xgimi-deng] Restarting nas-matcher.py..."
    python3 "$APP_DIR/nas-matcher.py" "$FILME_DIR" "$SERIEN_DIR" --host 0.0.0.0 --port 8788 --refresh-sec 60 &
    MATCHER_PID=$!
    sleep 1
  fi

  # 1) Prioritize Filme until up to date (known unchanged broken files are skipped via --skip-failed)
  if run_scan "$FILME_DIR"; then
    sleep 3
    continue
  fi

  # 2) Keep Serien up to date as well
  if run_scan "$SERIEN_DIR"; then
    sleep 3
    continue
  fi

  # Both Filme and Serien are completely up to date!
  if [ ! -f "$READY_FLAG" ]; then
    date '+%Y-%m-%d %H:%M:%S' > "$READY_FLAG"
    HEALTH="$(curl -fsS -m 5 http://127.0.0.1:8788/health 2>/dev/null || echo '')"
    python3 "$APP_DIR/deng-notify.py" \
      --env-file "$NOTIFY_ENV" \
      --queue-file "$ERR_QUEUE" \
      --message "✅ XGIMI Dynamic Engine: Erstaufbau abgeschlossen (Filme & Serien komplett). Ab sofort melde ich jede neue Datei einzeln (Erfolg oder Fehler). ${HEALTH}" || true
  fi

  sleep "$IDLE_SLEEP"
done
