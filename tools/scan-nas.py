#!/usr/bin/env python3
"""
NAS Lookahead Scanner for XGIMI Dynamic Engine (v2.0.0-beta.19+).

Scans MKV/MP4/M2TS/AVI movies & TV episodes on your NAS with ffmpeg at 4 Hz (128x72)
and writes compact ~260 KB .deng (DENG2) film lookahead maps WITH embedded JPEG cover art
(automatically picked up from *-poster.jpg, season*-poster.jpg, poster.jpg, or a video frame).

Features:
- madVR-Envy-invariant 64-bit spatial structure hash matching VssLumaCapture.computeSpatialHash()
- Automatic HDR10 (PQ) detection via ffprobe with smooth SDR Gamma 2.4 roll-off estimation
- Fast -skip_frame bidir decoding (100% lock accuracy verified, ~3x faster on 4K Remuxes)
- Smart Blu-ray BDMV handling (scans only the main feature .m2ts, skips tiny menu clips)
- Skips files still being written (mtime < 60s), atomic .tmp -> .deng writes, newest-first order
- Optional parallel workers (--workers), projector upload (--upload), and NAS matcher reload (--notify-matcher)

Zero external Python dependencies (uses only Python 3 stdlib + ffmpeg/ffprobe).
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import math
import os
import re
import shlex
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Callable

MAGIC_V1 = b"DENG1\x00"
MAGIC_V2 = b"DENG2\x00"
COLS = 128
ROWS = 72
FRAME_BYTES = COLS * ROWS * 3
BUCKET_MS = 250
HIGHLIGHTS = 0.0006
VIDEO_EXTS = {".mkv", ".mp4", ".m2ts", ".ts", ".mov", ".avi", ".webm"}
MIN_VIDEO_BYTES = 50 * 1024 * 1024  # 50 MB minimum (skip trailers/samples/BDMV menu clips)
MIN_AGE_SECONDS = 60                # skip files currently being copied to the NAS
MAX_COVER_BYTES = 200 * 1024

LIGHT_LUT = [(i / 255.0) ** 2.4 for i in range(256)]


def build_pq_to_sdr_lut(target_nits: float = 100.0) -> list[int]:
    m1 = 2610.0 / 16384.0
    m2 = 2523.0 / 32.0
    c1 = 3424.0 / 4096.0
    c2 = 2413.0 / 128.0
    c3 = 2392.0 / 128.0
    lut = [0] * 256
    for i in range(256):
        v = i / 255.0
        vp = v ** (1.0 / m2)
        num = max(0.0, vp - c1)
        den = c2 - c3 * vp
        nits = 10000.0 * ((num / den) ** (1.0 / m1)) if den > 1e-9 else 10000.0
        rel = nits / max(20.0, target_nits)
        sdr_lin = rel / (1.0 + rel * 0.55) if rel > 0.5 else rel * (1.0 / 1.275)
        sdr_lin = max(0.0, min(1.0, sdr_lin))
        lut[i] = min(255, max(0, int(round((sdr_lin ** (1.0 / 2.4)) * 255.0))))
    return lut


def probe_video_info(path: Path, ffprobe_bin: str) -> tuple[str, float]:
    """Returns (color_transfer, duration_sec)."""
    try:
        out = subprocess.check_output(
            [
                ffprobe_bin, "-v", "error",
                "-select_streams", "v:0",
                "-show_entries", "stream=color_transfer:format=duration",
                "-of", "json",
                str(path),
            ],
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=30,
        )
        info = json.loads(out)
        streams = info.get("streams") or []
        transfer = (streams[0].get("color_transfer") or "").strip().lower() if streams else ""
        dur = float((info.get("format") or {}).get("duration") or 0.0)
        return transfer, dur
    except Exception:
        return "", 0.0


def find_cover_image(vid: Path, title_dir: Path) -> Path | None:
    """Finds existing Kodi/Zidoo/TMM poster art next to a movie or TV episode."""
    stem = vid.stem
    parent = vid.parent
    candidates: list[Path] = [
        parent / f"{stem}-poster.jpg",
        parent / f"{stem}-poster.jpeg",
        parent / f"{stem}-poster.png",
        parent / f"{stem}.jpg",
        parent / f"{stem}-thumb.jpg",
        title_dir / f"{title_dir.name}-poster.jpg",
    ]
    # TV series season poster (e.g. Staffel 1 -> season1-poster.jpg / season01-poster.jpg)
    m = re.search(r"(?:staffel|season)\s*0*(\d+)", parent.name, re.IGNORECASE)
    if m:
        num = int(m.group(1))
        for base_dir in (parent, parent.parent):
            candidates.extend([
                base_dir / f"season{num}-poster.jpg",
                base_dir / f"season{num:02d}-poster.jpg",
                base_dir / f"season{num}-poster.png",
            ])
    for base_dir in (parent, title_dir, parent.parent):
        for fn in ("poster.jpg", "poster.jpeg", "poster.png", "folder.jpg", "cover.jpg"):
            candidates.append(base_dir / fn)

    seen: set[Path] = set()
    for cand in candidates:
        if cand in seen:
            continue
        seen.add(cand)
        if cand.is_file() and cand.stat().st_size > 1024:
            return cand
    return None


_TMDB_CACHE_LOCK = threading.Lock()
_TMDB_CACHE: dict[tuple[str, str, int | None, int | None, str], bytes] = {}


def parse_simple_env_file(path: Path) -> dict[str, str]:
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
            if not key:
                continue
            if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
                val = val[1:-1]
            out[key] = val
    except OSError:
        return {}
    return out


def load_tmdb_credentials(env_file: str | None = None) -> tuple[str, str]:
    """Returns (read_token, api_key) from env vars or env file without ever printing secrets."""
    read_token = os.environ.get("TMDB_READ_TOKEN", "").strip()
    api_key = os.environ.get("TMDB_API_KEY", "").strip()
    if read_token or api_key:
        return read_token, api_key

    candidates: list[Path] = []
    if env_file:
        candidates.append(Path(env_file))
    if os.environ.get("DENG_NOTIFY_ENV"):
        candidates.append(Path(os.environ["DENG_NOTIFY_ENV"]))
    candidates.extend([
        Path.home() / ".config" / "deng-scanner" / "notify.env",
        Path("/config/notify.env"),
    ])
    for cand in candidates:
        cfg = parse_simple_env_file(cand)
        rt = cfg.get("TMDB_READ_TOKEN", "").strip()
        ak = cfg.get("TMDB_API_KEY", "").strip()
        if rt or ak:
            return rt, ak
    return "", ""


def _clean_media_title(raw: str) -> tuple[str, int | None]:
    text = raw.strip()
    year: int | None = None
    m_paren = re.search(r"\(((?:19|20)\d{2})\)", text)
    if m_paren:
        year = int(m_paren.group(1))
        text = text[: m_paren.start()] + " " + text[m_paren.end() :]
    else:
        m_yr = re.search(r"(?:^|[\s._-])((?:19|20)\d{2})(?:[\s._-]|$)", text)
        if m_yr:
            year = int(m_yr.group(1))
            text = text[: m_yr.start()]
    # Strip trailing episode markers / common release tags
    text = re.split(
        r"(?i)(?:^|[\s._-])(?:S\d{1,2}E\d{1,2}|2160p|1080p|720p|4K|UHD|REMUX|BLURAY|BDRIP|WEB[-._ ]?DL|WEBRIP|HDR10\+?|HDR|DV|DOLBY|GERMAN|ENGLISH|DL|MULTI|X265|X264|H\.?265|H\.?264|HEVC|AVC|ATMOS|DTS|TRUEHD|EAC3|AC3|EXTENDED|DIRECTORS\.?CUT|UNCUT|REMASTERED|PROPER|REPACK)\b",
        text,
        maxsplit=1,
    )[0]
    text = re.sub(r"[._]+", " ", text)
    text = re.sub(r"\s*[-–—]+\s*$", "", text)
    text = re.sub(r"\s+", " ", text).strip(" -_")
    return text, year


def parse_media_query(vid: Path, title_dir: Path) -> tuple[str, str, int | None, int | None]:
    """Returns (kind ['movie'|'tv'], query, year, season_num)."""
    norm = str(vid).replace("\\", "/").lower()
    is_tv = any(seg in norm for seg in ("/serien/", "/series/", "/tv/"))
    parent = vid.parent
    if is_tv:
        season: int | None = None
        m_dir = re.match(r"^(?:staffel|season)\s*0*(\d+)", parent.name, re.IGNORECASE)
        if m_dir:
            season = int(m_dir.group(1))
            raw_show = parent.parent.name
        else:
            raw_show = parent.name
            m_ep = re.search(r"S0*(\d{1,2})E\d{1,2}", vid.stem, re.IGNORECASE)
            if m_ep:
                season = int(m_ep.group(1))
        query, year = _clean_media_title(raw_show)
        return "tv", query, year, season

    raw_movie = title_dir.name if vid.suffix.lower() == ".m2ts" else vid.stem
    query, year = _clean_media_title(raw_movie)
    return "movie", query, year, None


def _tmdb_get(
    url: str,
    read_token: str,
    timeout: float = 10.0,
    max_bytes: int = 2 * 1024 * 1024,
    opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
) -> bytes | None:
    headers = {"Accept": "application/json", "User-Agent": "XgimiDynamicEngine/2.0"}
    if read_token and "api.themoviedb.org" in url:
        headers["Authorization"] = f"Bearer {read_token}"
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        if opener is not None:
            status, body = opener(req, timeout)
        else:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                status = int(resp.status)
                body = resp.read(max_bytes)
        if 200 <= status < 300:
            return body
    except Exception:
        return None
    return None


def fetch_tmdb_poster(
    vid: Path,
    title_dir: Path,
    creds: tuple[str, str],
    *,
    lang: str = "de-DE",
    api_base: str = "https://api.themoviedb.org/3",
    img_base: str = "https://image.tmdb.org/t/p/w500",
    opener: Callable[[urllib.request.Request, float], tuple[int, bytes]] | None = None,
) -> bytes:
    """Fetches movie or TV season/show poster bytes from TMDB with in-memory caching."""
    read_token, api_key = creds
    if not read_token and not api_key:
        return b""
    kind, query, year, season = parse_media_query(vid, title_dir)
    if not query:
        return b""

    cache_key = (kind, query.lower(), year, season, lang)
    with _TMDB_CACHE_LOCK:
        cached = _TMDB_CACHE.get(cache_key)
    if cached is not None:
        return cached

    def api_json(endpoint: str, params: dict[str, str]) -> dict | None:
        q = dict(params)
        if not read_token and api_key:
            q["api_key"] = api_key
        url = f"{api_base.rstrip('/')}/{endpoint.lstrip('/')}?{urllib.parse.urlencode(q)}"
        raw = _tmdb_get(url, read_token, opener=opener)
        if not raw:
            return None
        try:
            data = json.loads(raw.decode("utf-8", errors="replace"))
            return data if isinstance(data, dict) else None
        except Exception:
            return None

    poster_path = ""
    if kind == "tv":
        results = []
        for try_lang in (lang, "en-US") if lang != "en-US" else ("en-US",):
            for try_year in (year, None) if year else (None,):
                params = {"query": query, "language": try_lang}
                if try_year:
                    params["first_air_date_year"] = str(try_year)
                data = api_json("search/tv", params)
                results = (data or {}).get("results") or []
                if results:
                    break
            if results:
                break
        if results:
            top = results[0]
            tv_id = top.get("id")
            show_poster = str(top.get("poster_path") or "")
            if tv_id is not None and season is not None:
                for try_lang in (lang, "en-US") if lang != "en-US" else ("en-US",):
                    sdata = api_json(f"tv/{tv_id}/season/{season}", {"language": try_lang})
                    sp = str((sdata or {}).get("poster_path") or "")
                    if sp:
                        poster_path = sp
                        break
            if not poster_path:
                poster_path = show_poster
    else:
        results = []
        for try_lang in (lang, "en-US") if lang != "en-US" else ("en-US",):
            for try_year in (year, None) if year else (None,):
                params = {"query": query, "language": try_lang}
                if try_year:
                    params["year"] = str(try_year)
                data = api_json("search/movie", params)
                results = (data or {}).get("results") or []
                if results:
                    break
            if results:
                break
        if results:
            for item in results:
                pp = str(item.get("poster_path") or "")
                if pp:
                    poster_path = pp
                    break

    img_bytes = b""
    if poster_path:
        img_url = f"{img_base.rstrip('/')}/{poster_path.lstrip('/')}"
        downloaded = _tmdb_get(img_url, "", opener=opener)
        if downloaded and len(downloaded) > 500:
            img_bytes = downloaded

    with _TMDB_CACHE_LOCK:
        _TMDB_CACHE[cache_key] = img_bytes
    return img_bytes


def resize_cover_bytes(raw_img: bytes, ffmpeg_bin: str) -> bytes:
    """Resizes raw image bytes in memory via ffmpeg pipe to a crisp 500px-wide JPEG (~45-75 KB)."""
    if not raw_img:
        return b""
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
    # If ffmpeg couldn't resize (e.g. mock binary in tests), accept raw JPEG directly if compact
    if raw_img.startswith(b"\xff\xd8") and 500 < len(raw_img) <= MAX_COVER_BYTES:
        return raw_img
    return b""


def rewrite_deng_cover(deng_path: Path, cover_jpeg: bytes) -> bool:
    """Rewrites only the embedded cover art in an existing DENG1/DENG2 file, keeping all buckets byte-identical."""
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


def build_cover_jpeg(
    vid: Path,
    title_dir: Path,
    duration_sec: float,
    ffmpeg_bin: str,
    *,
    tmdb_creds: tuple[str, str] = ("", ""),
    tmdb_lang: str = "de-DE",
    prefer_tmdb: bool = False,
) -> bytes:
    """Builds compact cover JPEG from local poster, TMDB API (no local .jpg left behind), or video frame fallback."""
    def _local_poster() -> bytes:
        poster = find_cover_image(vid, title_dir)
        if poster is None:
            return b""
        cmd = [
            ffmpeg_bin, "-v", "error", "-y",
            "-i", str(poster),
            "-vf", "scale='min(500,iw)':-2",
            "-frames:v", "1",
            "-q:v", "3",
            "-f", "image2pipe", "-vcodec", "mjpeg",
            "pipe:1",
        ]
        try:
            res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15)
            if res.returncode == 0 and 500 < len(res.stdout) <= MAX_COVER_BYTES:
                return res.stdout
        except Exception:
            pass
        return b""

    def _tmdb_poster() -> bytes:
        raw = fetch_tmdb_poster(vid, title_dir, tmdb_creds, lang=tmdb_lang)
        return resize_cover_bytes(raw, ffmpeg_bin) if raw else b""

    sources = (_tmdb_poster, _local_poster) if prefer_tmdb else (_local_poster, _tmdb_poster)
    for fn in sources:
        cov = fn()
        if cov:
            return cov

    # Fallback: grab a clean frame at ~20% into the video
    seek = max(10.0, min(600.0, duration_sec * 0.20 if duration_sec > 0 else 60.0))
    cmd = [
        ffmpeg_bin, "-v", "error", "-y",
        "-ss", f"{seek:.1f}",
        "-an", "-sn", "-dn",
        "-i", str(vid),
        "-vf", "scale=240:-2",
        "-frames:v", "1",
        "-q:v", "6",
        "-f", "image2pipe", "-vcodec", "mjpeg",
        "pipe:1",
    ]
    try:
        res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=20)
        if res.returncode == 0 and 500 < len(res.stdout) <= MAX_COVER_BYTES:
            return res.stdout
    except Exception:
        pass
    return b""


def compute_spatial_hash(luma: list[int], row_start: int, row_end: int, col_start: int, col_end: int) -> int:
    rows = max(1, row_end - row_start)
    cols = max(1, col_end - col_start)
    blk = [0.0] * 48
    for br in range(6):
        r0 = row_start + (br * rows) // 6
        r1 = min(row_end, max(r0 + 1, row_start + ((br + 1) * rows) // 6))
        for bc in range(8):
            c0 = col_start + (bc * cols) // 8
            c1 = min(col_end, max(c0 + 1, col_start + ((bc + 1) * cols) // 8))
            s = 0
            cnt = 0
            for r in range(r0, r1):
                base = r * COLS
                for c in range(c0, c1):
                    s += luma[base + c]
                    cnt += 1
            blk[br * 8 + bc] = s / cnt if cnt > 0 else 0.0

    bits = 0
    bit = 0
    for r in range(6):
        row_off = r * 8
        for c in range(7):
            if blk[row_off + c] > blk[row_off + c + 1]:
                bits |= 1 << bit
            bit += 1
    for r in range(5):
        if bit >= 64:
            break
        step = 2 if r < 3 else 1
        row_off = r * 8
        next_off = (r + 1) * 8
        for c in range(0, 8, step):
            if bit >= 64:
                break
            if blk[row_off + c] > blk[next_off + c]:
                bits |= 1 << bit
            bit += 1
    return bits


def analyze_frame(frame: bytes, pq_lut: list[int] | None, state: dict) -> tuple[int, int, int]:
    """Returns (hash64, needCode 0..255, aplSqrt 0..255) matching VssLumaCapture.java."""
    luma = [0] * (COLS * ROWS)
    peak_rgb = [0] * (COLS * ROWS)
    row_max = [0] * ROWS
    row_lit = [0] * ROWS
    row_outer = [0] * ROWS
    col_max = [0] * COLS
    col_lit = [0] * COLS
    grid_max_rgb = 0

    idx = 0
    for row in range(ROWS):
        r_max = 0
        r_lit = 0
        r_outer = 0
        base = row * COLS
        for col in range(COLS):
            r = frame[idx]
            g = frame[idx + 1]
            b = frame[idx + 2]
            idx += 3
            if pq_lut is not None:
                r = pq_lut[r]
                g = pq_lut[g]
                b = pq_lut[b]
            y = (54 * r + 183 * g + 19 * b) >> 8
            px_max = r if r >= g and r >= b else (g if g >= b else b)
            g_idx = base + col
            luma[g_idx] = y
            peak_rgb[g_idx] = px_max
            if y > r_max:
                r_max = y
            if y > 20:
                r_lit += 1
            if (col < 26 or col >= COLS - 26) and y > r_outer:
                r_outer = y
            if y > col_max[col]:
                col_max[col] = y
            if y > 20:
                col_lit[col] += 1
            if px_max > grid_max_rgb:
                grid_max_rgb = px_max
        row_max[row] = r_max
        row_lit[row] = r_lit
        row_outer[row] = r_outer

    detected_rows = 0
    for i in range(13):
        bi = ROWS - 1 - i
        top_black = row_max[i] <= 18 or (row_outer[i] <= 18 and row_lit[i] <= 28)
        bot_black = row_max[bi] <= 18 or (row_outer[bi] <= 18 and row_lit[bi] <= 28)
        if top_black and bot_black:
            detected_rows = i + 1
        else:
            break
    releasing = detected_rows < state["lb_rows"]
    if releasing or grid_max_rgb > 28:
        if detected_rows == state["lb_cand"]:
            state["lb_cnt"] = min(8, state["lb_cnt"] + 1)
            if state["lb_cnt"] >= (3 if releasing else 5):
                state["lb_rows"] = detected_rows
        else:
            state["lb_cand"] = detected_rows
            state["lb_cnt"] = 1

    detected_cols = 0
    for i in range(22):
        ri = COLS - 1 - i
        if (col_max[i] <= 18 or col_lit[i] <= 2) and (col_max[ri] <= 18 or col_lit[ri] <= 2):
            detected_cols = i + 1
        else:
            break
    rel_col = detected_cols < state["pb_cols"]
    if rel_col or grid_max_rgb > 28:
        if detected_cols == state["pb_cand"]:
            state["pb_cnt"] = min(8, state["pb_cnt"] + 1)
            if state["pb_cnt"] >= (3 if rel_col else 5):
                state["pb_cols"] = detected_cols
        else:
            state["pb_cand"] = detected_cols
            state["pb_cnt"] = 1

    top_crop = state["lb_rows"]
    bot_crop = state["lb_rows"]
    col_start = state["pb_cols"]
    col_end = max(col_start + 16, COLS - state["pb_cols"])
    sub_rows = (ROWS * 14) // 100
    ebl_start = top_crop
    ebl_end = max(ebl_start + 4, ROWS - max(bot_crop, sub_rows))

    if bot_crop == 0 and sub_rows > 0 and ebl_end < ROWS:
        band_total = (ROWS - ebl_end) * (col_end - col_start)
        band_lit = 0
        for row in range(ebl_end, ROWS):
            base = row * COLS
            for col in range(col_start, col_end):
                if luma[base + col] > 48:
                    band_lit += 1
        if band_total > 0:
            thresh = 18 if state["unmasked"] else 24
            state["unmasked"] = (band_lit * 100) > (band_total * thresh)
            if state["unmasked"]:
                ebl_end = ROWS
    else:
        state["unmasked"] = False

    peaks = [0] * 256
    lin_sum = 0.0
    sample_count = 0
    for row in range(ebl_start, ebl_end):
        base = row * COLS
        for col in range(col_start, col_end):
            g_idx = base + col
            lin_sum += LIGHT_LUT[luma[g_idx]]
            peaks[peak_rgb[g_idx]] += 1
            sample_count += 1

    if sample_count <= 0:
        return 0, 0, 0

    h64 = compute_spatial_hash(luma, ebl_start, ebl_end, col_start, col_end)

    missing = 0.0
    up_to = 0.0
    brighter = 0
    for code in range(254, -1, -1):
        brighter += peaks[code + 1]
        more = brighter * (LIGHT_LUT[code + 1] - LIGHT_LUT[code]) / sample_count
        if missing <= HIGHLIGHTS < missing + more:
            up_to = code + 1 - (HIGHLIGHTS - missing) / more
            break
        missing += more

    need_code = max(0, min(255, int(round(up_to))))
    apl = max(0.0, min(1.0, lin_sum / sample_count))
    apl_sqrt = max(0, min(255, int(round(math.sqrt(apl) * 255.0))))
    return h64, need_code, apl_sqrt


def encode_deng(title: str, records: list[tuple[int, int, int]], cover_jpeg: bytes = b"") -> bytes:
    title_bytes = title.strip().encode("utf-8")[:256]
    if cover_jpeg:
        header = (
            MAGIC_V2
            + struct.pack(">H", len(title_bytes))
            + title_bytes
            + struct.pack(">HII", BUCKET_MS, len(records), len(cover_jpeg))
            + cover_jpeg
        )
    else:
        header = MAGIC_V1 + struct.pack(">H", len(title_bytes)) + title_bytes + struct.pack(">HI", BUCKET_MS, len(records))
    body = bytearray(len(records) * 10)
    off = 0
    for h64, need_code, apl_sqrt in records:
        struct.pack_into(">QBB", body, off, h64 & 0xFFFFFFFFFFFFFFFF, need_code & 0xFF, apl_sqrt & 0xFF)
        off += 10
    return header + bytes(body)


def scan_movie(
    src: Path,
    title: str,
    title_dir: Path,
    target_nits: float,
    ffmpeg_bin: str,
    ffprobe_bin: str,
    fast_bidir: bool,
    *,
    tmdb_creds: tuple[str, str] = ("", ""),
    tmdb_lang: str = "de-DE",
    prefer_tmdb: bool = False,
) -> tuple[str, bytes, bool, bool]:
    transfer, duration_sec = probe_video_info(src, ffprobe_bin)
    is_pq = transfer == "smpte2084"
    pq_lut = build_pq_to_sdr_lut(target_nits) if is_pq else None
    cover_jpeg = build_cover_jpeg(
        src, title_dir, duration_sec, ffmpeg_bin,
        tmdb_creds=tmdb_creds, tmdb_lang=tmdb_lang, prefer_tmdb=prefer_tmdb,
    )

    cmd = [ffmpeg_bin, "-v", "error"]
    if fast_bidir:
        cmd += ["-skip_frame", "noref"]
    cmd += [
        "-an", "-sn", "-dn",
        "-i", str(src),
        "-vf", f"fps={1000 // BUCKET_MS},scale={COLS}:{ROWS}:flags=fast_bilinear",
        "-pix_fmt", "rgb24",
        "-f", "rawvideo",
        "pipe:1",
    ]
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdout is not None
    state = {"lb_rows": 0, "lb_cand": 0, "lb_cnt": 0, "pb_cols": 0, "pb_cand": 0, "pb_cnt": 0, "unmasked": False}
    records: list[tuple[int, int, int]] = []
    while True:
        chunk = proc.stdout.read(FRAME_BYTES)
        if len(chunk) < FRAME_BYTES:
            break
        records.append(analyze_frame(chunk, pq_lut, state))
    proc.stdout.close()
    err = proc.stderr.read().decode("utf-8", errors="replace").strip() if proc.stderr else ""
    rc = proc.wait()
    if rc != 0 and len(records) < 40:
        # Retry once without -skip_frame bidir in case of exotic codec
        if fast_bidir:
            return scan_movie(
                src, title, title_dir, target_nits, ffmpeg_bin, ffprobe_bin, False,
                tmdb_creds=tmdb_creds, tmdb_lang=tmdb_lang, prefer_tmdb=prefer_tmdb,
            )
        raise RuntimeError(f"ffmpeg failed ({rc}): {err[:200]}")
    if len(records) < 40:
        raise RuntimeError(f"video too short ({len(records) * BUCKET_MS / 1000:.1f} s, need >= 10 s)")
    return title, encode_deng(title, records, cover_jpeg), is_pq, bool(cover_jpeg)


def collect_scan_jobs(roots: list[Path], out_dir: Path | None, min_bytes: int, min_age: int) -> list[tuple[Path, Path, str, Path, float]]:
    """
    Returns list of (video_path, dst_deng_path, title, cover_search_dir, mtime).
    Handles regular MKV/MP4/AVI files AND Blu-ray BDMV folders cleanly.
    """
    jobs: list[tuple[Path, Path, str, Path, float]] = []
    now = time.time()

    for root in roots:
        if root.is_file():
            dst = (out_dir / (root.stem + ".deng")) if out_dir else root.with_suffix(".deng")
            jobs.append((root, dst, root.stem, root.parent, root.stat().st_mtime))
            continue

        for dirpath, dirnames, filenames in os.walk(root):
            # Skip hidden, Synology metadata, recycle bins, and extras
            dirnames[:] = [
                d for d in sorted(dirnames)
                if not d.startswith(".") and not d.startswith("#") and d not in ("@eaDir", "CERTIFICATE", "Extras", "Featurettes")
            ]
            dp = Path(dirpath)

            # Blu-ray BDMV disc folder: pick ONLY the largest main feature .m2ts
            if "BDMV" in dirnames:
                dirnames.remove("BDMV")
                stream_dir = dp / "BDMV" / "STREAM"
                if stream_dir.is_dir():
                    best_m2ts: Path | None = None
                    best_sz = 0
                    for m2 in stream_dir.glob("*.m2ts"):
                        try:
                            st = m2.stat()
                            if st.st_size > best_sz and st.st_size >= 1024 * 1024 * 1024:
                                best_sz = st.st_size
                                best_m2ts = m2
                        except OSError:
                            pass
                    if best_m2ts is not None:
                        st = best_m2ts.stat()
                        if min_age <= 0 or (now - st.st_mtime) >= min_age:
                            title = dp.name
                            dst = (out_dir / (title + ".deng")) if out_dir else (dp / (title + ".deng"))
                            jobs.append((best_m2ts, dst, title, dp, st.st_mtime))
                continue

            for fn in sorted(filenames):
                if fn.startswith(".") or "sample" in fn.lower():
                    continue
                p = dp / fn
                if p.suffix.lower() not in VIDEO_EXTS:
                    continue
                try:
                    st = p.stat()
                except OSError:
                    continue
                if st.st_size < min_bytes:
                    continue
                if min_age > 0 and (now - st.st_mtime) < min_age:
                    continue
                dst = (out_dir / (p.stem + ".deng")) if out_dir else p.with_suffix(".deng")
                jobs.append((p, dst, p.stem, dp, st.st_mtime))

    return jobs


def login_if_needed(base_url: str, pin: str | None) -> str | None:
    if not pin:
        return None
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/login",
        data=json.dumps({"pin": pin}).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        data = json.loads(resp.read().decode("utf-8"))
        return data.get("token")


def upload_deng(base_url: str, token: str | None, filename: str, payload: bytes) -> None:
    headers = {"Content-Type": "application/octet-stream", "X-Film-Name": filename}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/lookahead",
        data=payload,
        headers=headers,
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        if resp.status != 200:
            raise RuntimeError(f"HTTP {resp.status}")


def notify_matcher(matcher_url: str) -> None:
    try:
        req = urllib.request.Request(f"{matcher_url.rstrip('/')}/api/reload", data=b"{}", method="POST")
        with urllib.request.urlopen(req, timeout=5):
            pass
    except Exception:
        pass


def find_fast_bin(explicit: str | None) -> str | None:
    if explicit:
        return explicit if os.path.isfile(explicit) and os.access(explicit, os.X_OK) else None
    candidates = [
        Path(__file__).resolve().parent / "deng-fast",
        Path.home() / ".local" / "share" / "xgimi-deng" / "deng-fast",
    ]
    for c in candidates:
        if c.is_file() and os.access(c, os.X_OK):
            return str(c)
    found = shutil.which("deng-fast")
    return found


def scan_movie_fast(
    fast_bin: str,
    src: Path,
    dst: Path,
    title: str,
    title_dir: Path,
    target_nits: float,
    threads: int,
    full_decode: bool,
    ffmpeg_bin: str,
    ffprobe_bin: str,
    *,
    tmdb_creds: tuple[str, str] = ("", ""),
    tmdb_lang: str = "de-DE",
    prefer_tmdb: bool = False,
) -> tuple[bool, bool, int, str]:
    """Runs native C deng-fast (VideoToolbox HW + multi-threaded C) and embeds cover art."""
    _, duration_sec = probe_video_info(src, ffprobe_bin)
    cover_jpeg = build_cover_jpeg(
        src, title_dir, duration_sec, ffmpeg_bin,
        tmdb_creds=tmdb_creds, tmdb_lang=tmdb_lang, prefer_tmdb=prefer_tmdb,
    )
    tmp_cover: Path | None = None
    try:
        cmd = [fast_bin, str(src), str(dst), title]
        if cover_jpeg:
            fd, tname = tempfile.mkstemp(prefix="deng_cov_", suffix=".jpg")
            os.close(fd)
            tmp_cover = Path(tname)
            tmp_cover.write_bytes(cover_jpeg)
            cmd.append(str(tmp_cover))
        cmd += ["--target-nits", f"{target_nits:.1f}", "--threads", str(max(1, threads))]
        if full_decode:
            cmd += ["--mode", "full"]
        res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if res.returncode != 0 or not dst.is_file():
            err = (res.stderr or res.stdout or "").strip()
            raise RuntimeError(f"deng-fast failed ({res.returncode}): {err[:220]}")
        out = res.stdout.strip()
        is_pq = "pq=1" in out
        has_cover = bool(cover_jpeg) and ("cover=0" not in out)
        m_hw = re.search(r"\bhw=(\w+)", out)
        hw_tag = m_hw.group(1) if m_hw else "fast"
        return is_pq, has_cover, dst.stat().st_size, hw_tag
    finally:
        if tmp_cover is not None:
            try:
                tmp_cover.unlink()
            except OSError:
                pass


def safe_host_tag() -> str:
    raw = socket.gethostname().split(".")[0] or "host"
    return re.sub(r"[^A-Za-z0-9_-]+", "_", raw)[:24]


def is_fresh_lock(lock_path: Path, stale_sec: int) -> bool:
    try:
        st = lock_path.stat()
        return (time.time() - st.st_mtime) < stale_sec
    except OSError:
        return False


def acquire_deng_lock(dst: Path, stale_sec: int, host_tag: str) -> Path | None:
    """Atomically claims <dst>.lock using O_CREAT|O_EXCL so Mac and NAS never scan the same video."""
    lock_path = dst.with_suffix(".deng.lock")
    payload = f"{host_tag}:{os.getpid()}:{int(time.time())}\n".encode("utf-8")
    for attempt in range(2):
        try:
            fd = os.open(str(lock_path), os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o644)
            try:
                os.write(fd, payload)
            finally:
                os.close(fd)
            return lock_path
        except FileExistsError:
            if attempt == 0 and not is_fresh_lock(lock_path, stale_sec):
                try:
                    lock_path.unlink()
                    continue
                except OSError:
                    return None
            return None
        except OSError:
            return None
    return None


def release_deng_lock(lock_path: Path | None) -> None:
    if lock_path is None:
        return
    try:
        lock_path.unlink()
    except OSError:
        pass


def main() -> int:
    ap = argparse.ArgumentParser(description="Scan NAS movies/series into compact .deng (v2 + Cover Art) lookahead maps.")
    ap.add_argument("sources", nargs="+", help="One or more movie files or folders (e.g. /Volumes/Media/Filme /Volumes/Media/Serien)")
    ap.add_argument("--out", help="Output folder for .deng files (defaults next to each video)")
    ap.add_argument("--upload", help="Projector web UI URL, e.g. http://192.168.1.50:8787")
    ap.add_argument("--pin", help="Web UI PIN (if enabled)")
    ap.add_argument("--notify-matcher", help="Optional NAS matcher URL to ping /api/reload when new maps are created")
    ap.add_argument("--target-nits", type=float, default=160.0, help="Target SDR reference nits for HDR10 PQ roll-off (default: 160)")
    ap.add_argument("--workers", type=int, default=0, help="Parallel file workers (default: 1 with deng-fast, 2 with Python fallback)")
    ap.add_argument("--threads", type=int, default=4, help="Parallel chunk threads inside deng-fast (default: 4)")
    ap.add_argument("--fast-bin", help="Path to native C deng-fast binary (auto-detected if omitted)")
    ap.add_argument("--no-fast", action="store_true", help="Disable native C deng-fast and use pure Python fallback")
    ap.add_argument("--newest-first", action="store_true", help="Scan newest files first")
    ap.add_argument("--oldest-first", action="store_true", help="Scan oldest files first (opposite order to --newest-first)")
    ap.add_argument("--lock-stale-sec", type=int, default=7200, help="Stale .deng.lock age in seconds before reclaiming (default: 7200)")
    ap.add_argument("--max-files", type=int, default=0, help="Stop after scanning at most N new files (0 = unlimited)")
    ap.add_argument("--min-mb", type=int, default=50, help="Minimum video file size in MB (default: 50, 0 for tiny test clips)")
    ap.add_argument("--min-age", type=int, default=MIN_AGE_SECONDS, help="Minimum file age in seconds before scanning (default: 60)")
    ap.add_argument("--full-decode", action="store_true", help="Decode all frames instead of -skip_frame noref")
    ap.add_argument("--ffmpeg", default="ffmpeg", help="Path to ffmpeg binary")
    ap.add_argument("--ffprobe", default="ffprobe", help="Path to ffprobe binary")
    ap.add_argument("--force", action="store_true", help="Re-scan even if .deng already exists")
    ap.add_argument("--error-report", help="Write failed items (one per line) to this file if any errors occur")
    ap.add_argument("--event-log", help="Write per-file JSONL events (ok/fail, category, title, detail) for notifications")
    ap.add_argument("--on-event-cmd", help="Optional command executed per finished/failed file (receives one JSONL event on stdin)")
    ap.add_argument("--skip-failed", help="Optional JSON ledger of failed files (skipped while size+mtime stay unchanged)")
    ap.add_argument("--tmdb-env-file", help="Optional env file containing TMDB_READ_TOKEN or TMDB_API_KEY (never logged)")
    ap.add_argument("--tmdb-lang", default=os.environ.get("TMDB_LANG", "de-DE"), help="Preferred TMDB poster language (default: de-DE)")
    ap.add_argument("--prefer-tmdb", action="store_true", help="Prefer TMDB poster over local poster files next to videos")
    ap.add_argument("--refresh-covers", action="store_true", help="Update only embedded cover art in existing .deng files from TMDB without re-scanning videos")
    args = ap.parse_args()

    tmdb_creds = load_tmdb_credentials(args.tmdb_env_file)
    fast_bin = None if args.no_fast else find_fast_bin(args.fast_bin)
    workers = args.workers if args.workers > 0 else (1 if fast_bin else 2)

    roots = [Path(s) for s in args.sources]
    missing_roots = [str(r) for r in roots if not r.exists()]
    if missing_roots:
        msg = f"Path(s) not found: {', '.join(missing_roots)}"
        print(f"Error: {msg}", file=sys.stderr)
        if args.error_report:
            Path(args.error_report).write_text(msg + "\n", encoding="utf-8")
        return 2

    out_dir = Path(args.out) if args.out else None
    if out_dir:
        out_dir.mkdir(parents=True, exist_ok=True)

    failed_db_path = Path(args.skip_failed) if args.skip_failed else None
    failed_db: dict[str, dict[str, object]] = {}
    if failed_db_path and failed_db_path.is_file():
        try:
            loaded = json.loads(failed_db_path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                failed_db = loaded
        except Exception:
            failed_db = {}

    def save_failed_db() -> None:
        if not failed_db_path:
            return
        failed_db_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = failed_db_path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(failed_db, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        os.replace(tmp, failed_db_path)

    def file_sig(p: Path) -> tuple[int, int]:
        try:
            st = p.stat()
            return int(st.st_size), int(st.st_mtime)
        except OSError:
            return -1, -1

    all_jobs = collect_scan_jobs(roots, out_dir, args.min_mb * 1024 * 1024, args.min_age)
    if args.newest_first:
        all_jobs.sort(key=lambda j: j[4], reverse=True)
    elif args.oldest_first:
        all_jobs.sort(key=lambda j: j[4], reverse=False)

    if args.refresh_covers:
        if not tmdb_creds[0] and not tmdb_creds[1]:
            print("Error: --refresh-covers requires TMDB_READ_TOKEN or TMDB_API_KEY.", file=sys.stderr)
            return 2
        existing = [j for j in all_jobs if j[1].is_file()]
        if args.max_files > 0:
            existing = existing[: args.max_files]
        updated = 0
        missed = 0
        for idx, (vid, dst, title, title_dir, _) in enumerate(existing, 1):
            raw_img = fetch_tmdb_poster(vid, title_dir, tmdb_creds, lang=args.tmdb_lang)
            cov = resize_cover_bytes(raw_img, args.ffmpeg) if raw_img else b""
            if cov and rewrite_deng_cover(dst, cov):
                updated += 1
                print(f"[{idx}/{len(existing)}] COVER OK: {dst.name} ({len(cov)} B)", flush=True)
            else:
                missed += 1
        if updated > 0 and args.notify_matcher:
            notify_matcher(args.notify_matcher)
        print(f"Refresh covers done: {updated} updated, {missed} unchanged.")
        return 0

    host_tag = safe_host_tag()
    todo: list[tuple[Path, Path, str, Path, float]] = []
    skipped = 0
    skipped_failed = 0
    skipped_locked = 0
    for j in all_jobs:
        vid, dst = j[0], j[1]
        if not args.force and dst.exists():
            skipped += 1
            if str(vid) in failed_db:
                failed_db.pop(str(vid), None)
            continue
        if is_fresh_lock(dst.with_suffix(".deng.lock"), args.lock_stale_sec):
            skipped_locked += 1
            continue
        if not args.force and failed_db_path:
            prev = failed_db.get(str(vid))
            if isinstance(prev, dict):
                sz, mt = file_sig(vid)
                if prev.get("size") == sz and prev.get("mtime") == mt:
                    skipped_failed += 1
                    continue
        todo.append(j)

    if args.max_files > 0:
        todo = todo[: args.max_files]

    if not todo:
        save_failed_db()
        extras: list[str] = []
        if skipped_failed:
            extras.append(f"{skipped_failed} failed unchanged")
        if skipped_locked:
            extras.append(f"{skipped_locked} locked by another scanner")
        extra = f", {', '.join(extras)}" if extras else ""
        print(f"All up to date ({skipped} existing .deng maps{extra}).")
        return 0

    token = None
    if args.upload:
        try:
            token = login_if_needed(args.upload, args.pin)
        except Exception as e:
            print(f"Error: could not sign in to {args.upload}: {e}", file=sys.stderr)
            return 1

    engine = f"deng-fast (C+HW, {args.threads}t)" if fast_bin else "python+ffmpeg"
    print(f"Found {len(all_jobs)} videos ({skipped} already have .deng, {len(todo)} to scan, workers={workers}, engine={engine})...", flush=True)

    ok = 0
    errors: list[str] = []
    event_log_path = Path(args.event_log) if args.event_log else None
    if event_log_path:
        event_log_path.parent.mkdir(parents=True, exist_ok=True)
        event_log_path.write_text("", encoding="utf-8")
    on_event_argv = shlex.split(args.on_event_cmd) if args.on_event_cmd else None

    def category_for(path_str: str) -> str:
        low = path_str.replace("\\", "/").lower()
        if "/serien/" in low or "/series/" in low or "/tv/" in low:
            return "Serie"
        return "Film"

    def display_title_for(vid: Path, title: str, cat: str) -> str:
        if cat != "Serie":
            return title
        parent = vid.parent
        show = parent.parent.name if re.match(r"^(?:staffel|season)\s*0*\d+", parent.name, re.IGNORECASE) else parent.name
        if not show or show.lower() in ("serien", "series", "tv", "media", ""):
            return title
        norm_show = re.sub(r"[^a-z0-9]+", "", show.lower())
        norm_title = re.sub(r"[^a-z0-9]+", "", title.lower())
        if norm_show and norm_title.startswith(norm_show):
            return title
        return f"{show} · {title}"

    def emit_event(ev: dict[str, object]) -> None:
        line = json.dumps(ev, ensure_ascii=False)
        if event_log_path:
            with event_log_path.open("a", encoding="utf-8") as ef:
                ef.write(line + "\n")
                ef.flush()
        if on_event_argv:
            try:
                subprocess.run(on_event_argv, input=line + "\n", text=True, timeout=20, check=False)
            except Exception as exc:
                print(f"[scan-nas] on-event-cmd warning: {exc}", file=sys.stderr, flush=True)

    def process_one(job: tuple[Path, Path, str, Path, float]) -> tuple[Path, str, bool, str, dict[str, object]]:
        vid, dst, title, title_dir, _ = job
        t0 = time.time()
        lock_path: Path | None = None
        tmp_dst = dst.with_name(f"{dst.stem}.{host_tag}.{os.getpid()}.deng.tmp")
        try:
            if not args.force and dst.exists():
                return vid, title, True, f"{dst.name} (already exists)", {"skipped": True}
            lock_path = acquire_deng_lock(dst, args.lock_stale_sec, host_tag)
            if lock_path is None:
                return vid, title, True, f"{dst.name} (locked by another scanner)", {"skipped": True}
            if not args.force and dst.exists():
                return vid, title, True, f"{dst.name} (already exists)", {"skipped": True}
            if fast_bin:
                is_pq, has_cover, size_bytes, hw_tag = scan_movie_fast(
                    fast_bin, vid, tmp_dst, title, title_dir, args.target_nits,
                    args.threads, args.full_decode, args.ffmpeg, args.ffprobe,
                    tmdb_creds=tmdb_creds, tmdb_lang=args.tmdb_lang, prefer_tmdb=args.prefer_tmdb,
                )
                os.replace(tmp_dst, dst)
                if args.upload:
                    upload_deng(args.upload, token, dst.name, dst.read_bytes())
            else:
                hw_tag = "py"
                _, data, is_pq, has_cover = scan_movie(
                    vid, title, title_dir, args.target_nits, args.ffmpeg, args.ffprobe, not args.full_decode,
                    tmdb_creds=tmdb_creds, tmdb_lang=args.tmdb_lang, prefer_tmdb=args.prefer_tmdb,
                )
                tmp_dst.write_bytes(data)
                os.replace(tmp_dst, dst)
                size_bytes = len(data)
                if args.upload:
                    upload_deng(args.upload, token, dst.name, data)
            dt = time.time() - t0
            tag = "HDR10->SDR" if is_pq else "SDR"
            cov = "+cover" if has_cover else "no-cover"
            meta = {"hdr": is_pq, "hw": hw_tag, "cover": has_cover, "elapsed_s": round(dt, 1), "size_kb": size_bytes // 1024}
            return vid, title, True, f"{dst.name} ({tag}, {hw_tag}, {cov}, {size_bytes//1024} KB, {dt:.1f}s)", meta
        except Exception as e:
            return vid, title, False, str(e), {}
        finally:
            try:
                if tmp_dst.exists():
                    tmp_dst.unlink()
            except OSError:
                pass
            release_deng_lock(lock_path)

    workers = max(1, workers)
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
        futs = [ex.submit(process_one, j) for j in todo]
        for idx, fut in enumerate(concurrent.futures.as_completed(futs), 1):
            vid, title, success, detail, meta = fut.result()
            vid_path = str(vid)
            cat = category_for(vid_path)
            disp = display_title_for(vid, title, cat)
            if success:
                if meta.get("skipped"):
                    skipped += 1
                    print(f"[{idx}/{len(todo)}] SKIP: {detail}", flush=True)
                else:
                    ok += 1
                    print(f"[{idx}/{len(todo)}] OK: {detail}", flush=True)
                    if failed_db_path and vid_path in failed_db:
                        failed_db.pop(vid_path, None)
                        save_failed_db()
                    ev = {"ok": True, "category": cat, "title": title, "display_title": disp, "path": vid_path, "detail": detail, **meta}
                    emit_event(ev)
                    if args.notify_matcher and (ok % 5 == 0 or ok == 1):
                        notify_matcher(args.notify_matcher)
            else:
                line = f"{vid_path}: {detail}"
                errors.append(line)
                if failed_db_path:
                    sz, mt = file_sig(vid)
                    failed_db[vid_path] = {"size": sz, "mtime": mt, "error": detail[:300], "ts": int(time.time())}
                    save_failed_db()
                ev = {"ok": False, "category": cat, "title": title, "display_title": disp, "path": vid_path, "detail": detail}
                emit_event(ev)
                print(f"[{idx}/{len(todo)}] FAIL: {line}", file=sys.stderr, flush=True)

    if ok > 0 and args.notify_matcher:
        notify_matcher(args.notify_matcher)

    if args.error_report and errors:
        Path(args.error_report).write_text("\n".join(errors) + "\n", encoding="utf-8")

    print(f"\nFinished: {ok} created, {skipped} skipped, {len(errors)} failed.", flush=True)
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
