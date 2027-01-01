#!/usr/bin/env python3
"""
24/7 LAN Lookahead Matcher Server for XGIMI Dynamic Engine (v2.0.0-beta.19+).

Runs directly on your Synology NAS (or Mac) with ZERO external Python dependencies.
Indexes all .deng (v1 & v2 with embedded Cover Art) maps in the given media folders
into a fast multi-band inverted hash table so the projector can match ANY of 3,700+
movies & episodes in milliseconds — without uploading gigabytes to the projector!

Endpoints:
  GET  /health     -> {"ok": true, "films": N, "buckets": M}
  POST /api/match  -> JSON {"hashes": ["0123...", ...], "dark": [0/1, ...]}
                      Returns 200 + raw .deng bytes (X-Match-Pos, X-Film-Name) or 204
  POST /api/reload -> Triggers immediate incremental scan for newly created .deng files
"""

from __future__ import annotations

import argparse
import array
import json
import os
import struct
import threading
import time
from collections import defaultdict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MAGIC_V1 = b"DENG1\x00"
MAGIC_V2 = b"DENG2\x00"
MATCH_WINDOW = 20
MIN_LIT = 12
LOCK_MAX_BIT_ERR = 0.22
LOCK_MIN_MARGIN = 0.08
INDEX_STRIDE = 2  # index every 2nd bucket (0.5 s) -> cuts RAM in half while keeping >99.9% hit rate

_POP8 = tuple(bin(i).count("1") for i in range(256))
if hasattr(int, "bit_count"):
    def popcount64(x: int) -> int:
        return x.bit_count()
else:
    def popcount64(x: int) -> int:
        return (
            _POP8[x & 255] + _POP8[(x >> 8) & 255] + _POP8[(x >> 16) & 255] + _POP8[(x >> 24) & 255]
            + _POP8[(x >> 32) & 255] + _POP8[(x >> 40) & 255] + _POP8[(x >> 48) & 255] + _POP8[(x >> 56) & 255]
        )


class IndexedFilm:
    __slots__ = ("film_id", "path", "mtime", "name", "bucket_ms", "hashes", "count")

    def __init__(self, film_id: int, path: Path, mtime: float, name: str, bucket_ms: int, hashes: array.array):
        self.film_id = film_id
        self.path = path
        self.mtime = mtime
        self.name = name
        self.bucket_ms = bucket_ms
        self.hashes = hashes
        self.count = len(hashes)


def load_deng_hashes(path: Path) -> tuple[str, int, array.array] | None:
    try:
        data = path.read_bytes()
    except OSError:
        return None
    if len(data) < 14:
        return None
    magic = data[:6]
    if magic not in (MAGIC_V1, MAGIC_V2):
        return None
    title_len = struct.unpack_from(">H", data, 6)[0]
    off = 8
    if off + title_len + 6 > len(data):
        return None
    title = data[off : off + title_len].decode("utf-8", errors="replace").strip() or path.stem
    off += title_len
    bucket_ms, count = struct.unpack_from(">HI", data, off)
    off += 6
    if magic == MAGIC_V2:
        if off + 4 > len(data):
            return None
        cover_len = struct.unpack_from(">I", data, off)[0]
        off += 4 + cover_len
    if off + count * 10 != len(data) or count < MATCH_WINDOW:
        return None
    hashes = array.array("Q", [0]) * count
    for i in range(count):
        hashes[i] = struct.unpack_from(">Q", data, off + i * 10)[0]
    return title, bucket_ms, hashes


