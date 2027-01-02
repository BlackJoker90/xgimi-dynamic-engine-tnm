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
import base64
import concurrent.futures
import gzip
import hashlib
import json
import os
import re
import struct
import subprocess
import threading
import time
import urllib.parse
import urllib.request
from collections import OrderedDict, defaultdict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from operator import itemgetter
from pathlib import Path
from typing import Callable

MAGIC_V1 = b"DENG1\x00"
MAGIC_V2 = b"DENG2\x00"
MATCH_WINDOW = 20
MIN_LIT = 12
LOCK_MAX_BIT_ERR = 0.20
LOCK_MAX_BIT_ERR_LARGE = 0.18   # stricter threshold once library has > 30 films
LOCK_MAX_HALF_BIT_ERR = 0.21    # both halves of the 5 s window must agree
LOCK_MIN_MARGIN = 0.08
MIN_WINDOW_SPAN_BITS = 10       # reject static menus / still frames / frozen title cards (< 10 bits variation over 5 s)
INDEX_STRIDE = 2  # index every 2nd bucket (0.5 s) -> cuts RAM in half while keeping >99.9% hit rate
MAX_COVER_BYTES = 200 * 1024
MAX_COVER_CACHE_BYTES = 48 * 1024 * 1024  # bounded RAM cache for deduplicated cover JPEGs (~1,000+ unique posters)
MAX_UPLOAD_BYTES = 8 * 1024 * 1024
VIDEO_EXTS = {".mkv", ".mp4", ".m4v", ".mov", ".ts", ".m2ts"}
_BUCKET_HASH_ITER = struct.Struct(">Q2x").iter_unpack
_GET0 = itemgetter(0)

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


def _window_span_bits(hashes: list[int] | array.array, idxs: list[int], offset: int = 0) -> int:
    """Maximum pairwise Hamming distance across sampled lit frames in a 5 s window."""
    if len(idxs) < 2:
        return 0
    best = 0
    # Compare every pair among lit buckets (<= 20 buckets -> <= 190 XORs, < 0.05 ms)
    n = len(idxs)
    for a in range(n):
        ha = hashes[offset + idxs[a]]
        for b in range(a + 1, n):
            d = popcount64(ha ^ hashes[offset + idxs[b]])
            if d > best:
                best = d
    return best


class IndexedFilm:
    __slots__ = (
        "film_id", "path", "mtime", "mtime_ms", "added_ms", "name", "bucket_ms",
        "hashes", "count", "is_sparse", "cover_len", "cover_digest", "meta",
    )

    def __init__(
        self,
        film_id: int,
        path: Path,
        mtime: float,
        name: str,
        bucket_ms: int,
        hashes: array.array,
        cover_len: int = 0,
        cover_digest: bytes = b"",
        added_ms: int | None = None,
    ):
        self.film_id = film_id
        self.path = path
        self.mtime = mtime
        self.mtime_ms = int(mtime * 1000)
        self.added_ms = int(added_ms) if added_ms is not None else self.mtime_ms
        self.name = name
        self.bucket_ms = bucket_ms
        self.hashes = hashes
        self.count = len(hashes)
        self.cover_len = cover_len
        self.cover_digest = cover_digest
        # Detect keyframe/sparse-sampled .deng maps (~1 Hz) vs dense 4 Hz maps without changing file format
        sample_n = min(self.count, 400)
        changes = sum(1 for i in range(1, sample_n) if hashes[i] != hashes[i - 1])
        self.is_sparse = (sample_n >= 40 and changes < sample_n * 0.45)
        self.meta: dict[str, object] = {}


def load_deng_hashes(path: Path) -> tuple[str, int, array.array, int, bytes] | None:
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
    cover_len = 0
    cover_bytes = b""
    if magic == MAGIC_V2:
        if off + 4 > len(data):
            return None
        cover_len = struct.unpack_from(">I", data, off)[0]
        if cover_len > MAX_COVER_BYTES:
            return None
        cov_start = off + 4
        off = cov_start + cover_len
        if off > len(data):
            return None
        if cover_len > 0:
            cover_bytes = data[cov_start:off]
    if off + count * 10 != len(data) or count < MATCH_WINDOW:
        return None
    mv = memoryview(data)[off:]
    hashes = array.array("Q", map(_GET0, _BUCKET_HASH_ITER(mv)))
    return title, bucket_ms, hashes, cover_len, cover_bytes


def read_deng_cover(path: Path) -> bytes:
    """Extracts embedded JPEG cover bytes from a DENG2 file (reads only the header, not the hash table)."""
    try:
        with path.open("rb") as fh:
            head = fh.read(8)
            if len(head) < 8 or head[:6] != MAGIC_V2:
                return b""
            title_len = struct.unpack_from(">H", head, 6)[0]
            fh.seek(title_len + 6, os.SEEK_CUR)
            clen_raw = fh.read(4)
            if len(clen_raw) < 4:
                return b""
            cov_len = struct.unpack_from(">I", clen_raw, 0)[0]
            if cov_len <= 0 or cov_len > MAX_COVER_BYTES:
                return b""
            cov = fh.read(cov_len)
            return cov if len(cov) == cov_len else b""
    except OSError:
        return b""


def rewrite_deng_cover(deng_path: Path, cover_jpeg: bytes) -> bool:
    """Atomically replaces only the embedded cover art in a DENG1/DENG2 file, keeping all buckets byte-identical."""
    if not cover_jpeg or not deng_path.is_file():
        return False
    data = deng_path.read_bytes()
    if len(data) < 14:
        return False
    magic = data[:6]
    if magic not in (MAGIC_V1, MAGIC_V2):
        return False
    title_len = struct.unpack_from(">H", data, 6)[0]
    off = 8
    if off + title_len + 6 > len(data):
        return False
    title_bytes = data[off : off + title_len]
    off += title_len
    bucket_ms, count = struct.unpack_from(">HI", data, off)
    off += 6
    if magic == MAGIC_V2:
        if off + 4 > len(data):
            return False
        old_cov_len = struct.unpack_from(">I", data, off)[0]
        off += 4 + old_cov_len
    body = data[off:]
    if len(body) != count * 10:
        return False
    new_header = (
        MAGIC_V2
        + struct.pack(">H", len(title_bytes))
        + title_bytes
        + struct.pack(">HII", bucket_ms, count, len(cover_jpeg))
        + cover_jpeg
    )
    tmp = deng_path.with_name(f"{deng_path.stem}.{os.getpid()}.cov.tmp")
    try:
        tmp.write_bytes(new_header + body)
        os.replace(tmp, deng_path)
        return True
    finally:
        try:
            if tmp.exists():
                tmp.unlink()
        except OSError:
            pass


def parse_env_file(path: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    if not path.is_file():
        return out
    try:
        for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            if line.startswith("export "):
                line = line[7:].strip()
            if "=" not in line:
                continue
            k, v = line.split("=", 1)
            key, val = k.strip(), v.strip()
            if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
                val = val[1:-1]
            if key:
                out[key] = val
    except OSError:
        return {}
    return out


def load_tmdb_creds(env_file: str | None = None) -> tuple[str, str]:
    rt = os.environ.get("TMDB_READ_TOKEN", "").strip()
    ak = os.environ.get("TMDB_API_KEY", "").strip()
    if rt or ak:
        return rt, ak
    cands: list[Path] = []
    if env_file:
        cands.append(Path(env_file))
    if os.environ.get("DENG_NOTIFY_ENV"):
        cands.append(Path(os.environ["DENG_NOTIFY_ENV"]))
    cands.extend([Path("/config/notify.env"), Path.home() / ".config" / "deng-scanner" / "notify.env"])
    for p in cands:
        cfg = parse_env_file(p)
        rt = cfg.get("TMDB_READ_TOKEN", "").strip()
        ak = cfg.get("TMDB_API_KEY", "").strip()
        if rt or ak:
            return rt, ak
    return "", ""


def _clean_title_for_tmdb(raw: str) -> tuple[str, int | None]:
    text = raw.strip()
    year: int | None = None
    m_p = re.search(r"\(((?:19|20)\d{2})\)", text)
    if m_p:
        year = int(m_p.group(1))
        text = text[: m_p.start()] + " " + text[m_p.end() :]
    else:
        m_y = re.search(r"(?:^|[\s._-])((?:19|20)\d{2})(?:[\s._-]|$)", text)
        if m_y:
            year = int(m_y.group(1))
            text = text[: m_y.start()]
    text = re.split(
        r"(?i)(?:^|[\s._-])(?:S\d{1,2}E\d{1,2}|2160p|1080p|720p|4K|UHD|REMUX|BLURAY|BDRIP|WEB[-._ ]?DL|WEBRIP|HDR10\+?|HDR|DV|DOLBY|GERMAN|ENGLISH|DL|MULTI|X265|X264|H\.?265|H\.?264|HEVC|AVC|ATMOS|DTS|TRUEHD|EAC3|AC3)\b",
        text,
        maxsplit=1,
    )[0]
    text = re.sub(r"[._]+", " ", text)
    text = re.sub(r"\s*[-–—]+\s*$", "", text)
    return re.sub(r"\s+", " ", text).strip(" -_"), year


def film_metadata(film: IndexedFilm) -> dict[str, object]:
    norm = str(film.path).replace("\\", "/")
    low = norm.lower()
    is_tv = any(s in low for s in ("/serien/", "/series/", "/tv/"))
    parent = film.path.parent
    show = ""
    season: int | None = None
    if is_tv:
        m_dir = re.match(r"^(?:staffel|season)\s*0*(\d+)", parent.name, re.IGNORECASE)
        if m_dir:
            season = int(m_dir.group(1))
            show = parent.parent.name
        else:
            show = parent.name
            m_ep = re.search(r"S0*(\d{1,2})E\d{1,2}", film.path.stem, re.IGNORECASE)
            if m_ep:
                season = int(m_ep.group(1))
    display = film.name
    if is_tv and show:
        ns = re.sub(r"[^a-z0-9]+", "", show.lower())
        nt = re.sub(r"[^a-z0-9]+", "", display.lower())
        if ns and not nt.startswith(ns):
            display = f"{show} · {display}"
    q_src = show if (is_tv and show) else film.name
    query, year = _clean_title_for_tmdb(q_src)
    return {
        "id": film.film_id,
        "name": film.name,
        "display_title": display,
        "category": "Serie" if is_tv else "Film",
        "show": show,
        "season": season,
        "folder": str(parent),
        "query": query,
        "year": year,
        "has_cover": film.cover_len > 0,
        "cover_bytes": film.cover_len,
        "cover_hash": film.cover_digest.hex() if film.cover_digest else "",
        "mtime": film.mtime_ms,
        "added": film.added_ms,
        "duration_min": round((film.count * film.bucket_ms) / 60000.0, 1),
    }


def _http_get_bytes(
    url: str,
    bearer: str = "",
    timeout: float = 10.0,
    max_bytes: int = 4 * 1024 * 1024,
    opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
) -> bytes | None:
    headers = {"Accept": "application/json", "User-Agent": "XgimiDynamicEngine/2.0"}
    if bearer and "api.themoviedb.org" in url:
        headers["Authorization"] = f"Bearer {bearer}"
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        if opener is not None:
            status, body = opener(req, timeout)
        else:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                status, body = int(resp.status), resp.read(max_bytes)
        return body if 200 <= status < 300 else None
    except Exception:
        return None


def tmdb_search_posters(
    query: str,
    kind: str,
    year: int | None,
    season: int | None,
    creds: tuple[str, str],
    *,
    api_base: str = "https://api.themoviedb.org/3",
    opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
) -> dict[str, object]:
    """Queries TMDB for candidate titles and all available posters (DE, EN, textless)."""
    rt, ak = creds
    if not rt and not ak:
        return {"ok": False, "error": "TMDB_READ_TOKEN / TMDB_API_KEY nicht konfiguriert", "posters": []}
    if not query.strip():
        return {"ok": True, "matches": [], "posters": []}

    def api_json(ep: str, params: dict[str, str]) -> dict | None:
        q = dict(params)
        if not rt and ak:
            q["api_key"] = ak
        raw = _http_get_bytes(f"{api_base.rstrip('/')}/{ep.lstrip('/')}?{urllib.parse.urlencode(q)}", rt, opener=opener)
        if not raw:
            return None
        try:
            d = json.loads(raw.decode("utf-8", errors="replace"))
            return d if isinstance(d, dict) else None
        except Exception:
            return None

    is_tv = kind == "tv"
    search_ep = "search/tv" if is_tv else "search/movie"
    results: list[dict] = []
    for try_year in (year, None) if year else (None,):
        params = {"query": query.strip(), "language": "de-DE"}
        if try_year:
            params["first_air_date_year" if is_tv else "year"] = str(try_year)
        data = api_json(search_ep, params)
        results = (data or {}).get("results") or []
        if results:
            break

    posters: list[dict[str, object]] = []
    seen_paths: dict[str, dict[str, object]] = {}

    def add_poster(
        fp: str,
        lang: str | None,
        scope: str,
        title_label: str,
        votes: float = 0.0,
        width: object = None,
        height: object = None,
    ) -> None:
        if not fp or not fp.startswith("/"):
            return
        w = int(width) if isinstance(width, (int, float)) and width > 0 else None
        h = int(height) if isinstance(height, (int, float)) and height > 0 else None
        existing = seen_paths.get(fp)
        if existing is not None:
            if w and h and not (existing.get("width") and existing.get("height")):
                existing["width"] = w
                existing["height"] = h
            return
        entry: dict[str, object] = {
            "file_path": fp,
            "thumb_url": f"https://image.tmdb.org/t/p/w185{fp}",
            "lang": lang or "textless",
            "scope": scope,
            "title": title_label,
            "votes": round(float(votes or 0.0), 1),
            "width": w,
            "height": h,
        }
        seen_paths[fp] = entry
        posters.append(entry)

    matches_meta: list[dict[str, object]] = []
    for item in results[:4]:
        tid = item.get("id")
        if tid is None:
            continue
        t_name = str(item.get("name" if is_tv else "title") or item.get("original_name" if is_tv else "original_title") or "")
        t_date = str(item.get("first_air_date" if is_tv else "release_date") or "")[:4]
        label = f"{t_name} ({t_date})" if t_date else t_name
        matches_meta.append({"id": tid, "title": label})
        if item.get("poster_path"):
            add_poster(str(item["poster_path"]), "de", "haupt", label, item.get("vote_average", 0))

    # Fetch rich poster gallery for the top match (DE, EN, textless) — season & show in parallel!
    if results:
        top = results[0]
        tid = top.get("id")
        t_name = str(top.get("name" if is_tv else "title") or "")
        if tid is not None:
            if is_tv and season is not None:
                with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                    f_season = pool.submit(api_json, f"tv/{tid}/season/{season}/images", {"include_image_language": "de,en,null"})
                    f_main = pool.submit(api_json, f"tv/{tid}/images", {"include_image_language": "de,en,null"})
                    s_imgs = f_season.result()
                    imgs = f_main.result()
                for p in ((s_imgs or {}).get("posters") or [])[:24]:
                    add_poster(str(p.get("file_path") or ""), p.get("iso_639_1"), f"Staffel {season}", t_name, p.get("vote_average", 0), p.get("width"), p.get("height"))
                for p in ((imgs or {}).get("posters") or [])[:36]:
                    add_poster(str(p.get("file_path") or ""), p.get("iso_639_1"), "Serie", t_name, p.get("vote_average", 0), p.get("width"), p.get("height"))
            else:
                imgs = api_json(f"{'tv' if is_tv else 'movie'}/{tid}/images", {"include_image_language": "de,en,null"})
                for p in ((imgs or {}).get("posters") or [])[:36]:
                    add_poster(str(p.get("file_path") or ""), p.get("iso_639_1"), "Serie" if is_tv else "Film", t_name, p.get("vote_average", 0), p.get("width"), p.get("height"))

    return {"ok": True, "matches": matches_meta, "posters": posters[:48]}


def resize_poster_to_jpeg(raw_img: bytes, ffmpeg_bin: str = "ffmpeg", *, trust_jpeg: bool = False) -> bytes:
    """Resizes raw JPEG/PNG/WebP bytes in memory to a crisp 500px-wide JPEG (~45-75 KB)."""
    if not raw_img:
        return b""
    # Fast path: TMDB w500 JPEGs are already 500px wide and <= MAX_COVER_BYTES -> skip ffmpeg subprocess (~500 ms saved on NAS)
    if trust_jpeg and raw_img.startswith(b"\xff\xd8") and 500 < len(raw_img) <= MAX_COVER_BYTES:
        return raw_img
    cmd = [
        ffmpeg_bin, "-v", "error", "-y",
        "-i", "pipe:0",
        "-vf", "scale='min(500,iw)':-2",
        "-frames:v", "1",
        "-q:v", "3",
        "-f", "image2pipe", "-vcodec", "mjpeg",
        "pipe:1",
    ]
    try:
        res = subprocess.run(cmd, input=raw_img, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15)
        if res.returncode == 0 and 500 < len(res.stdout) <= MAX_COVER_BYTES:
            return res.stdout
    except Exception:
        pass
    if raw_img.startswith(b"\xff\xd8") and 500 < len(raw_img) <= MAX_COVER_BYTES:
        return raw_img
    return b""


POSTER_UI_HTML = """<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="color-scheme" content="dark">
<meta name="theme-color" content="#151515">
<link rel="icon" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 32'%3E%3Crect width='32' height='32' rx='7' fill='%23151515'/%3E%3Ccircle cx='16' cy='16' r='7' fill='%23fbd21f'/%3E%3C/svg%3E">
<title>Dynamic Engine — Poster-Auswahl</title>
<link rel="preconnect" href="https://image.tmdb.org" crossorigin>
<style>
  /* Dynamic Engine palette (web/ui/app.css). Dark only: the page is used in a darkened cinema. */
  :root{
    color-scheme:dark;
    --ground:#151515;--surface:#212121;--wash:#2c2d2e;--well:#1a1a1a;
    --ink:#f7f7f6;--ink-2:#b4b5b6;--hint:#8f9194;--line:#3b3c3e;--field:#6e7072;
    --accent:#fbd21f;--accent-hover:#ffe15c;--accent-press:#e6bd0c;--on-accent:#191a1c;
    --ok:#8dd5b5;--warn:#ffd47e;--danger:#ffbbb3;
    --gutter:clamp(16px,4vw,40px);
    --edge-l:max(var(--gutter),env(safe-area-inset-left));--edge-r:max(var(--gutter),env(safe-area-inset-right));
    --radius:8px;--ease:cubic-bezier(.23,1,.32,1);--ease-sheet:cubic-bezier(.32,.72,0,1);
    accent-color:var(--accent);caret-color:var(--accent);
  }
  *,*::before,*::after{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
  html{background:var(--ground);scrollbar-color:var(--line) var(--ground);scrollbar-gutter:stable;-webkit-text-size-adjust:100%}
  html.modal-open{overflow:hidden}
  body{margin:0;color:var(--ink);font:400 14px/1.45 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
  button,input,select{margin:0;font:inherit;color:inherit}
  button,label,select{touch-action:manipulation}
  h1,h2,p{margin:0}
  svg{display:block;flex:none;fill:none;stroke:currentColor;stroke-width:1.9;stroke-linecap:round;stroke-linejoin:round}
  :focus-visible{outline:2px solid var(--accent);outline-offset:2px}
  [tabindex="-1"]:focus{outline:none}
  ::selection{background:var(--accent);color:var(--on-accent)}
  .sr{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}
  .sub{font-size:13px;line-height:1.4;color:var(--ink-2);font-variant-numeric:tabular-nums}
  .sub.err{color:var(--danger)}

  /* Header. Below 1240px the title scrolls away and only the tools stay pinned (one edge, 109px on a phone). */
  .topbar,.topbar-in{display:contents}
  .masthead{display:flex;align-items:center;gap:11px;padding:max(14px,env(safe-area-inset-top)) var(--edge-r) 6px var(--edge-l)}
  .mark{flex:none;width:10px;height:10px;border-radius:50%;background:var(--accent)}
  .name{min-width:0}
  h1{font-size:16px;font-weight:650;line-height:1.3;letter-spacing:-.01em;overflow-wrap:anywhere}
  .toolbar{position:sticky;top:0;z-index:10;display:grid;grid-template-columns:minmax(0,1fr) auto auto;grid-template-areas:"search sort view" "chips chips chips";gap:8px;padding:8px var(--edge-r) 8px var(--edge-l);border-bottom:1px solid var(--line);background:var(--ground)}
  .search{grid-area:search;position:relative;display:block;min-width:0}
  .sort{grid-area:sort;max-width:136px;padding:0 28px 0 10px;font-size:13px;background-color:var(--surface);border-color:var(--line)}
  .search svg{position:absolute;top:50%;left:13px;width:18px;height:18px;translate:0 -50%;color:var(--ink-2);pointer-events:none}
  .field{width:100%;min-width:0;height:44px;padding:0 12px;border:1px solid var(--field);border-radius:var(--radius);background:var(--well);color:var(--ink);font-size:16px}
  .field::placeholder{color:var(--hint);opacity:1}
  .field:focus-visible{border-color:var(--accent);outline-offset:0}
  .search .field{padding-left:40px}
  .view{grid-area:view;position:relative;display:inline-flex;align-items:center;justify-content:center;gap:8px;min-width:44px;min-height:44px;padding:0 12px;border:1px solid var(--line);border-radius:var(--radius);background:var(--surface);color:var(--ink);font-weight:600;white-space:nowrap;cursor:pointer;transition:background-color 150ms ease,border-color 150ms ease,transform 120ms var(--ease)}
  .view svg{width:20px;height:20px}
  .view.active .i-rows,.view:not(.active) .i-stack{display:none}
  .view.active{border-color:var(--field);background:var(--wash)}
  .chips{grid-area:chips;display:flex;gap:6px;min-width:0;margin:-4px calc(-1 * var(--edge-r)) -4px calc(-1 * var(--edge-l));padding:4px var(--edge-r) 4px var(--edge-l);overflow-x:auto;overscroll-behavior-x:contain;scrollbar-width:none}
  .chips::-webkit-scrollbar{display:none}
  .tab{flex:none;display:inline-flex;align-items:center;gap:7px;min-height:40px;padding:0 14px;border:1px solid var(--line);border-radius:999px;background:none;color:var(--ink-2);font-weight:600;white-space:nowrap;cursor:pointer;transition:background-color 150ms ease,border-color 150ms ease,color 150ms ease,transform 120ms var(--ease)}
  .tab.active{border-color:var(--accent);background:var(--accent);color:var(--on-accent)}
  .count{min-width:20px;padding:0 6px;border-radius:10px;background:#3a3420;background:color-mix(in srgb,var(--warn) 18%,var(--ground));color:var(--warn);font-size:12px;font-weight:650;line-height:20px;text-align:center;font-variant-numeric:tabular-nums}
  .tab.active .count{background:var(--on-accent);color:var(--accent)}
  .tab:active,.view:active,.btn:active{transform:scale(.97)}
  .tab[aria-busy="true"]::after,.view[aria-busy="true"]::after{content:"";flex:none;width:14px;height:14px;border:2px solid currentColor;border-top-color:transparent;border-radius:50%;animation:spin 700ms linear infinite}
  .view[aria-busy="true"] svg,.tab[aria-busy="true"] .count{display:none}
  @keyframes spin{to{rotate:1turn}}

  /* Poster wall. Columns: 3 on phones, then as many 132px (160px from 1024px) posters as fit; capped at 1320px. */
  main{max-width:1400px;margin:0 auto;padding:16px var(--edge-r) calc(56px + env(safe-area-inset-bottom)) var(--edge-l)}
  .grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:16px 10px}
  .card{display:flex;flex-direction:column;gap:8px;min-width:0;padding:0;border:0;border-radius:var(--radius);background:none;text-align:left;cursor:pointer;content-visibility:auto;contain-intrinsic-size:auto 112px auto 232px;contain:layout style paint}
  .thumb{position:relative;display:flex;align-items:center;justify-content:center;aspect-ratio:2/3;overflow:hidden;border-radius:var(--radius);background:var(--surface);transition:transform 120ms var(--ease)}
  .thumb::after{content:"";position:absolute;inset:0;border-radius:inherit;box-shadow:inset 0 0 0 1px rgba(255,255,255,.1);pointer-events:none;transition:box-shadow 150ms ease}
  .thumb img{display:block;width:100%;height:100%;object-fit:cover}
  .card:active .thumb{transform:scale(.98)}
  .nocov{display:flex;flex-direction:column;align-items:center;gap:6px;padding:8px;font-size:12px;text-align:center}
  .nocov svg{width:22px;height:22px;stroke-width:1.6}
  .badge{position:absolute;top:5px;left:5px;max-width:calc(100% - 10px);padding:1px 6px;overflow:hidden;border-radius:5px;background:rgba(21,21,21,.86);color:var(--ink);font-size:11px;font-weight:600;line-height:16px;white-space:nowrap;text-overflow:ellipsis}
  .b-more{display:none}
  .meta{display:block;min-width:0;padding:0 2px 2px}
  .title{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:12.5px;font-weight:600;line-height:1.3;overflow-wrap:anywhere;hyphens:auto}
  .small{display:block;margin-top:2px;font-size:11.5px;line-height:1.35;color:var(--ink-2);font-variant-numeric:tabular-nums}
  .small.warn{color:var(--warn)}
  .skel{display:flex;flex-direction:column;gap:8px}
  .skel .bar{height:12px;width:78%;border-radius:4px;background:var(--surface)}
  .skel .bar.short{width:42%}
  .empty{grid-column:1 / -1;padding:56px 16px;color:var(--ink-2);font-size:15px;text-align:center}
  .more{margin-top:28px;text-align:center}
  #sentinel{height:1px}

  .btn{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-height:44px;padding:0 16px;border:1px solid transparent;border-radius:var(--radius);background:var(--accent);color:var(--on-accent);font-weight:650;white-space:nowrap;cursor:pointer;transition:background-color 150ms ease,transform 120ms var(--ease)}
  .btn.ghost{border-color:var(--field);background:var(--surface);color:var(--ink);font-weight:600}

  /* Poster picker: a sheet on phones, a centred dialog from 640px. Closed means display:none. */
  .modal-bg{position:fixed;inset:0;z-index:40;display:none;align-items:flex-end;justify-content:center;background:rgba(0,0,0,.72);opacity:0;transition:opacity 250ms ease,display 250ms allow-discrete}
  .modal-bg.open{display:flex;opacity:1}
  .modal{display:flex;flex-direction:column;width:100%;height:calc(100vh - 12px);height:calc(100dvh - max(12px,env(safe-area-inset-top)));overflow:hidden;border:1px solid var(--line);border-bottom:0;border-radius:16px 16px 0 0;background:var(--surface);transform:translateY(100%);transition:transform 250ms var(--ease-sheet)}
  .modal-bg.open .modal{transform:none;transition-duration:400ms}
  @starting-style{
    .modal-bg.open{opacity:0}
    .modal-bg.open .modal{transform:translateY(100%)}
  }
  .modal-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px;padding:14px max(12px,env(safe-area-inset-right)) 12px max(16px,env(safe-area-inset-left));border-bottom:1px solid var(--line)}
  .modal-name{min-width:0;padding-top:2px}
  h2{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:17px;font-weight:650;line-height:1.25;letter-spacing:-.01em;overflow-wrap:anywhere}
  .close{position:relative;flex:none;width:44px;padding:0}
  .close svg{width:20px;height:20px}
  .modal-body{flex:1;min-height:0;display:flex;flex-direction:column;gap:12px;padding:14px max(16px,env(safe-area-inset-right)) max(16px,env(safe-area-inset-bottom)) max(16px,env(safe-area-inset-left));overflow-y:auto;overscroll-behavior:contain;-webkit-overflow-scrolling:touch}
  .search-row{display:flex;flex-wrap:wrap;gap:8px}
  #tmdbQ{flex:1 1 100%}
  .select{flex:none;width:auto;padding-right:36px;-webkit-appearance:none;appearance:none;background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 16 16' fill='none' stroke='%23b4b5b6' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m4 6 4 4 4-4'/%3E%3C/svg%3E");background-repeat:no-repeat;background-position:right 11px center;background-size:14px;cursor:pointer}
  .search-row .btn{flex:1 1 auto;padding:0 12px}
  .upload{position:relative}
  .upload:has(:focus-visible){outline:2px solid var(--accent);outline-offset:2px}
  .chk{display:flex;align-items:center;gap:10px;min-height:44px;cursor:pointer}
  .chk input{flex:none;width:20px;height:20px}
  .chk span{min-width:0;overflow-wrap:anywhere}
  .pgrid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px 8px}
  .pcard{display:flex;flex-direction:column;min-width:0;padding:0;border:0;border-radius:var(--radius);background:none;text-align:left;cursor:pointer;contain:layout style paint}
  .pcard .thumb{background:var(--wash)}
  .pcard:active .thumb{transform:scale(.98)}
  .cap{display:flex;flex-wrap:wrap;justify-content:space-between;gap:0 8px;padding:6px 2px 0;font-size:11.5px;line-height:1.35;color:var(--ink-2);font-variant-numeric:tabular-nums}
  .pres{display:block;padding:1px 2px 2px;font-size:11px;line-height:1.3;color:var(--hint);font-variant-numeric:tabular-nums}

  .toast{position:fixed;z-index:60;right:max(12px,env(safe-area-inset-right));bottom:calc(12px + env(safe-area-inset-bottom));left:max(12px,env(safe-area-inset-left));display:none;width:fit-content;max-width:420px;margin-inline:auto;padding:12px 16px;border:1px solid var(--field);border-radius:10px;background:var(--wash) no-repeat 14px center / 18px;color:var(--ink);font-weight:550;line-height:1.35;overflow-wrap:anywhere;pointer-events:none;transition:opacity 220ms ease,transform 220ms var(--ease)}
  @starting-style{.toast{opacity:0;transform:translateY(8px)}}
  .toast.ok,.toast.err{padding-left:42px}
  .toast.ok{border-color:var(--ok);background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%238dd5b5' stroke-width='2.5' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m5 12.5 4.5 4.5L19 7.5'/%3E%3C/svg%3E")}
  .toast.err{border-color:var(--danger);color:var(--danger);background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23ffbbb3' stroke-width='2.2' stroke-linecap='round' stroke-linejoin='round'%3E%3Ccircle cx='12' cy='12' r='9'/%3E%3Cpath d='M12 7.5v5.5M12 16.5v.01'/%3E%3C/svg%3E")}

  @media (hover:hover) and (pointer:fine){
    .tab:not(.active):hover{border-color:var(--field);color:var(--ink)}
    .view:hover,.btn.ghost:hover{background:var(--wash)}
    .view.active:hover{background:#38393b}
    .btn:not(.ghost):hover{background:var(--accent-hover)}
    .field:hover{border-color:var(--hint)}
    .field:focus-visible{border-color:var(--accent)}
    .card:hover .thumb::after,.pcard:hover .thumb::after{box-shadow:inset 0 0 0 2px rgba(255,255,255,.72)}
  }
  .btn:not(.ghost):active{background:var(--accent-press)}

  @media (max-width:379px){
    .tab{padding:0 11px;font-size:13px}
  }
  @media (min-width:600px){
    .view .lbl{position:static;width:auto;height:auto;overflow:visible;clip-path:none}
    .sort{max-width:none;padding:0 34px 0 12px;font-size:14px}
    .grid{grid-template-columns:repeat(auto-fill,minmax(132px,1fr));gap:20px 14px}
    .card{contain-intrinsic-size:auto 166px auto 316px}
    .badge{top:6px;left:6px;max-width:calc(100% - 12px);padding:2px 7px}
    .b-more{display:inline}
    .title{font-size:13px}
    .small{font-size:12px}
  }
  @media (min-width:640px){
    .modal-bg{align-items:center;padding:24px;transition-duration:150ms}
    .modal{width:min(960px,100%);height:min(780px,calc(100vh - 48px));height:min(780px,calc(100dvh - 48px));border-bottom:1px solid var(--line);border-radius:14px;transform:translateY(8px) scale(.98);transition-duration:150ms;transition-timing-function:var(--ease)}
    .modal-bg.open .modal{transition-duration:220ms}
    @starting-style{.modal-bg.open .modal{transform:translateY(8px) scale(.98)}}
    .modal-head{padding:16px 16px 14px 20px}
    .modal-body{gap:14px;padding:16px 20px 20px}
    .close{width:auto;padding:0 16px}
    .close svg{display:none}
    .close .lbl{position:static;width:auto;height:auto;overflow:visible;clip-path:none}
    #tmdbQ{flex:1 1 220px}
    .search-row .btn{flex:none;padding:0 16px}
    .pgrid{grid-template-columns:repeat(auto-fill,minmax(128px,1fr));gap:16px 12px}
    .toast{right:24px;bottom:calc(24px + env(safe-area-inset-bottom));left:auto;margin:0}
  }
  @media (min-width:1024px){
    main{padding-top:24px}
    .grid{grid-template-columns:repeat(auto-fill,minmax(160px,1fr));gap:24px 18px}
    .card{contain-intrinsic-size:auto 173px auto 328px}
  }
  /* From 1240px everything fits one pinned row on the same 1320px measure as the wall. */
  @media (min-width:1240px){
    .topbar{display:block;position:sticky;top:0;z-index:10;border-bottom:1px solid var(--line);background:var(--ground)}
    .topbar-in{display:flex;align-items:center;gap:20px;max-width:1400px;min-height:68px;margin:0 auto;padding:12px var(--edge-r) 12px var(--edge-l)}
    .masthead{flex:0 1 auto;min-width:min-content;max-width:340px;padding:0}
    h1{white-space:nowrap}
    .toolbar{position:static;flex:1 1 0;min-width:min-content;display:flex;align-items:center;justify-content:flex-end;gap:10px;padding:0;border:0}
    .search{flex:0 1 240px;min-width:150px}
    .field,.btn,.view{height:40px;min-height:40px}
    .field{font-size:15px}
    .sort{font-size:14px;flex:none}
    .chips{flex:none;margin:-4px 0;padding:4px 12px 4px 4px;overflow:visible;border-right:1px solid var(--line)}
    .tab{min-height:36px}
    .view{flex:none;margin-left:4px}
  }
  @media (prefers-reduced-motion:reduce){
    .modal,.modal-bg.open .modal{transform:none;transition:none}
    .toast{transform:none}
    .tab:active,.view:active,.btn:active,.card:active .thumb,.pcard:active .thumb{transform:none}
    @starting-style{
      .modal-bg.open .modal{transform:none}
      .toast{transform:none}
    }
  }
</style>
</head>
<body>
<div class="topbar">
  <div class="topbar-in">
    <header class="masthead">
      <span class="mark" aria-hidden="true"></span>
      <div class="name">
        <h1>Dynamic Engine · Poster-Auswahl</h1>
        <p class="sub" id="stats" role="status">Lade Bibliothek…</p>
      </div>
    </header>
    <div class="toolbar">
      <label class="search">
        <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.8-3.8"/></svg>
        <span class="sr">Film oder Serie suchen</span>
        <input type="search" class="field" id="q" placeholder="Film oder Serie suchen…" autocomplete="off" spellcheck="false" enterkeyhint="search">
      </label>
      <div class="chips" role="group" aria-label="Filter">
        <button type="button" class="tab active" data-cat="all" aria-pressed="true">Alle</button>
        <button type="button" class="tab" data-cat="Film" aria-pressed="false">Filme</button>
        <button type="button" class="tab" data-cat="Serie" aria-pressed="false">Serien</button>
        <button type="button" class="tab" data-cat="nocover" aria-pressed="false">Ohne Cover<span class="count" id="nocoverCount" hidden></span></button>
      </div>
      <select class="field select sort" id="sortBy" aria-label="Sortierung" title="Sortierung">
        <option value="name">Name (A–Z)</option>
        <option value="added">Hinzugefügt</option>
        <option value="scanned">Zuletzt gescannt</option>
      </select>
      <button type="button" class="view active" id="groupBtn" aria-pressed="true" title="Serien-Episoden je Staffel zusammenfassen">
        <svg class="i-stack" viewBox="0 0 24 24" aria-hidden="true"><path d="m12 4 9 4.5-9 4.5-9-4.5L12 4Z"/><path d="m3 13 9 4.5 9-4.5"/></svg>
        <svg class="i-rows" viewBox="0 0 24 24" aria-hidden="true"><path d="M4 6.5h16M4 12h16M4 17.5h16"/></svg>
        <span class="lbl sr">Staffeln gebündelt</span>
      </button>
    </div>
  </div>
</div>
<main>
  <div class="grid" id="grid"></div>
  <div class="more" id="moreWrap" style="display:none">
    <button type="button" class="btn ghost" id="moreBtn">Mehr laden</button>
  </div>
  <div id="sentinel"></div>
</main>
<div class="modal-bg" id="modalBg">
  <div class="modal" id="modal" role="dialog" aria-modal="true" aria-labelledby="mTitle" aria-describedby="mSub" tabindex="-1">
    <div class="modal-head">
      <div class="modal-name">
        <h2 id="mTitle"></h2>
        <p class="sub" id="mSub"></p>
      </div>
      <button type="button" class="btn ghost close" id="mClose">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
        <span class="lbl sr">Schließen</span>
      </button>
    </div>
    <div class="modal-body" id="mBody">
      <div class="search-row">
        <input type="text" class="field" id="tmdbQ" placeholder="TMDB-Suchbegriff anpassen…" aria-label="TMDB-Suchbegriff" autocomplete="off" spellcheck="false" enterkeyhint="search">
        <select class="field select" id="tmdbKind" aria-label="Film oder Serie">
          <option value="movie">Film</option>
          <option value="tv">Serie</option>
        </select>
        <button type="button" class="btn" id="tmdbBtn">TMDB suchen</button>
        <label class="btn ghost upload">
          Eigenes Bild…
          <input type="file" class="sr" id="fileUp" accept="image/*">
        </label>
      </div>
      <label class="chk" id="seasonWrap" style="display:none">
        <input type="checkbox" id="applySeason" checked>
        <span id="seasonLbl">Auf ganze Staffel anwenden</span>
      </label>
      <p class="sub" id="pStatus" role="status">Suche Poster auf TMDB…</p>
      <div class="pgrid" id="pGrid"></div>
    </div>
  </div>
</div>
<div class="toast" id="toast" role="status"></div>
<script>
const PAGE_SIZE = 48;
const CACHE_KEY = 'de_poster_groups_v3';
const SORT_KEY = 'de_poster_sort_v1';
try { localStorage.removeItem('de_poster_groups_v1'); localStorage.removeItem('de_poster_groups_v2'); } catch (e) {}
const NO_COVER_HTML = '<span class="sub nocov"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2"/><circle cx="9" cy="10" r="1.6"/><path d="m4 18 5-5 3.5 3.5L16 13l4 4"/></svg>Kein Cover</span>';
const SKELETON_HTML = '<div class="skel" aria-hidden="true"><span class="thumb"></span><span class="bar"></span><span class="bar short"></span></div>';
let items = [], itemsLoaded = false, grouped = [], filtered = [], renderedCount = 0;
let totalItems = 0, moviesCount = 0, seasonsCount = 0, tmdbEnabled = false, isIndexing = false;
let cat = 'all', groupSeasons = true, sortBy = 'name', current = null;
try {
  const savedSort = localStorage.getItem(SORT_KEY);
  if(savedSort === 'name' || savedSort === 'added' || savedSort === 'scanned') sortBy = savedSort;
} catch (e) {}
const tmdbMem = new Map();
const tmdbInflight = new Map();
let hoverTimer = null, lastFocus = null;
const $ = id => document.getElementById(id);
function toast(msg, kind='ok'){ const t=$('toast'); t.textContent=msg; t.className='toast '+kind; t.style.display='block'; clearTimeout(t._tm); t._tm=setTimeout(()=>t.style.display='none', 3200); }
function prepSearch(list){
  for(const it of list){
    it._search = `${it.display_title || ''} ${it.name || ''} ${it.show || ''}`.toLowerCase();
  }
}
function coverUrl(it){
  if(!it || !it.has_cover) return '';
  return it.cover_hash
    ? `/api/cover/${it.id}?d=${encodeURIComponent(it.cover_hash)}`
    : `/api/cover/${it.id}?m=${it.mtime || 0}`;
}
function saveGroupCache(etag){
  try {
    const slim = grouped.map(g => ({
      id: g.id, name: g.name, display_title: g.display_title, category: g.category,
      show: g.show, season: g.season, folder: g.folder, query: g.query, year: g.year,
      has_cover: g.has_cover, cover_hash: g.cover_hash || '', missing_covers: g.missing_covers, mtime: g.mtime, added: g.added || g.mtime || 0,
      duration_min: g.duration_min, episode_count: g.episode_count,
    }));
    localStorage.setItem(CACHE_KEY, JSON.stringify({
      etag: etag || '', tmdb_enabled: tmdbEnabled, total_items: totalItems,
      movies_count: moviesCount, seasons_count: seasonsCount, groups: slim,
    }));
  } catch (e) {}
}
function hydrateFromCache(){
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    if(!raw) return false;
    const d = JSON.parse(raw);
    if(!d || !Array.isArray(d.groups) || d.groups.length === 0) return false;
    grouped = d.groups;
    prepSearch(grouped);
    tmdbEnabled = !!d.tmdb_enabled;
    totalItems = d.total_items || grouped.length;
    moviesCount = d.movies_count || 0;
    seasonsCount = d.seasons_count || 0;
    updateStats();
    render(true);
    return true;
  } catch (e) { return false; }
}
function updateNoCoverCount(){
  let n = 0;
  for(const g of grouped) n += g.missing_covers || 0;
  $('nocoverCount').textContent = String(n);
  $('nocoverCount').hidden = n === 0;
}
function updateStats(){
  $('stats').textContent = `${moviesCount} Filme · ${seasonsCount} Staffeln (${totalItems} .deng) · TMDB ${tmdbEnabled ? 'aktiv' : 'nicht konfiguriert'}${isIndexing ? ' · Indexierung läuft…' : ''}`;
  updateNoCoverCount();
}
function buildGroups(list){
  const out = [];
  const byFolder = new Map();
  for(const it of list){
    if(it.category === 'Serie' && it.folder){
      let g = byFolder.get(it.folder);
      if(!g){
        const seasonTag = it.season != null ? ` · Staffel ${it.season}` : '';
        g = {
          id: it.id,
          name: it.show || it.name,
          display_title: (it.show ? (it.show + seasonTag) : it.display_title),
          category: 'Serie',
          show: it.show,
          season: it.season,
          folder: it.folder,
          query: it.query,
          year: it.year,
          has_cover: it.has_cover,
          cover_hash: it.cover_hash || '',
          missing_covers: it.has_cover ? 0 : 1,
          mtime: it.mtime || 0,
          added: it.added || it.mtime || 0,
          duration_min: it.duration_min,
          episode_count: 1,
          _search: `${it.display_title} ${it.name} ${it.show || ''}`.toLowerCase(),
        };
        byFolder.set(it.folder, g);
        out.push(g);
      } else {
        g.episode_count += 1;
        if(!it.has_cover) g.missing_covers += 1;
        const itAdded = it.added || it.mtime || 0;
        if(itAdded > (g.added || 0)) g.added = itAdded;
        if(!g.has_cover && it.has_cover){
          g.id = it.id;
          g.has_cover = true;
          g.cover_hash = it.cover_hash || '';
          g.mtime = it.mtime || 0;
        } else if(it.has_cover && (it.mtime || 0) > g.mtime){
          g.id = it.id;
          g.cover_hash = it.cover_hash || '';
          g.mtime = it.mtime || 0;
        }
        g._search += ' ' + it.name.toLowerCase();
      }
    } else {
      out.push(Object.assign({}, it, {
        episode_count: 1,
        missing_covers: it.has_cover ? 0 : 1,
        _search: `${it.display_title} ${it.name}`.toLowerCase(),
      }));
    }
  }
  out.sort((a, b) => a.display_title.localeCompare(b.display_title, 'de', {sensitivity:'base'}));
  return out;
}
async function ensureFlatItems(){
  if(itemsLoaded) return;
  const r = await fetch('/api/library');
  const d = await r.json();
  items = d.items || [];
  prepSearch(items);
  itemsLoaded = true;
}
let lastGroupSig = '';
async function loadLib(preserveScroll=false){
  try {
    const prevY = preserveScroll ? window.scrollY : 0;
    const minCount = preserveScroll ? Math.max(PAGE_SIZE, renderedCount) : PAGE_SIZE;
    const r = await fetch('/api/library?view=groups');
    const etag = r.headers.get('ETag') || '';
    const d = await r.json();
    const list = d.groups || [];
    isIndexing = !!d.indexing;
    tmdbEnabled = !!d.tmdb_enabled;
    totalItems = d.total_items || list.length;
    moviesCount = d.movies_count || 0;
    seasonsCount = d.seasons_count || 0;
    if(isIndexing && list.length === 0){
      $('stats').textContent = 'Indexiere Bibliothek auf dem NAS… (lädt automatisch neu)';
      setTimeout(() => loadLib(true), 2000);
      return;
    }
    const sig = `${etag}|${list.length}|${totalItems}|${isIndexing}`;
    const unchanged = (sig === lastGroupSig && grouped.length === list.length && grouped.length > 0);
    lastGroupSig = sig;
    grouped = list;
    prepSearch(grouped);
    itemsLoaded = false;
    updateStats();
    if(!isIndexing) saveGroupCache(etag);
    if(!unchanged && groupSeasons && cat !== 'nocover'){
      render(true, minCount);
      if(preserveScroll && prevY > 0){
        requestAnimationFrame(() => window.scrollTo(0, prevY));
      }
    }
    if(isIndexing) setTimeout(() => loadLib(true), 3000);
  } catch (e) {
    if(grouped.length === 0){
      $('stats').textContent = 'Verbindungsfehler beim Laden der Bibliothek — versuche erneut…';
    }
    setTimeout(() => loadLib(preserveScroll), 3000);
  }
}
function cardSubText(it){
  return (it.category === 'Serie' && it.episode_count > 1)
    ? (it.missing_covers > 0 ? `${it.missing_covers} ohne Cover` : `${it.episode_count} Episoden`)
    : `${it.duration_min} Min.`;
}
function cardThumbSrc(cardEl){
  const img = cardEl.querySelector('.thumb img');
  return img ? (img.getAttribute('src') || '') : '';
}
// src '' puts the "Kein Cover" placeholder back, so a failed save on a title without cover rolls back too.
function setCardThumbSrc(cardEl, src, subText){
  const thumb = cardEl.querySelector('.thumb');
  if(!thumb) return;
  let img = thumb.querySelector('img');
  const noCov = thumb.querySelector('.sub');
  if(src){
    if(noCov) noCov.remove();
    if(img){
      img.src = src;
    } else {
      img = document.createElement('img');
      img.loading = 'lazy';
      img.decoding = 'async';
      img.alt = '';
      img.src = src;
      thumb.insertBefore(img, thumb.firstChild);
    }
  } else if(src === ''){
    if(img) img.remove();
    if(!noCov) thumb.insertAdjacentHTML('afterbegin', NO_COVER_HTML);
  }
  if(subText !== undefined){
    const small = cardEl.querySelector('.small');
    if(small) small.textContent = subText;
  }
}
function setCardSub(cardEl, it){
  const small = cardEl.querySelector('.small');
  if(!small) return;
  small.textContent = cardSubText(it);
  small.classList.toggle('warn', it.category === 'Serie' && it.episode_count > 1 && it.missing_covers > 0);
}
function updateCardThumb(cardEl, it){
  setCardThumbSrc(cardEl, coverUrl(it));
  setCardSub(cardEl, it);
}
function tmdbKeyFor(id, q, kind){ return `${id}|${q.toLowerCase()}|${kind}`; }
function fetchTmdbCached(id, q, kind){
  const key = tmdbKeyFor(id, q, kind);
  if(tmdbMem.has(key)) return Promise.resolve(tmdbMem.get(key));
  if(tmdbInflight.has(key)) return tmdbInflight.get(key);
  const params = new URLSearchParams({id: String(id), q, kind});
  const p = fetch('/api/tmdb/posters?' + params.toString())
    .then(r => r.json())
    .then(d => {
      if(d && d.ok){
        if(tmdbMem.size > 120) tmdbMem.delete(tmdbMem.keys().next().value);
        tmdbMem.set(key, d);
      }
      return d;
    })
    .finally(() => tmdbInflight.delete(key));
  tmdbInflight.set(key, p);
  return p;
}
function createCard(it){
  const el = document.createElement('button');
  el.type = 'button';
  el.className = 'card';
  el.dataset.id = String(it.id);
  if(it.folder) el.dataset.folder = it.folder;
  el.onclick = () => openModal(it, el);
  el.onpointerenter = () => {
    clearTimeout(hoverTimer);
    if(!tmdbEnabled) return;
    hoverTimer = setTimeout(() => {
      fetchTmdbCached(it.id, (it.query || it.name || '').trim(), it.category === 'Serie' ? 'tv' : 'movie').catch(() => {});
    }, 120);
  };
  el.onpointerleave = () => clearTimeout(hoverTimer);
  const covSrc = coverUrl(it);
  const imgHtml = covSrc
    ? `<img loading="lazy" decoding="async" src="${covSrc}" alt="">`
    : NO_COVER_HTML;
  el.innerHTML = `<span class="thumb">${imgHtml}<span class="badge"><span class="b-cat"></span><span class="b-more"></span></span></span><span class="meta"><span class="title"></span><span class="small"></span></span>`;
  el.querySelector('.b-cat').textContent = it.category;
  if(it.category === 'Serie' && it.episode_count > 1){
    el.querySelector('.b-more').textContent = ` · ${it.episode_count} Folgen`;
  }
  el.querySelector('.title').textContent = it.display_title;
  el.title = it.display_title;
  setCardSub(el, it);
  return el;
}
function appendNextPage(targetCount){
  if(renderedCount >= filtered.length){
    $('moreWrap').style.display = 'none';
    return;
  }
  const frag = document.createDocumentFragment();
  const end = Math.min(filtered.length, targetCount || (renderedCount + PAGE_SIZE));
  for(let i = renderedCount; i < end; i++){
    frag.appendChild(createCard(filtered[i]));
  }
  $('grid').appendChild(frag);
  renderedCount = end;
  if(renderedCount < filtered.length){
    $('moreWrap').style.display = 'block';
    $('moreBtn').textContent = `Mehr laden (${renderedCount} von ${filtered.length})`;
  } else {
    $('moreWrap').style.display = 'none';
  }
}
function render(reset=true, minCount=PAGE_SIZE){
  const q = $('q').value.trim().toLowerCase();
  const src = (groupSeasons && cat !== 'nocover') ? grouped : items;
  filtered = src.filter(it => {
    if(cat === 'Film' && it.category !== 'Film') return false;
    if(cat === 'Serie' && it.category !== 'Serie') return false;
    if(cat === 'nocover' && it.has_cover) return false;
    if(q && !it._search.includes(q)) return false;
    return true;
  });
  if(sortBy === 'added'){
    filtered.sort((a, b) => ((b.added || b.mtime || 0) - (a.added || a.mtime || 0)) || a.display_title.localeCompare(b.display_title, 'de', {sensitivity:'base'}));
  } else if(sortBy === 'scanned'){
    filtered.sort((a, b) => ((b.mtime || 0) - (a.mtime || 0)) || a.display_title.localeCompare(b.display_title, 'de', {sensitivity:'base'}));
  } else {
    filtered.sort((a, b) => a.display_title.localeCompare(b.display_title, 'de', {sensitivity:'base'}));
  }
  if(reset){
    $('grid').innerHTML = '';
    $('grid').removeAttribute('aria-busy');
    renderedCount = 0;
  }
  if(filtered.length === 0){
    const note = document.createElement('div');
    note.className = 'empty';
    note.textContent = 'Keine Einträge für diesen Filter.';
    $('grid').appendChild(note);
    $('moreWrap').style.display = 'none';
    return;
  }
  appendNextPage(Math.max(PAGE_SIZE, minCount));
}
// The picker opens and closes only through these two, so the page never stays locked.
function showModal(trigger){
  if($('modalBg').classList.contains('open')) return;
  lastFocus = trigger || document.activeElement;
  $('modalBg').classList.add('open');
  document.documentElement.classList.add('modal-open');
  for(const el of document.querySelectorAll('.masthead, .toolbar, main')) el.inert = true;
  $('mBody').scrollTop = 0;
  $('modal').focus({preventScroll: true});
}
function closeModal(){
  if(!$('modalBg').classList.contains('open')) return;
  $('modalBg').classList.remove('open');
  document.documentElement.classList.remove('modal-open');
  for(const el of document.querySelectorAll('.masthead, .toolbar, main')) el.inert = false;
  const back = lastFocus;
  lastFocus = null;
  if(back && back.isConnected && typeof back.focus === 'function') back.focus({preventScroll: true});
}
async function openModal(it, trigger){
  current = it;
  $('mTitle').textContent = it.display_title;
  const epCount = it.episode_count || (itemsLoaded ? items.filter(x => x.folder === it.folder && x.category === 'Serie').length : 1);
  $('mSub').textContent = (it.category === 'Serie' && epCount > 1)
    ? `Serie · ${epCount} Episoden in diesem Ordner`
    : `${it.category} · ${it.duration_min} Min.`;
  $('tmdbQ').value = it.query || it.name;
  $('tmdbKind').value = it.category === 'Serie' ? 'tv' : 'movie';
  if(it.category === 'Serie' && epCount > 1){
    $('seasonWrap').style.display = 'flex';
    $('seasonLbl').textContent = `Auf alle ${epCount} Episoden in diesem Staffel-Ordner anwenden`;
    $('applySeason').checked = true;
  } else {
    $('seasonWrap').style.display = 'none';
    $('applySeason').checked = false;
  }
  showModal(trigger);
  await searchTmdb();
}
async function searchTmdb(){
  if(!current) return;
  const reqId = current.id;
  const q = $('tmdbQ').value.trim();
  const kind = $('tmdbKind').value;
  const cached = tmdbMem.get(tmdbKeyFor(reqId, q, kind));
  $('pGrid').innerHTML = cached ? '' : SKELETON_HTML.repeat(6);
  $('pStatus').classList.remove('err');
  if(!cached) $('pStatus').textContent = 'Lade Poster von TMDB…';
  let d;
  try {
    d = await fetchTmdbCached(reqId, q, kind);
  } catch (e) {
    d = null;
  }
  if(!current || current.id !== reqId) return;
  $('pGrid').innerHTML = '';
  if(!d || !d.ok){ $('pStatus').textContent = (d && d.error) || 'TMDB-Fehler'; $('pStatus').classList.add('err'); return; }
  const ps = d.posters || [];
  $('pStatus').textContent = ps.length ? `${ps.length} Poster gefunden — einfach anklicken zum Übernehmen:` : 'Keine TMDB-Poster gefunden (Suchbegriff anpassen oder eigenes Bild hochladen).';
  const frag = document.createDocumentFragment();
  for(const p of ps){
    const c = document.createElement('button');
    c.type = 'button';
    c.className = 'pcard';
    c.onclick = () => applyPoster({tmdb_path: p.file_path}, p.thumb_url);
    c.innerHTML = '<span class="thumb"><img loading="lazy" decoding="async" alt=""></span><span class="cap"><span></span><span></span></span><span class="pres"></span>';
    c.querySelector('img').src = p.thumb_url;
    const cap = c.querySelectorAll('.cap > span');
    cap[0].textContent = `${String(p.lang || '').toUpperCase()} · ${p.scope}`;
    cap[1].textContent = `★ ${p.votes}`;
    const pres = c.querySelector('.pres');
    if(p.width && p.height){
      pres.textContent = `${p.width}×${p.height}`;
    } else {
      pres.remove();
    }
    frag.appendChild(c);
  }
  $('pGrid').appendChild(frag);
}
async function applyPoster(payload, previewUrl){
  if(!current) return;
  const target = current;
  payload.apply_folder = $('applySeason').checked;
  const matchingCards = [];
  if(cat !== 'nocover'){
    for(const card of $('grid').querySelectorAll('.card')){
      const cid = Number(card.dataset.id);
      const cf = card.dataset.folder || '';
      if(cid === target.id || (payload.apply_folder && target.folder && cf === target.folder)){
        matchingCards.push(card);
      }
    }
  }
  // Instant optimistic visual feedback for TMDB clicks: close modal & show chosen poster immediately!
  // Each card keeps its own previous picture, so a failed save puts back exactly what was there.
  const rollbackSrcs = matchingCards.map(cardThumbSrc);
  if(previewUrl){
    closeModal();
    for(const card of matchingCards) setCardThumbSrc(card, previewUrl);
    toast('Speichere Poster…', 'busy');
  } else {
    $('pStatus').classList.remove('err');
    $('pStatus').textContent = 'Speichere Poster direkt in .deng…';
  }
  let r, d;
  try {
    r = await fetch(`/api/cover/${target.id}`, {method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(payload)});
    d = await r.json();
  } catch (e) {
    d = {ok: false, error: 'Netzwerkfehler beim Speichern'};
  }
  if(!r || !r.ok || !d.ok){
    const why = (d && d.error) || 'Fehler beim Speichern';
    if(previewUrl){
      matchingCards.forEach((card, i) => setCardThumbSrc(card, rollbackSrcs[i]));
    } else {
      $('pStatus').textContent = why;
      $('pStatus').classList.add('err');
    }
    toast(why, 'err');
    return;
  }
  toast(`Poster gespeichert (${d.updated} .deng aktualisiert)`);
  closeModal();

  // Update in-memory data & DOM cards in place so scroll position NEVER jumps
  const updMap = d.updated_items || {};
  const newHash = d.cover_hash || '';
  const fallbackMtime = Date.now();
  const touchedIds = new Set(Object.keys(updMap).map(Number));
  if(touchedIds.size === 0) touchedIds.add(target.id);
  const newMtime = updMap[String(target.id)] || Object.values(updMap)[0] || fallbackMtime;

  if(itemsLoaded){
    for(const it of items){
      if(touchedIds.has(it.id) || (payload.apply_folder && target.folder && it.folder === target.folder)){
        it.has_cover = true;
        if(newHash) it.cover_hash = newHash;
        it.mtime = updMap[String(it.id)] || newMtime;
        touchedIds.add(it.id);
      }
    }
    grouped = buildGroups(items);
  } else {
    for(const g of grouped){
      if(touchedIds.has(g.id) || (payload.apply_folder && target.folder && g.folder === target.folder)){
        // One episode of a season saved on its own leaves the other episodes without cover.
        const oneOfMany = !payload.apply_folder && g.episode_count > 1;
        g.missing_covers = oneOfMany ? Math.max(0, (g.missing_covers || 0) - (g.has_cover ? 0 : 1)) : 0;
        g.has_cover = true;
        if(newHash) g.cover_hash = newHash;
        g.mtime = updMap[String(g.id)] || newMtime;
      }
    }
  }
  saveGroupCache('');
  updateNoCoverCount();

  if(cat === 'nocover'){
    const prevY = window.scrollY;
    for(const card of Array.from($('grid').querySelectorAll('.card'))){
      if(touchedIds.has(Number(card.dataset.id))){
        card.remove();
        renderedCount = Math.max(0, renderedCount - 1);
      }
    }
    filtered = filtered.filter(it => !touchedIds.has(it.id));
    if(filtered.length === 0) render(true);
    else if(renderedCount < filtered.length){
      $('moreBtn').textContent = `Mehr laden (${renderedCount} von ${filtered.length})`;
    }
    window.scrollTo(0, prevY);
    return;
  }

  const byId = new Map((groupSeasons ? grouped : items).map(x => [x.id, x]));
  const byFolder = new Map(grouped.filter(x => x.category === 'Serie' && x.folder).map(x => [x.folder, x]));
  for(const card of $('grid').querySelectorAll('.card')){
    const cid = Number(card.dataset.id);
    const cf = card.dataset.folder || '';
    const matchByFolder = groupSeasons && payload.apply_folder && target.folder && cf === target.folder;
    if(touchedIds.has(cid) || matchByFolder){
      const fresh = (matchByFolder ? byFolder.get(cf) : byId.get(cid)) || items.find(x => x.id === cid);
      if(fresh){
        card.dataset.id = String(fresh.id);
        card.onclick = () => openModal(fresh, card);
        updateCardThumb(card, fresh);
      }
    }
  }
}
$('fileUp').onchange = async e => {
  const f = e.target.files[0]; if(!f) return;
  const buf = await f.arrayBuffer();
  const bytes = new Uint8Array(buf);
  let bin = ''; for(let i=0;i<bytes.length;i++) bin += String.fromCharCode(bytes[i]);
  await applyPoster({image_b64: btoa(bin)});
  e.target.value = '';
};
$('tmdbBtn').onclick = searchTmdb;
$('tmdbQ').onkeydown = e => { if(e.key === 'Enter') searchTmdb(); };
$('mClose').onclick = closeModal;
$('modalBg').onclick = e => { if(e.target === $('modalBg')) closeModal(); };
document.addEventListener('keydown', e => {
  if(!$('modalBg').classList.contains('open')) return;
  if(e.key === 'Escape'){
    e.preventDefault();
    closeModal();
    return;
  }
  if(e.key !== 'Tab') return;
  const stops = Array.from($('modal').querySelectorAll('button, input, select')).filter(x => !x.disabled && x.offsetParent !== null);
  if(stops.length === 0) return;
  const first = stops[0], last = stops[stops.length - 1], at = document.activeElement;
  if(e.shiftKey && (at === first || at === $('modal'))){
    e.preventDefault();
    last.focus();
  } else if(!e.shiftKey && at === last){
    e.preventDefault();
    first.focus();
  }
});
let qTimer = null;
$('q').oninput = () => { clearTimeout(qTimer); qTimer = setTimeout(() => render(true), 40); };
$('sortBy').value = sortBy;
$('sortBy').onchange = () => {
  sortBy = $('sortBy').value;
  try { localStorage.setItem(SORT_KEY, sortBy); } catch (e) {}
  render(true);
};
$('moreBtn').onclick = () => appendNextPage();
$('groupBtn').onclick = async () => {
  groupSeasons = !groupSeasons;
  $('groupBtn').classList.toggle('active', groupSeasons);
  $('groupBtn').setAttribute('aria-pressed', String(groupSeasons));
  $('groupBtn').querySelector('.lbl').textContent = groupSeasons ? 'Staffeln gebündelt' : 'Einzelne Folgen';
  if(!groupSeasons && !itemsLoaded){
    $('stats').textContent = 'Lade Einzelfolgen…';
    $('groupBtn').setAttribute('aria-busy', 'true');
    try { await ensureFlatItems(); } finally { $('groupBtn').removeAttribute('aria-busy'); }
    updateStats();
  }
  render(true);
};
document.querySelectorAll('.tab[data-cat]').forEach(b => b.onclick = async () => {
  document.querySelectorAll('.tab[data-cat]').forEach(x => {
    x.classList.toggle('active', x === b);
    x.setAttribute('aria-pressed', String(x === b));
  });
  cat = b.dataset.cat;
  if(cat === 'nocover' && !itemsLoaded){
    $('stats').textContent = 'Lade Einzelfolgen…';
    b.setAttribute('aria-busy', 'true');
    try { await ensureFlatItems(); } finally { b.removeAttribute('aria-busy'); }
    updateStats();
  }
  render(true);
});
if('IntersectionObserver' in window){
  new IntersectionObserver(entries => {
    if(entries.some(e => e.isIntersecting) && renderedCount < filtered.length){
      appendNextPage();
    }
  }, {rootMargin: '600px'}).observe($('sentinel'));
}
const initQ = new URLSearchParams(location.search).get('q');
if(initQ) $('q').value = initQ;
const hadCache = hydrateFromCache();
if(!hadCache){
  $('grid').setAttribute('aria-busy', 'true');
  $('grid').innerHTML = SKELETON_HTML.repeat(12);
}
loadLib(hadCache);
</script>
</body>
</html>
"""

_POSTER_UI_BYTES = POSTER_UI_HTML.encode("utf-8")
_POSTER_UI_GZIP = gzip.compress(_POSTER_UI_BYTES, compresslevel=6)
_POSTER_UI_ETAG = f'"{hashlib.blake2b(_POSTER_UI_BYTES, digest_size=8).hexdigest()}"'


class LibraryIndex:
    def __init__(self, roots: list[Path]):
        self.roots = roots
        self.lock = threading.RLock()
        self.films: dict[int, IndexedFilm] = {}
        self.by_path: dict[Path, int] = {}
        self.next_id = 1
        self.indexing = False
        self.version = 1
        # Unique per process start so ETags never collide across container restarts with reassigned film_ids
        self.boot_id = hashlib.blake2b(f"{os.getpid()}-{time.time_ns()}".encode("ascii"), digest_size=4).hexdigest()
        # 4 multi-index 16-bit sub-band tables: band -> key16 -> list of packed (film_id << 20) | pos
        self.bands: list[dict[int, list[int]]] = [defaultdict(list) for _ in range(4)]
        self.total_buckets = 0
        # Deduplicated bounded LRU cache for cover JPEGs: digest -> bytes (shared across all episodes in a season)
        self._cover_blobs: OrderedDict[bytes, bytes] = OrderedDict()
        self._cover_bytes_total = 0
        # Cached serialized /api/library responses (flat & grouped)
        self._lib_cache: dict[bool, tuple[tuple[int, bool, bool], tuple[str, bytes, bytes]]] = {}

    def _put_cover_blob_locked(self, cov: bytes) -> bytes:
        if not cov:
            return b""
        digest = hashlib.blake2b(cov, digest_size=12).digest()
        if digest in self._cover_blobs:
            self._cover_blobs.move_to_end(digest)
            return digest
        clen = len(cov)
        while self._cover_blobs and (self._cover_bytes_total + clen) > MAX_COVER_CACHE_BYTES:
            _, evicted = self._cover_blobs.popitem(last=False)
            self._cover_bytes_total -= len(evicted)
        self._cover_blobs[digest] = cov
        self._cover_bytes_total += clen
        return digest

    def get_cover_by_digest(self, digest_hex: str) -> bytes:
        try:
            digest = bytes.fromhex(digest_hex)
        except ValueError:
            return b""
        with self.lock:
            cov = self._cover_blobs.get(digest)
            if cov is not None:
                self._cover_blobs.move_to_end(digest)
                return cov
        return b""

    def get_cover_bytes(self, film: IndexedFilm) -> bytes:
        with self.lock:
            digest = film.cover_digest
            if digest and digest in self._cover_blobs:
                self._cover_blobs.move_to_end(digest)
                return self._cover_blobs[digest]
            path = film.path
            expected_len = film.cover_len
        if expected_len <= 0:
            return b""
        cov = read_deng_cover(path)
        if not cov:
            return b""
        with self.lock:
            if film.film_id in self.films:
                film.cover_digest = self._put_cover_blob_locked(cov)
        return cov

    def update_film_cover_locked(self, film: IndexedFilm, cov_jpeg: bytes, new_mtime: float) -> None:
        film.cover_len = len(cov_jpeg)
        film.mtime = new_mtime
        film.mtime_ms = max(int(new_mtime * 1000), film.mtime_ms + 1)
        film.cover_digest = self._put_cover_blob_locked(cov_jpeg)
        film.meta = film_metadata(film)
        self.version += 1

    def get_library_payload(self, tmdb_enabled: bool, *, grouped_only: bool = False) -> tuple[str, bytes, bytes]:
        with self.lock:
            key = (self.version, self.indexing, tmdb_enabled)
            cached = self._lib_cache.get(grouped_only)
            if cached is not None and cached[0] == key:
                return cached[1]
            items = [f.meta for f in self.films.values()]
            indexing = self.indexing
            ver = self.version
        if grouped_only:
            out: list[dict[str, object]] = []
            by_folder: dict[str, dict[str, object]] = {}
            movies_count = 0
            for it in items:
                if it["category"] == "Serie" and it["folder"]:
                    folder = str(it["folder"])
                    g = by_folder.get(folder)
                    if g is None:
                        s_tag = f" · Staffel {it['season']}" if it["season"] is not None else ""
                        show = str(it["show"] or "")
                        g = {
                            "id": it["id"],
                            "name": show or it["name"],
                            "display_title": (show + s_tag) if show else it["display_title"],
                            "category": "Serie",
                            "show": show,
                            "season": it["season"],
                            "folder": folder,
                            "query": it["query"],
                            "year": it["year"],
                            "has_cover": bool(it["has_cover"]),
                            "cover_hash": str(it.get("cover_hash") or ""),
                            "missing_covers": 0 if it["has_cover"] else 1,
                            "mtime": int(it["mtime"] or 0),
                            "added": int(it.get("added") or it["mtime"] or 0),
                            "duration_min": it["duration_min"],
                            "episode_count": 1,
                        }
                        by_folder[folder] = g
                        out.append(g)
                    else:
                        g["episode_count"] = int(g["episode_count"]) + 1
                        if not it["has_cover"]:
                            g["missing_covers"] = int(g["missing_covers"]) + 1
                        it_a = int(it.get("added") or it["mtime"] or 0)
                        if it_a > int(g["added"]):
                            g["added"] = it_a
                        it_m = int(it["mtime"] or 0)
                        if (not g["has_cover"] and it["has_cover"]) or (it["has_cover"] and it_m > int(g["mtime"])):
                            g["id"] = it["id"]
                            g["has_cover"] = True
                            g["cover_hash"] = str(it.get("cover_hash") or "")
                            g["mtime"] = it_m
                else:
                    movies_count += 1
                    g = dict(it)
                    g["episode_count"] = 1
                    g["missing_covers"] = 0 if it["has_cover"] else 1
                    out.append(g)
            out.sort(key=lambda x: str(x["display_title"]).lower())
            body_obj = {
                "ok": True,
                "tmdb_enabled": tmdb_enabled,
                "indexing": indexing,
                "total_items": len(items),
                "movies_count": movies_count,
                "seasons_count": len(by_folder),
                "groups": out,
            }
            etag = f'"grp-{self.boot_id}-{ver}-{int(indexing)}-{int(tmdb_enabled)}"'
        else:
            items.sort(key=lambda x: str(x["display_title"]).lower())
            body_obj = {"ok": True, "tmdb_enabled": tmdb_enabled, "indexing": indexing, "items": items}
            etag = f'"lib-{self.boot_id}-{ver}-{int(indexing)}-{int(tmdb_enabled)}"'
        raw = json.dumps(body_obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        gz = gzip.compress(raw, compresslevel=5)
        val = (etag, raw, gz)
        with self.lock:
            if (self.version, self.indexing, tmdb_enabled) == key:
                self._lib_cache[grouped_only] = (key, val)
        return val

    def refresh(self) -> tuple[int, int]:
        found: dict[Path, float] = {}
        video_sibling: dict[Path, Path] = {}
        for root in self.roots:
            if not root.exists():
                continue
            for dp, dns, fns in os.walk(root):
                dns[:] = [d for d in dns if not d.startswith(".") and not d.startswith("#") and d != "@eaDir"]
                vids_by_stem: dict[str, str] = {}
                dengs: list[str] = []
                for fn in fns:
                    if fn.startswith("."):
                        continue
                    if fn.endswith(".deng"):
                        dengs.append(fn)
                    else:
                        ext = os.path.splitext(fn)[1].lower()
                        if ext in VIDEO_EXTS:
                            vids_by_stem[os.path.splitext(fn)[0]] = fn
                for fn in dengs:
                    p = Path(dp) / fn
                    try:
                        found[p] = p.stat().st_mtime
                    except OSError:
                        continue
                    vfn = vids_by_stem.get(p.stem)
                    if vfn:
                        video_sibling[p] = Path(dp) / vfn

        added = 0
        removed = 0
        to_load: list[tuple[Path, float, Path | None]] = []
        with self.lock:
            # Remove deleted files quickly under lock
            gone = [p for p in list(self.by_path.keys()) if p not in found]
            if gone:
                for p in gone:
                    fid = self.by_path.pop(p)
                    self.films.pop(fid, None)
                    removed += 1
                self._rebuild_bands()
                self.total_buckets = sum(f.count for f in self.films.values())
                self.version += 1

            for p, mtime in found.items():
                existing_id = self.by_path.get(p)
                if existing_id is not None and self.films[existing_id].mtime == mtime:
                    continue
                to_load.append((p, mtime, video_sibling.get(p)))

        # Parse .deng files outside the lock so HTTP requests (/api/library, /api/cover, /api/match) NEVER stall!
        batch: list[tuple[Path, float, int, str, int, array.array, int, bytes]] = []
        BATCH_SIZE = 25

        def commit_batch() -> None:
            nonlocal added
            if not batch:
                return
            with self.lock:
                needs_rebuild = False
                for p, mtime, added_ms, title, bms, hashes, cover_len, cover_bytes in batch:
                    existing_id = self.by_path.get(p)
                    if existing_id is not None:
                        if self.films[existing_id].mtime == mtime:
                            continue
                        self.films.pop(existing_id, None)
                        needs_rebuild = True
                    fid = self.next_id
                    self.next_id += 1
                    digest = self._put_cover_blob_locked(cover_bytes) if cover_bytes else b""
                    film = IndexedFilm(fid, p, mtime, title, bms, hashes, cover_len, digest, added_ms=added_ms)
                    film.meta = film_metadata(film)
                    self.films[fid] = film
                    self.by_path[p] = fid
                    if not needs_rebuild:
                        self._index_film(film)
                    added += 1
                if needs_rebuild:
                    self._rebuild_bands()
                self.total_buckets = sum(f.count for f in self.films.values())
                self.version += 1
            batch.clear()

        for p, mtime, vpath in to_load:
            parsed = load_deng_hashes(p)
            if parsed is None:
                continue
            added_ms = int(mtime * 1000)
            if vpath is not None:
                try:
                    added_ms = int(vpath.stat().st_mtime * 1000)
                except OSError:
                    pass
            title, bms, hashes, cover_len, cover_bytes = parsed
            batch.append((p, mtime, added_ms, title, bms, hashes, cover_len, cover_bytes))
            if len(batch) >= BATCH_SIZE:
                commit_batch()
        commit_batch()
        return added, removed

    def _rebuild_bands(self) -> None:
        self.bands = [defaultdict(list) for _ in range(4)]
        for film in self.films.values():
            self._index_film(film)

    def _index_film(self, film: IndexedFilm) -> None:
        fid_shift = film.film_id << 20
        hs = film.hashes
        b0, b1, b2, b3 = self.bands
        if film.is_sparse:
            # Index every real keyframe anchor (hs[pos] != hs[pos-1]) so sparse ~1 Hz maps get 100% voting recall
            prev = 0
            for pos in range(film.count):
                h = hs[pos]
                if h == 0 or (pos > 0 and h == prev):
                    continue
                prev = h
                entry = fid_shift | pos
                b0[h & 0xFFFF].append(entry)
                b1[(h >> 16) & 0xFFFF].append(entry)
                b2[(h >> 32) & 0xFFFF].append(entry)
                b3[(h >> 48) & 0xFFFF].append(entry)
        else:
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

        q_span = _window_span_bits(q_hashes, lit, 0)
        if q_span < MIN_WINDOW_SPAN_BITS:
            return None, ("<static-query>", 0, 1.0, 0.0, len(lit))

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

            # Stage 2: Exact Hamming verification + decisive margin check (supports both dense 4 Hz and sparse keyframe maps)
            best_film: IndexedFilm | None = None
            best_pos = -1
            best_dist = 1e18
            second_dist = 1e18
            q_len = len(q_hashes)
            lit_n = len(lit)

            for film, pos in candidates:
                hs = film.hashes
                if film.is_sparse:
                    anchors = [j for j in lit if (pos + j == 0 or hs[pos + j] != hs[pos + j - 1])]
                    if len(anchors) < 3:
                        anchors = lit[::4]
                    raw_d = 0
                    for j in anchors:
                        hv = hs[pos + j]
                        best_j = popcount64(hv ^ q_hashes[j])
                        if j > 0:
                            dj = popcount64(hv ^ q_hashes[j - 1])
                            if dj < best_j:
                                best_j = dj
                        if j + 1 < q_len:
                            dj = popcount64(hv ^ q_hashes[j + 1])
                            if dj < best_j:
                                best_j = dj
                        raw_d += best_j
                    d = (raw_d * lit_n) / len(anchors)
                else:
                    d_int = 0
                    for j in lit:
                        d_int += popcount64(hs[pos + j] ^ q_hashes[j])
                        if d_int >= second_dist:
                            break
                    d = float(d_int)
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
            denom = lit_n * 64.0
            bit_err = best_dist / denom
            margin = 1.0 if second_dist >= 1e17 else (second_dist - best_dist) / denom
            diag = (best_film.name, best_pos, bit_err, margin, len(lit))
            max_err = LOCK_MAX_BIT_ERR_LARGE if len(self.films) > 30 else LOCK_MAX_BIT_ERR
            if bit_err < max_err and margin > LOCK_MIN_MARGIN:
                # Reject frozen title cards / static scenes in the matched film (prevents false locks at 1,300+ films)
                f_span = _window_span_bits(best_film.hashes, lit, best_pos)
                if f_span < MIN_WINDOW_SPAN_BITS:
                    return None, (f"{best_film.name} [static-film:{f_span}b]", best_pos, bit_err, margin, len(lit))
                # Verify both halves of the 5 s window independently agree
                mid = lit_n // 2
                if not best_film.is_sparse and mid >= 4:
                    hs = best_film.hashes
                    e1 = sum(popcount64(hs[best_pos + j] ^ q_hashes[j]) for j in lit[:mid]) / (mid * 64.0)
                    e2 = sum(popcount64(hs[best_pos + j] ^ q_hashes[j]) for j in lit[mid:]) / ((lit_n - mid) * 64.0)
                    if e1 >= LOCK_MAX_HALF_BIT_ERR or e2 >= LOCK_MAX_HALF_BIT_ERR:
                        return None, (f"{best_film.name} [half-mismatch:{e1:.2f}/{e2:.2f}]", best_pos, bit_err, margin, len(lit))
                return (best_film, best_pos), diag
            return None, diag


def make_handler(
    index: LibraryIndex,
    *,
    tmdb_env_file: str | None = None,
    ffmpeg_bin: str = "ffmpeg",
    tmdb_opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
):
    tmdb_cache_lock = threading.Lock()
    tmdb_cache: OrderedDict[tuple[str, str, int | None, int | None], tuple[float, bytes, bytes]] = OrderedDict()
    TMDB_CACHE_TTL_SEC = 900.0
    TMDB_CACHE_MAX = 250

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def setup(self):
            self.request.settimeout(15.0)
            super().setup()

        def log_message(self, fmt, *args):
            pass

        def _accepts_gzip(self) -> bool:
            return "gzip" in (self.headers.get("Accept-Encoding") or "").lower()

        def _etag_matches(self, etag: str) -> bool:
            inm = (self.headers.get("If-None-Match") or "").strip()
            if not inm:
                return False
            return inm == etag or etag in [t.strip() for t in inm.split(",")]

        def _safe_write(self, data: bytes) -> None:
            try:
                self.wfile.write(data)
            except (BrokenPipeError, ConnectionResetError, TimeoutError, OSError):
                self.close_connection = True

        def _send_empty(self, status: int, headers: dict[str, str] | None = None) -> None:
            self.send_response(status)
            if headers:
                for k, v in headers.items():
                    self.send_header(k, v)
            if status not in (204, 304):
                self.send_header("Content-Length", "0")
            self.end_headers()

        def _send_bytes(
            self,
            status: int,
            content_type: str,
            raw: bytes,
            *,
            gz: bytes | None = None,
            etag: str | None = None,
            cache_control: str | None = None,
            extra_headers: dict[str, str] | None = None,
        ) -> None:
            if etag and self._etag_matches(etag):
                hdrs: dict[str, str] = {"ETag": etag}
                if cache_control:
                    hdrs["Cache-Control"] = cache_control
                self._send_empty(304, hdrs)
                return
            use_gz = gz is not None and self._accepts_gzip()
            body = gz if use_gz else raw
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            if use_gz:
                self.send_header("Content-Encoding", "gzip")
                self.send_header("Vary", "Accept-Encoding")
            elif gz is not None:
                self.send_header("Vary", "Accept-Encoding")
            if etag:
                self.send_header("ETag", etag)
            if cache_control:
                self.send_header("Cache-Control", cache_control)
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self._safe_write(body)

        def _send_json(self, status: int, obj: object) -> None:
            payload = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
            self._send_bytes(status, "application/json; charset=utf-8", payload)

        def do_GET(self):
            parsed = urllib.parse.urlsplit(self.path)
            path = parsed.path

            if path == "/health":
                with index.lock:
                    self._send_json(200, {
                        "ok": True,
                        "films": len(index.films),
                        "buckets": index.total_buckets,
                        "indexing": index.indexing,
                    })
                return

            if path in ("/", "/posters", "/posters/"):
                self._send_bytes(
                    200,
                    "text/html; charset=utf-8",
                    _POSTER_UI_BYTES,
                    gz=_POSTER_UI_GZIP,
                    etag=_POSTER_UI_ETAG,
                    cache_control="no-cache",
                )
                return

            if path == "/api/library":
                qs = urllib.parse.parse_qs(parsed.query)
                grouped_only = (qs.get("view") or [""])[0] == "groups"
                creds = load_tmdb_creds(tmdb_env_file)
                etag, raw, gz = index.get_library_payload(bool(creds[0] or creds[1]), grouped_only=grouped_only)
                self._send_bytes(
                    200,
                    "application/json; charset=utf-8",
                    raw,
                    gz=gz,
                    etag=etag,
                    cache_control="no-cache",
                )
                return

            if path.startswith("/api/cover/"):
                try:
                    fid = int(path.rsplit("/", 1)[-1])
                except ValueError:
                    self._send_empty(400)
                    return
                qs = urllib.parse.parse_qs(parsed.query)
                req_digest = (qs.get("d") or [""])[0].strip().lower()
                if req_digest:
                    # Content-addressed request: NEVER serve a mismatched film's cover even if film_id changed across restarts!
                    etag = f'"cov-{req_digest}"'
                    cc = "public, max-age=31536000, immutable"
                    if self._etag_matches(etag):
                        self._send_empty(304, {"ETag": etag, "Cache-Control": cc})
                        return
                    cov = index.get_cover_by_digest(req_digest)
                    if not cov:
                        with index.lock:
                            film = index.films.get(fid)
                        if film is not None and film.cover_digest.hex() == req_digest:
                            cov = index.get_cover_bytes(film)
                    if not cov:
                        self._send_empty(404, {"Cache-Control": "no-store"})
                        return
                    self._send_bytes(200, "image/jpeg", cov, etag=etag, cache_control=cc)
                    return
                with index.lock:
                    film = index.films.get(fid)
                    if film is None:
                        self._send_empty(404, {"Cache-Control": "no-store"})
                        return
                    cov_tag = film.cover_digest.hex() if film.cover_digest else f"{film.mtime_ms}-{film.cover_len}"
                    etag = f'"cov-{film.film_id}-{cov_tag}"'
                    has_cov = film.cover_len > 0
                if not has_cov:
                    self._send_empty(404, {"Cache-Control": "no-store"})
                    return
                if self._etag_matches(etag):
                    self._send_empty(304, {"ETag": etag, "Cache-Control": "no-cache"})
                    return
                cov = index.get_cover_bytes(film)
                if not cov:
                    self._send_empty(404, {"Cache-Control": "no-store"})
                    return
                self._send_bytes(200, "image/jpeg", cov, etag=etag, cache_control="no-cache")
                return

            if path == "/api/tmdb/posters":
                qs = urllib.parse.parse_qs(parsed.query)
                fid_str = (qs.get("id") or [""])[0]
                custom_q = (qs.get("q") or [""])[0].strip()
                custom_kind = (qs.get("kind") or [""])[0].strip().lower()
                year: int | None = None
                season: int | None = None
                kind = "movie"
                query = custom_q
                if fid_str.isdigit():
                    with index.lock:
                        film = index.films.get(int(fid_str))
                        meta = dict(film.meta) if film is not None else None
                    if meta is not None:
                        if not query:
                            query = str(meta["query"] or meta["name"])
                        year = meta["year"] if isinstance(meta["year"], int) else None
                        season = meta["season"] if isinstance(meta["season"], int) else None
                        kind = "tv" if meta["category"] == "Serie" else "movie"
                if custom_kind in ("movie", "tv"):
                    kind = custom_kind
                if custom_q:
                    # If user manually typed a custom query, don't over-constrain by old year
                    q_clean, q_yr = _clean_title_for_tmdb(custom_q)
                    query = q_clean or custom_q
                    year = q_yr
                creds = load_tmdb_creds(tmdb_env_file)
                cache_key = (query.strip().lower(), kind, year, season)
                now = time.monotonic()
                hit: tuple[bytes, bytes] | None = None
                if creds[0] or creds[1]:
                    with tmdb_cache_lock:
                        ent = tmdb_cache.get(cache_key)
                        if ent is not None and (now - ent[0]) < TMDB_CACHE_TTL_SEC:
                            tmdb_cache.move_to_end(cache_key)
                            hit = (ent[1], ent[2])
                if hit is not None:
                    self._send_bytes(200, "application/json; charset=utf-8", hit[0], gz=hit[1], cache_control="private, max-age=300")
                    return
                res = tmdb_search_posters(query, kind, year, season, creds, opener=tmdb_opener)
                raw = json.dumps(res, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
                gz = gzip.compress(raw, compresslevel=5)
                if res.get("ok"):
                    with tmdb_cache_lock:
                        tmdb_cache[cache_key] = (now, raw, gz)
                        tmdb_cache.move_to_end(cache_key)
                        while len(tmdb_cache) > TMDB_CACHE_MAX:
                            tmdb_cache.popitem(last=False)
                self._send_bytes(200 if res.get("ok") else 400, "application/json; charset=utf-8", raw, gz=gz, cache_control="private, max-age=300" if res.get("ok") else "no-store")
                return

            self._send_empty(404)

        def do_POST(self):
            parsed = urllib.parse.urlsplit(self.path)
            path = parsed.path
            length = int(self.headers.get("Content-Length", "0"))
            max_body = MAX_UPLOAD_BYTES if path.startswith("/api/cover/") else 65536
            if length > max_body:
                self._send_json(413, {"ok": False, "error": "Datei zu groß (max 8 MB)"})
                return
            body = self.rfile.read(length) if length > 0 else b""

            if path == "/api/reload":
                added, removed = index.refresh()
                self._send_json(200, {"ok": True, "added": added, "removed": removed, "films": len(index.films)})
                return

            if path.startswith("/api/cover/"):
                try:
                    fid = int(path.rsplit("/", 1)[-1])
                    req = json.loads(body.decode("utf-8"))
                except Exception:
                    self._send_json(400, {"ok": False, "error": "Ungültige Anfrage"})
                    return
                with index.lock:
                    film = index.films.get(fid)
                    if film is None:
                        self._send_json(404, {"ok": False, "error": "Film nicht gefunden"})
                        return
                    apply_folder = bool(req.get("apply_folder"))
                    if apply_folder:
                        targets = [f for f in index.films.values() if f.path.parent == film.path.parent]
                    else:
                        targets = [film]

                raw_img = b""
                tmdb_path = str(req.get("tmdb_path") or "").strip()
                image_b64 = str(req.get("image_b64") or "").strip()
                if tmdb_path:
                    if not re.fullmatch(r"/[A-Za-z0-9_.-]+\.(?:jpg|jpeg|png)", tmdb_path, re.IGNORECASE):
                        self._send_json(400, {"ok": False, "error": "Ungültiger TMDB-Poster-Pfad"})
                        return
                    raw_img = _http_get_bytes(f"https://image.tmdb.org/t/p/w500{tmdb_path}", opener=tmdb_opener) or b""
                elif image_b64:
                    try:
                        raw_img = base64.b64decode(image_b64, validate=True)
                    except Exception:
                        self._send_json(400, {"ok": False, "error": "Ungültiges Bild (Base64)"})
                        return
                else:
                    self._send_json(400, {"ok": False, "error": "tmdb_path oder image_b64 erforderlich"})
                    return

                cov_jpeg = resize_poster_to_jpeg(raw_img, ffmpeg_bin=ffmpeg_bin, trust_jpeg=bool(tmdb_path))
                if not cov_jpeg:
                    self._send_json(400, {"ok": False, "error": "Poster konnte nicht geladen/konvertiert werden"})
                    return

                updated = 0
                updated_items: dict[str, int] = {}
                cov_hash = ""
                for t_film in targets:
                    if rewrite_deng_cover(t_film.path, cov_jpeg):
                        try:
                            new_mtime = t_film.path.stat().st_mtime
                        except OSError:
                            new_mtime = time.time()
                        with index.lock:
                            index.update_film_cover_locked(t_film, cov_jpeg, new_mtime)
                            updated_items[str(t_film.film_id)] = t_film.mtime_ms
                            if not cov_hash and t_film.cover_digest:
                                cov_hash = t_film.cover_digest.hex()
                        updated += 1
                self._send_json(200, {"ok": True, "updated": updated, "cover_bytes": len(cov_jpeg), "cover_hash": cov_hash, "updated_items": updated_items})
                return

            if path == "/api/match":
                try:
                    req = json.loads(body.decode("utf-8"))
                    q_hashes = [int(x, 16) for x in req["hashes"]]
                    q_dark = [bool(x) for x in req["dark"]]
                except Exception:
                    self._send_empty(400)
                    return

                res, diag = index.match(q_hashes, q_dark)
                client_ip = self.client_address[0] if self.client_address else "?"
                if res is None:
                    if diag is not None:
                        print(f"[nas-matcher] MISS {client_ip}: best={diag[0]!r} pos={diag[1]} err={diag[2]:.3f} margin={diag[3]:.3f} lit={diag[4]}", flush=True)
                    else:
                        print(f"[nas-matcher] MISS {client_ip}: no candidates (films={len(index.films)})", flush=True)
                    self._send_empty(204)
                    return

                film, pos = res
                print(f"[nas-matcher] MATCH {client_ip}: {film.name!r} pos={pos} err={diag[2]:.3f} margin={diag[3]:.3f} lit={diag[4]}", flush=True)
                try:
                    raw = film.path.read_bytes()
                except OSError:
                    self._send_empty(204)
                    return

                self._send_bytes(
                    200,
                    "application/octet-stream",
                    raw,
                    extra_headers={
                        "X-Match-Pos": str(pos),
                        "X-Film-Name": film.name.encode("latin-1", "replace").decode("latin-1"),
                    },
                )
                return

            self._send_empty(404)

    return Handler


class FastHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def main() -> int:
    ap = argparse.ArgumentParser(description="24/7 LAN Lookahead Matcher Server for XGIMI Dynamic Engine.")
    ap.add_argument("roots", nargs="+", help="Folders to index for .deng files")
    ap.add_argument("--host", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    ap.add_argument("--port", type=int, default=8788, help="HTTP port (default: 8788)")
    ap.add_argument("--refresh-sec", type=int, default=60, help="Periodic refresh interval in seconds (default: 60)")
    args = ap.parse_args()

    index = LibraryIndex([Path(r) for r in args.roots])
    index.indexing = True

    def bg_refresh():
        t0 = time.monotonic()
        try:
            added, _ = index.refresh()
            dt = time.monotonic() - t0
            print(f"[nas-matcher] Indexed {len(index.films)} films ({index.total_buckets} buckets) in {dt:.1f}s (+{added})", flush=True)
        except Exception as e:
            print(f"[nas-matcher] Startup index error: {e}", flush=True)
        finally:
            with index.lock:
                index.indexing = False
                index.version += 1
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

    srv = FastHTTPServer((args.host, args.port), make_handler(index))
    print(f"[nas-matcher] Listening on http://{args.host}:{args.port} (initial indexing running in background)", flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