class LibraryIndex:
    def __init__(self, roots: list[Path]):
        self.roots = roots
        self.lock = threading.RLock()
        self.films: dict[int, IndexedFilm] = {}
        self.by_path: dict[Path, int] = {}
        self.next_id = 1
        # 4 multi-index 16-bit sub-band tables: band -> key16 -> list of packed (film_id << 20) | pos
        self.bands: list[dict[int, list[int]]] = [defaultdict(list) for _ in range(4)]
        self.total_buckets = 0

    def refresh(self) -> tuple[int, int]:
        found: dict[Path, float] = {}
        for root in self.roots:
            if not root.exists():
                continue
            for dp, dns, fns in os.walk(root):
                dns[:] = [d for d in dns if not d.startswith(".") and not d.startswith("#") and d != "@eaDir"]
                for fn in fns:
                    if fn.endswith(".deng") and not fn.startswith("."):
                        p = Path(dp) / fn
                        try:
                            found[p] = p.stat().st_mtime
                        except OSError:
                            pass

        added = 0
        removed = 0
        with self.lock:
            # Remove deleted files
            gone = [p for p in list(self.by_path.keys()) if p not in found]
            if gone:
                for p in gone:
                    fid = self.by_path.pop(p)
                    self.films.pop(fid, None)
                    removed += 1
                self._rebuild_bands()

            # Load new or updated files
            for p, mtime in found.items():
                existing_id = self.by_path.get(p)
                if existing_id is not None and self.films[existing_id].mtime == mtime:
                    continue
                parsed = load_deng_hashes(p)
                if parsed is None:
                    continue
                title, bms, hashes = parsed
                if existing_id is not None:
                    self.films.pop(existing_id, None)
                    self._rebuild_bands()
                fid = self.next_id
                self.next_id += 1
                film = IndexedFilm(fid, p, mtime, title, bms, hashes)
                self.films[fid] = film
                self.by_path[p] = fid
                self._index_film(film)
                added += 1

            self.total_buckets = sum(f.count for f in self.films.values())
        return added, removed

    def _rebuild_bands(self) -> None:
        self.bands = [defaultdict(list) for _ in range(4)]
        for film in self.films.values():
            self._index_film(film)

    def _index_film(self, film: IndexedFilm) -> None:
        fid_shift = film.film_id << 20
        hs = film.hashes
        b0, b1, b2, b3 = self.bands
        for pos in range(0, film.count, INDEX_STRIDE):
            h = hs[pos]
            if h == 0:
                continue
            entry = fid_shift | pos
            b0[h & 0xFFFF].append(entry)
            b1[(h >> 16) & 0xFFFF].append(entry)
            b2[(h >> 32) & 0xFFFF].append(entry)
            b3[(h >> 48) & 0xFFFF].append(entry)

    def match(self, q_hashes: list[int], q_dark: list[bool]) -> tuple[IndexedFilm, int] | None:
        lit = [j for j in range(min(len(q_hashes), MATCH_WINDOW)) if not q_dark[j]]
        if len(lit) < MIN_LIT:
            return None, None

        with self.lock:
            if not self.films:
                return None, None

            # Stage 1: Multi-band voting for candidate (film_id, aligned_start_pos)
            votes: dict[int, int] = defaultdict(int)
            b0, b1, b2, b3 = self.bands
            for j in lit:
                h = q_hashes[j]
                if h == 0:
                    continue
                for table, key in (
                    (b0, h & 0xFFFF),
                    (b1, (h >> 16) & 0xFFFF),
                    (b2, (h >> 32) & 0xFFFF),
                    (b3, (h >> 48) & 0xFFFF),
                ):
                    postings = table.get(key)
                    if not postings or len(postings) > 8000:
                        continue
                    for entry in postings:
                        fid = entry >> 20
                        pos = entry & 0xFFFFF
                        start = pos - j
                        if start >= 0:
                            # Bucket start positions into 2-bucket bins to absorb 1-bucket jitter
                            cand_key = (fid << 20) | (start & ~1)
                            votes[cand_key] += 1

            # Take top 64 voted candidates (or fall back to full scan if small library <= 30 films)
            candidates: list[tuple[IndexedFilm, int]] = []
            if len(self.films) <= 30:
                for film in self.films.values():
                    for p in range(0, film.count - MATCH_WINDOW + 1):
                        candidates.append((film, p))
            else:
                top = sorted(votes.items(), key=lambda kv: kv[1], reverse=True)[:64]
                seen_pos: set[int] = set()
                for cand_key, _ in top:
                    fid = cand_key >> 20
                    base_p = cand_key & 0xFFFFF
                    film = self.films.get(fid)
                    if film is None:
                        continue
                    for delta in (-1, 0, 1, 2):
                        p = base_p + delta
                        if 0 <= p <= film.count - MATCH_WINDOW:
                            sk = (fid << 20) | p
                            if sk not in seen_pos:
                                seen_pos.add(sk)
                                candidates.append((film, p))

            if not candidates:
                return None, None

            # Stage 2: Exact Hamming verification + decisive margin check
            best_film: IndexedFilm | None = None
            best_pos = -1
            best_dist = 1 << 30
            second_dist = 1 << 30

            for film, pos in candidates:
                hs = film.hashes
                d = 0
                for j in lit:
                    d += popcount64(hs[pos + j] ^ q_hashes[j])
                    if d >= second_dist:
                        break
                if d < best_dist:
                    if film is not best_film or abs(pos - best_pos) > 8:
                        second_dist = best_dist
                    best_dist = d
                    best_film = film
                    best_pos = pos
                elif d < second_dist and (film is not best_film or abs(pos - best_pos) > 8):
                    second_dist = d

            if best_film is None:
                return None, None
            denom = len(lit) * 64.0
            bit_err = best_dist / denom
            margin = 1.0 if second_dist >= (1 << 29) else (second_dist - best_dist) / denom
            diag = (best_film.name, best_pos, bit_err, margin, len(lit))
            if bit_err < LOCK_MAX_BIT_ERR and margin > LOCK_MIN_MARGIN:
                return (best_film, best_pos), diag
            return None, diag


def make_handler(index: LibraryIndex):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def do_GET(self):
            if self.path == "/health":
                with index.lock:
                    payload = json.dumps({
                        "ok": True,
                        "films": len(index.films),
                        "buckets": index.total_buckets,
                    }).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)
                return
            self.send_response(404)
            self.end_headers()

        def do_POST(self):
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(min(length, 65536)) if length > 0 else b""
            if self.path == "/api/reload":
                added, removed = index.refresh()
                payload = json.dumps({"ok": True, "added": added, "removed": removed, "films": len(index.films)}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)
                return

            if self.path == "/api/match":
                try:
                    req = json.loads(body.decode("utf-8"))
                    q_hashes = [int(x, 16) for x in req["hashes"]]
                    q_dark = [bool(x) for x in req["dark"]]
                except Exception:
                    self.send_response(400)
                    self.end_headers()
                    return

                res, diag = index.match(q_hashes, q_dark)
                client_ip = self.client_address[0] if self.client_address else "?"
                if res is None:
                    if diag is not None:
                        print(f"[nas-matcher] MISS {client_ip}: best={diag[0]!r} pos={diag[1]} err={diag[2]:.3f} margin={diag[3]:.3f} lit={diag[4]}", flush=True)
                    else:
                        print(f"[nas-matcher] MISS {client_ip}: no candidates (films={len(index.films)})", flush=True)
                    self.send_response(204)
                    self.end_headers()
                    return

                film, pos = res
                print(f"[nas-matcher] MATCH {client_ip}: {film.name!r} pos={pos} err={diag[2]:.3f} margin={diag[3]:.3f} lit={diag[4]}", flush=True)
                try:
                    raw = film.path.read_bytes()
                except OSError:
                    self.send_response(204)
                    self.end_headers()
                    return

                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Content-Length", str(len(raw)))
                self.send_header("X-Match-Pos", str(pos))
                self.send_header("X-Film-Name", film.name.encode("latin-1", "replace").decode("latin-1"))
                self.end_headers()
                self.wfile.write(raw)
                return

            self.send_response(404)
            self.end_headers()

    return Handler


def main() -> int:
    ap = argparse.ArgumentParser(description="24/7 LAN Lookahead Matcher Server for XGIMI Dynamic Engine.")
    ap.add_argument("roots", nargs="+", help="Folders to index for .deng files")
    ap.add_argument("--host", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    ap.add_argument("--port", type=int, default=8788, help="HTTP port (default: 8788)")
    ap.add_argument("--refresh-sec", type=int, default=60, help="Periodic refresh interval in seconds (default: 60)")
    args = ap.parse_args()

    index = LibraryIndex([Path(r) for r in args.roots])
    added, _ = index.refresh()
    print(f"[nas-matcher] Indexed {len(index.films)} films ({index.total_buckets} buckets) on startup (+{added})", flush=True)

    def bg_refresh():
        while True:
            time.sleep(max(15, args.refresh_sec))
            try:
                a, r = index.refresh()
                if a or r:
                    print(f"[nas-matcher] Refreshed: +{a}/-{r} -> {len(index.films)} films", flush=True)
            except Exception as e:
                print(f"[nas-matcher] Refresh error: {e}", flush=True)

    t = threading.Thread(target=bg_refresh, daemon=True)
    t.start()

    srv = ThreadingHTTPServer((args.host, args.port), make_handler(index))
    print(f"[nas-matcher] Listening on http://{args.host}:{args.port}", flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
