#!/usr/bin/env python3
"""
Synthetic, 100% offline mock tests for tools/deng-notify.py, tools/scan-nas.py,
and tools/docker/entrypoint.sh.

- Zero network access (no sockets, no real HTTP calls)
- Zero real media files (uses tempfile.TemporaryDirectory + tiny synthetic files)
- Zero real credentials (uses synthetic placeholder tokens only)
"""

from __future__ import annotations

import importlib.util
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
import urllib.parse
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
SCAN_NAS = TOOLS_DIR / "scan-nas.py"
DENG_NOTIFY = TOOLS_DIR / "deng-notify.py"
ENTRYPOINT = TOOLS_DIR / "docker" / "entrypoint.sh"


def load_notify_module():
    spec = importlib.util.spec_from_file_location("deng_notify", DENG_NOTIFY)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def make_executable(path: Path, content: str) -> Path:
    path.write_text(content, encoding="utf-8")
    path.chmod(path.stat().st_mode | stat.S_IEXEC)
    return path


class TestDengNotifyAndScanner(unittest.TestCase):
    def setUp(self) -> None:
        self.mod = load_notify_module()
        self.tmp = tempfile.TemporaryDirectory(prefix="deng_mock_test_")
        self.root = Path(self.tmp.name)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _build_mock_bins(self) -> tuple[Path, Path, Path]:
        bin_dir = self.root / "bin"
        bin_dir.mkdir(exist_ok=True)
        # Mock deng-fast: fails if filename contains CORRUPT (and size < 200), else writes minimal DENG1 file
        mock_fast = make_executable(
            bin_dir / "mock-deng-fast",
            "#!/usr/bin/env python3\n"
            "import os, sys, pathlib\n"
            "src, dst, title = sys.argv[1], sys.argv[2], sys.argv[3]\n"
            "sz = os.path.getsize(src)\n"
            "if 'CORRUPT' in os.path.basename(src) and sz < 200:\n"
            "    sys.stderr.write('corrupt bitstream in synthetic mock\\n')\n"
            "    sys.exit(1)\n"
            "is_pq = 1 if 'HDR' in os.path.basename(src) else 0\n"
            "pathlib.Path(dst).write_bytes(b'DENG1\\x00' + b'\\x00' * 32)\n"
            "print(f'OK mode=cues hw=vaapi threads=1 pq={is_pq} frames=100 buckets=400 cover=0')\n",
        )
        mock_ffprobe = make_executable(
            bin_dir / "mock-ffprobe",
            "#!/usr/bin/env python3\n"
            "print('{\"streams\": [{\"color_transfer\": \"bt709\"}], \"format\": {\"duration\": \"120.0\"}}')\n",
        )
        mock_ffmpeg = make_executable(
            bin_dir / "mock-ffmpeg",
            "#!/usr/bin/env python3\n"
            "import sys\n"
            "sys.exit(1)\n",  # no cover extracted in synthetic clip
        )
        return mock_fast, mock_ffprobe, mock_ffmpeg

    def _read_mock_messages(self, mock_out: Path) -> list[str]:
        if not mock_out.is_file():
            return []
        return [json.loads(line)["text"] for line in mock_out.read_text(encoding="utf-8").splitlines() if line.strip()]

    def test_01_env_parser_and_secret_redaction(self) -> None:
        env_file = self.root / "notify.env"
        env_file.write_text(
            "# comment\n"
            "export TELEGRAM_BOT_TOKEN='999999:SYNTHETIC_SECRET_TOKEN_XYZ'\n"
            'TELEGRAM_CHAT_ID="424242"\n'
            "TELEGRAM_THREAD_ID=7\n",
            encoding="utf-8",
        )
        cfg = self.mod.parse_env_file(env_file)
        self.assertEqual(cfg["TELEGRAM_BOT_TOKEN"], "999999:SYNTHETIC_SECRET_TOKEN_XYZ")
        self.assertEqual(cfg["TELEGRAM_CHAT_ID"], "424242")
        self.assertEqual(cfg["TELEGRAM_THREAD_ID"], "7")

        leaked = "Error calling https://api.telegram.org/bot999999:SYNTHETIC_SECRET_TOKEN_XYZ/sendMessage"
        redacted = self.mod.redact_secrets(leaked, cfg)
        self.assertNotIn("SYNTHETIC_SECRET_TOKEN_XYZ", redacted)
        self.assertIn("<redacted>", redacted)

    def test_02_telegram_and_webhook_payload_with_mock_opener(self) -> None:
        captured: list[tuple[str, bytes, dict[str, str]]] = []

        def fake_opener(req, timeout):
            captured.append((req.full_url, req.data, dict(req.header_items())))
            return 200, b'{"ok":true}'

        # A) Telegram Bot API
        cfg_tg = {
            "TELEGRAM_BOT_TOKEN": "111111:FAKE_BOT_TOKEN_FOR_TEST",
            "TELEGRAM_CHAT_ID": "777888",
            "TELEGRAM_THREAD_ID": "12",
        }
        ok, kind = self.mod.send_message(
            "✅ Film angelegt: Testfilm",
            cfg_tg,
            opener=fake_opener,
            telegram_api_base="https://mock.invalid",
        )
        self.assertTrue(ok)
        self.assertEqual(kind, "telegram")
        url, body, _ = captured[-1]
        self.assertEqual(url, "https://mock.invalid/bot111111:FAKE_BOT_TOKEN_FOR_TEST/sendMessage")
        parsed = urllib.parse.parse_qs(body.decode("utf-8"))
        self.assertEqual(parsed["chat_id"], ["777888"])
        self.assertEqual(parsed["message_thread_id"], ["12"])
        self.assertEqual(parsed["text"], ["✅ Film angelegt: Testfilm"])

        # B) Hermes Webhook
        cfg_wh = {
            "HERMES_WEBHOOK_URL": "https://hermes.invalid/hook",
            "HERMES_WEBHOOK_TOKEN": "FAKE_BEARER_123456",
        }
        ok2, kind2 = self.mod.send_message("Hallo Hermes", cfg_wh, opener=fake_opener)
        self.assertTrue(ok2)
        self.assertEqual(kind2, "webhook")
        url2, body2, hdrs2 = captured[-1]
        self.assertEqual(url2, "https://hermes.invalid/hook")
        self.assertEqual(json.loads(body2.decode("utf-8")), {"text": "Hallo Hermes"})
        self.assertEqual(hdrs2.get("Authorization"), "Bearer FAKE_BEARER_123456")

        # C) Failure redacts secrets
        def failing_opener(req, timeout):
            raise RuntimeError(f"boom on {req.full_url}")

        ok3, err3 = self.mod.send_message("Ping", cfg_tg, opener=failing_opener, telegram_api_base="https://mock.invalid")
        self.assertFalse(ok3)
        self.assertNotIn("FAKE_BOT_TOKEN_FOR_TEST", err3)
        self.assertIn("<redacted>", err3)

    def test_03_initial_build_vs_post_initial_and_failed_dedup(self) -> None:
        mock_fast, mock_ffprobe, mock_ffmpeg = self._build_mock_bins()
        media = self.root / "media"
        filme = media / "Filme"
        serien_yr = media / "Serien" / "Young Rock" / "Staffel 2"
        serien_from = media / "Serien" / "From" / "Staffel 1"
        for d in (filme, serien_yr, serien_from):
            d.mkdir(parents=True)

        # Seed initial library: 2 good films, 1 corrupt film, 1 good episode
        (filme / "Dune (2021) HDR.mkv").write_bytes(b"X" * 128)
        (filme / "Alien (1979).mkv").write_bytes(b"X" * 128)
        corrupt_film = filme / "Broken Movie CORRUPT.mkv"
        corrupt_film.write_bytes(b"X" * 64)
        (serien_yr / "S02E01 - Pilot.mkv").write_bytes(b"X" * 128)

        data_dir = self.root / "data"
        data_dir.mkdir()
        failed_db = data_dir / "failed-files.json"
        ready_flag = data_dir / "initial-build-complete"
        mock_out = data_dir / "telegram-mock.jsonl"
        evt_log = data_dir / "events.jsonl"

        notify_cmd = (
            f"{sys.executable} {DENG_NOTIFY} --stdin "
            f"--mode after-initial --ready-flag {ready_flag} --mock-out {mock_out}"
        )

        def run_scanner(target_dir: Path) -> subprocess.CompletedProcess[str]:
            return subprocess.run(
                [
                    sys.executable, str(SCAN_NAS), str(target_dir),
                    "--min-mb", "0", "--min-age", "0", "--workers", "1",
                    "--fast-bin", str(mock_fast),
                    "--ffmpeg", str(mock_ffmpeg),
                    "--ffprobe", str(mock_ffprobe),
                    "--skip-failed", str(failed_db),
                    "--event-log", str(evt_log),
                    "--on-event-cmd", notify_cmd,
                ],
                capture_output=True,
                text=True,
            )

        # Phase 1: Initial build (READY_FLAG does NOT exist yet) -> errors ONLY, no success spam!
        r1 = run_scanner(filme)
        self.assertEqual(r1.returncode, 1)  # 1 corrupt file failed
        r2 = run_scanner(media / "Serien")
        self.assertEqual(r2.returncode, 0)

        msgs_phase1 = self._read_mock_messages(mock_out)
        self.assertEqual(len(msgs_phase1), 1, f"Expected only 1 error msg during initial build, got: {msgs_phase1}")
        self.assertTrue(msgs_phase1[0].startswith("❌ Fehler (Film): Broken Movie CORRUPT"))
        self.assertTrue((filme / "Dune (2021) HDR.deng").is_file())
        self.assertTrue((serien_yr / "S02E01 - Pilot.deng").is_file())

        # Phase 2: Re-run on Filme -> corrupt file is unchanged so skipped, prints "All up to date", 0 duplicate alerts!
        r3 = run_scanner(filme)
        self.assertEqual(r3.returncode, 0)
        self.assertIn("All up to date", r3.stdout)
        self.assertIn("1 failed unchanged", r3.stdout)
        self.assertEqual(len(self._read_mock_messages(mock_out)), 1)

        # Mark initial build complete (as entrypoint.sh does when Filme & Serien are both up to date)
        ready_flag.write_text("2027-01-01 19:00:00\n", encoding="utf-8")

        # Phase 3: Normal 24/7 operation AFTER initial build -> per-file OK + FAIL notifications!
        (filme / "Matrix (1999) HDR.mkv").write_bytes(b"X" * 128)
        (serien_yr / "S02E05 - Die Entscheidung.mkv").write_bytes(b"X" * 128)
        (serien_from / "From.S01E07.mkv").write_bytes(b"X" * 128)
        (serien_from / "From.S01E08.CORRUPT.mkv").write_bytes(b"X" * 64)

        r4 = run_scanner(filme)
        self.assertEqual(r4.returncode, 0)
        r5 = run_scanner(media / "Serien")
        self.assertEqual(r5.returncode, 1)

        msgs_after = self._read_mock_messages(mock_out)[1:]
        self.assertEqual(len(msgs_after), 4, f"Expected 4 post-initial messages, got: {msgs_after}")
        joined = "\n".join(msgs_after)
        self.assertIn("✅ Film angelegt: Matrix (1999) HDR (HDR10→SDR, vaapi, ohne Cover", joined)
        self.assertIn("✅ Serie angelegt: Young Rock · S02E05 - Die Entscheidung (SDR, vaapi", joined)
        self.assertIn("✅ Serie angelegt: From.S01E07 (SDR, vaapi", joined)
        self.assertNotIn("From · From.S01E07", joined)
        self.assertIn("❌ Fehler (Serie): From.S01E08.CORRUPT —", joined)

        # Phase 4: Replace corrupt film with fixed copy (different size) -> auto-retried, succeeds, sends OK!
        corrupt_film.write_bytes(b"Y" * 512)
        r6 = run_scanner(filme)
        self.assertEqual(r6.returncode, 0)
        msgs_repaired = self._read_mock_messages(mock_out)[5:]
        self.assertEqual(len(msgs_repaired), 1)
        self.assertIn("✅ Film angelegt: Broken Movie CORRUPT", msgs_repaired[0])
        ledger = json.loads(failed_db.read_text(encoding="utf-8"))
        self.assertNotIn(str(corrupt_film), ledger)

    def test_04_entrypoint_syntax_and_test_notify_flag(self) -> None:
        chk = subprocess.run(["sh", "-n", str(ENTRYPOINT)], capture_output=True, text=True)
        self.assertEqual(chk.returncode, 0, chk.stderr)

        mock_out = self.root / "ep-mock.jsonl"
        env = dict(
            os.environ,
            DENG_APP_DIR=str(TOOLS_DIR),
            DENG_DATA_DIR=str(self.root / "ep-data"),
            DENG_NOTIFY_ENV=str(self.root / "missing-notify.env"),
            DENG_NOTIFY_MOCK_OUT=str(mock_out),
        )
        res = subprocess.run(["sh", str(ENTRYPOINT), "--test-notify"], env=env, capture_output=True, text=True)
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn("Test notification sent (mock).", res.stdout)
        msgs = self._read_mock_messages(mock_out)
        self.assertEqual(len(msgs), 1)
        self.assertIn("Hermes-Telegram-Benachrichtigung ist aktiv", msgs[0])

    def test_05_oldest_first_and_atomic_deng_lock(self) -> None:
        mock_fast, mock_ffprobe, mock_ffmpeg = self._build_mock_bins()
        filme = self.root / "coop-media" / "Filme"
        filme.mkdir(parents=True)

        old_film = filme / "Oldest (1990).mkv"
        mid_film = filme / "Middle (2005).mkv"
        new_film = filme / "Newest (2026).mkv"
        stale_film = filme / "StaleLock (2010).mkv"

        for idx, p in enumerate((old_film, mid_film, stale_film, new_film)):
            p.write_bytes(b"X" * 128)
            ts = 1700000000 + idx * 10000
            os.utime(p, (ts, ts))

        # Fresh lock on Middle -> must be skipped without touching lock or creating .deng
        fresh_lock = mid_film.with_suffix(".deng.lock")
        fresh_lock.write_text("nas:1234:now\n", encoding="utf-8")

        # Stale lock on StaleLock -> must be reclaimed and cleaned up
        stale_lock = stale_film.with_suffix(".deng.lock")
        stale_lock.write_text("oldhost:999:old\n", encoding="utf-8")
        os.utime(stale_lock, (1700000000, 1700000000))

        evt_log = self.root / "coop-events.jsonl"
        r = subprocess.run(
            [
                sys.executable, str(SCAN_NAS), str(filme),
                "--oldest-first", "--min-mb", "0", "--min-age", "0", "--workers", "1",
                "--fast-bin", str(mock_fast), "--ffmpeg", str(mock_ffmpeg), "--ffprobe", str(mock_ffprobe),
                "--lock-stale-sec", "3600",
                "--event-log", str(evt_log),
            ],
            capture_output=True, text=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)

        events = [json.loads(line) for line in evt_log.read_text(encoding="utf-8").splitlines() if line.strip()]
        titles = [ev["title"] for ev in events]
        # Exact oldest -> newest order, skipping Middle (fresh lock), reclaiming StaleLock!
        self.assertEqual(titles, ["Oldest (1990)", "StaleLock (2010)", "Newest (2026)"], titles)
        self.assertTrue(fresh_lock.is_file())
        self.assertFalse(mid_film.with_suffix(".deng").exists())
        self.assertFalse(stale_lock.exists())
        self.assertTrue(stale_film.with_suffix(".deng").is_file())
        self.assertEqual(list(filme.glob("*.deng.tmp")), [])

    def test_06_tmdb_parsing_caching_and_deng_cover_rewrite(self) -> None:
        import importlib.util
        spec = importlib.util.spec_from_file_location("scan_nas_mod", SCAN_NAS)
        assert spec and spec.loader
        smod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(smod)

        # 1) Query parsing for movie and TV episode
        m_kind, m_q, m_yr, m_s = smod.parse_media_query(
            Path("/Volumes/Media/Filme/2160p/Remux/Hostel 2 (2007).mkv"),
            Path("/Volumes/Media/Filme/2160p/Remux"),
        )
        self.assertEqual((m_kind, m_q, m_yr, m_s), ("movie", "Hostel 2", 2007, None))

        t_kind, t_q, t_yr, t_s = smod.parse_media_query(
            Path("/Volumes/Media/Serien/Game of Thrones/Staffel 3/S03E05 - Kissed by Fire.mkv"),
            Path("/Volumes/Media/Serien/Game of Thrones/Staffel 3"),
        )
        self.assertEqual((t_kind, t_q, t_yr, t_s), ("tv", "Game of Thrones", None, 3))

        # 2) Mock TMDB fetch + season cache (2 episodes in same season -> only 1 search + 1 season + 1 image call)
        smod._TMDB_CACHE.clear()
        calls: list[str] = []
        fake_jpeg = b"\xff\xd8\xff\xe0" + b"J" * 800 + b"\xff\xd9"

        def mock_opener(req, timeout):
            calls.append(req.full_url)
            if "/search/tv?" in req.full_url:
                self.assertEqual(req.get_header("Authorization"), "Bearer FAKE_TMDB_V4")
                return 200, json.dumps({"results": [{"id": 1399, "poster_path": "/show.jpg"}]}).encode("utf-8")
            if "/tv/1399/season/3?" in req.full_url:
                return 200, json.dumps({"poster_path": "/s3.jpg"}).encode("utf-8")
            if req.full_url.endswith("/s3.jpg"):
                self.assertIsNone(req.get_header("Authorization"))
                return 200, fake_jpeg
            return 404, b"{}"

        ep1 = Path("/Volumes/Media/Serien/Game of Thrones/Staffel 3/S03E05.mkv")
        ep2 = Path("/Volumes/Media/Serien/Game of Thrones/Staffel 3/S03E06.mkv")
        img1 = smod.fetch_tmdb_poster(ep1, ep1.parent, ("FAKE_TMDB_V4", ""), opener=mock_opener)
        img2 = smod.fetch_tmdb_poster(ep2, ep2.parent, ("FAKE_TMDB_V4", ""), opener=mock_opener)
        self.assertEqual(img1, fake_jpeg)
        self.assertEqual(img2, fake_jpeg)
        self.assertEqual(len(calls), 3, f"Expected cached season lookup (3 HTTP calls total), got: {calls}")

        # 3) rewrite_deng_cover preserves all buckets byte-identically
        records = [(0x1122334455667788 + i, (i * 7) % 256, (i * 13) % 256) for i in range(45)]
        deng_file = self.root / "Sample (2026).deng"
        deng_file.write_bytes(smod.encode_deng("Sample (2026)", records, b""))
        orig_tail = deng_file.read_bytes()[-45 * 10:]

        ok_rw = smod.rewrite_deng_cover(deng_file, fake_jpeg)
        self.assertTrue(ok_rw)
        rewritten = deng_file.read_bytes()
        self.assertTrue(rewritten.startswith(b"DENG2\x00"))
        self.assertEqual(rewritten[-45 * 10:], orig_tail)
        self.assertIn(fake_jpeg, rewritten)

    def test_07_nas_matcher_poster_picker_ui_and_season_apply(self) -> None:
        import base64
        import importlib.util
        import threading
        from http.server import ThreadingHTTPServer

        spec_s = importlib.util.spec_from_file_location("scan_nas_mod7", SCAN_NAS)
        assert spec_s and spec_s.loader
        smod = importlib.util.module_from_spec(spec_s)
        spec_s.loader.exec_module(smod)

        spec_m = importlib.util.spec_from_file_location("nas_matcher_mod7", TOOLS_DIR / "nas-matcher.py")
        assert spec_m and spec_m.loader
        mmod = importlib.util.module_from_spec(spec_m)
        spec_m.loader.exec_module(mmod)

        # Synthetic library: 1 movie + 2 episodes in same season folder
        media = self.root / "matcher-media"
        film_dir = media / "Filme" / "2160p"
        s_dir = media / "Serien" / "Dark" / "Staffel 1"
        film_dir.mkdir(parents=True)
        s_dir.mkdir(parents=True)

        recs = [(0xABCDEF0123456789 + i, (i * 5) % 256, (i * 11) % 256) for i in range(40)]
        old_cov = b"\xff\xd8\xff\xe0" + b"A" * 600 + b"\xff\xd9"
        tmdb_cov = b"\xff\xd8\xff\xe0" + b"B" * 700 + b"\xff\xd9"
        custom_cov = b"\xff\xd8\xff\xe0" + b"C" * 750 + b"\xff\xd9"

        f_movie = film_dir / "Matrix (1999).deng"
        f_movie_vid = film_dir / "Matrix (1999).mkv"
        f_ep1 = s_dir / "S01E01.deng"
        f_ep2 = s_dir / "S01E02.deng"
        f_movie_vid.write_bytes(b"V" * 64)
        os.utime(f_movie_vid, (1700000000, 1700000000))
        f_movie.write_bytes(smod.encode_deng("Matrix (1999)", recs, old_cov))
        f_ep1.write_bytes(smod.encode_deng("S01E01", recs, b""))
        f_ep2.write_bytes(smod.encode_deng("S01E02", recs, b""))
        orig_ep1_tail = f_ep1.read_bytes()[-40 * 10:]

        env_file = self.root / "tmdb-mock.env"
        env_file.write_text("TMDB_READ_TOKEN=SYNTHETIC_TMDB_TOKEN_1234567890\n", encoding="utf-8")

        def mock_tmdb(req, timeout):
            u = req.full_url
            if "/search/tv?" in u:
                return 200, json.dumps({"results": [{"id": 70523, "name": "Dark", "first_air_date": "2017-12-01", "poster_path": "/dark_main.jpg"}]}).encode("utf-8")
            if "/tv/70523/season/1/images" in u:
                return 200, json.dumps({"posters": [{"file_path": "/dark_s1_alt.jpg", "iso_639_1": "de", "vote_average": 8.4, "width": 2000, "height": 3000}]}).encode("utf-8")
            if "/tv/70523/images" in u:
                return 200, json.dumps({"posters": [{"file_path": "/dark_main.jpg", "iso_639_1": "de", "vote_average": 8.8, "width": 1000, "height": 1500}, {"file_path": "/dark_en.jpg", "iso_639_1": "en", "vote_average": 7.9, "width": 1400, "height": 2100}]}).encode("utf-8")
            if u.endswith("/dark_s1_alt.jpg"):
                return 200, tmdb_cov
            return 404, b"{}"

        idx = mmod.LibraryIndex([media])
        idx.refresh()
        srv = ThreadingHTTPServer(
            ("127.0.0.1", 0),
            mmod.make_handler(idx, tmdb_env_file=str(env_file), ffmpeg_bin="/nonexistent-ffmpeg", tmdb_opener=mock_tmdb),
        )
        port = srv.server_address[1]
        th = threading.Thread(target=srv.serve_forever, daemon=True)
        th.start()
        try:
            base_url = f"http://127.0.0.1:{port}"
            # 1) HTML Poster UI loads (plain + gzip + ETag 304)
            with urllib.request.urlopen(f"{base_url}/posters", timeout=5) as r:
                html = r.read().decode("utf-8")
                self.assertEqual(r.status, 200)
                self.assertIn("Poster-Auswahl", html)
                ui_etag = r.headers.get("ETag")
                self.assertTrue(ui_etag)

            import gzip as _gzip
            req_gz_ui = urllib.request.Request(f"{base_url}/posters", headers={"Accept-Encoding": "gzip"})
            with urllib.request.urlopen(req_gz_ui, timeout=5) as r:
                self.assertEqual(r.headers.get("Content-Encoding"), "gzip")
                self.assertIn("Poster-Auswahl", _gzip.decompress(r.read()).decode("utf-8"))

            # 2) Library lists all 3 items (never leaks token), supports gzip & ETag 304
            req_gz_lib = urllib.request.Request(f"{base_url}/api/library", headers={"Accept-Encoding": "gzip"})
            with urllib.request.urlopen(req_gz_lib, timeout=5) as r:
                self.assertEqual(r.headers.get("Content-Encoding"), "gzip")
                lib_etag = r.headers.get("ETag")
                self.assertTrue(lib_etag)
                raw_lib = _gzip.decompress(r.read()).decode("utf-8")
                self.assertNotIn("SYNTHETIC_TMDB_TOKEN", raw_lib)
                lib = json.loads(raw_lib)
            self.assertTrue(lib["tmdb_enabled"])
            self.assertEqual(len(lib["items"]), 3)
            by_name = {it["name"]: it for it in lib["items"]}
            ep1_id = by_name["S01E01"]["id"]
            movie_id = by_name["Matrix (1999)"]["id"]
            movie_mtime = by_name["Matrix (1999)"]["mtime"]
            movie_added = by_name["Matrix (1999)"]["added"]
            movie_hash = by_name["Matrix (1999)"]["cover_hash"]
            self.assertGreater(movie_mtime, 0)
            self.assertEqual(movie_added, 1700000000 * 1000)
            self.assertEqual(len(movie_hash), 24)

            # Verify 304 Not Modified on matching ETag
            req_304 = urllib.request.Request(f"{base_url}/api/library", headers={"If-None-Match": lib_etag})
            try:
                urllib.request.urlopen(req_304, timeout=5)
                self.fail("Expected HTTP 304 Not Modified for unchanged /api/library ETag")
            except urllib.error.HTTPError as e:
                self.assertEqual(e.code, 304)
                e.close()

            # Verify content-addressed cover (?d=<hash>) sends immutable cache header & NEVER returns wrong film's cover
            with urllib.request.urlopen(f"{base_url}/api/cover/{movie_id}?d={movie_hash}", timeout=5) as r:
                self.assertIn("immutable", r.headers.get("Cache-Control", ""))
                self.assertEqual(r.read(), old_cov)
            # Even if film_id points to a different film (simulating container restart ID shift), ?d=<hash> still returns old_cov!
            with urllib.request.urlopen(f"{base_url}/api/cover/{ep1_id}?d={movie_hash}", timeout=5) as r:
                self.assertEqual(r.read(), old_cov)
            # Unknown digest MUST return 404 no-store, never another film's cover
            try:
                urllib.request.urlopen(f"{base_url}/api/cover/{movie_id}?d={'0'*24}", timeout=5)
                self.fail("Expected 404 for mismatched cover digest")
            except urllib.error.HTTPError as e:
                self.assertEqual(e.code, 404)
                self.assertIn("no-store", e.headers.get("Cache-Control", ""))
                e.close()

            # 2b) Grouped endpoint returns 2 cards (1 movie + 1 grouped season of 2 episodes)
            req_grp = urllib.request.Request(f"{base_url}/api/library?view=groups", headers={"Accept-Encoding": "gzip"})
            with urllib.request.urlopen(req_grp, timeout=5) as r:
                self.assertEqual(r.headers.get("Content-Encoding"), "gzip")
                grp = json.loads(_gzip.decompress(r.read()).decode("utf-8"))
            self.assertEqual(grp["total_items"], 3)
            self.assertEqual(len(grp["groups"]), 2)
            season_grp = next(g for g in grp["groups"] if g["category"] == "Serie")
            self.assertEqual(season_grp["episode_count"], 2)

            # 3) TMDB poster gallery lists season + main + EN posters (and caches repeated lookup)
            with urllib.request.urlopen(f"{base_url}/api/tmdb/posters?id={ep1_id}", timeout=5) as r:
                gal = json.loads(r.read().decode("utf-8"))
            self.assertTrue(gal["ok"])
            paths = [p["file_path"] for p in gal["posters"]]
            self.assertIn("/dark_s1_alt.jpg", paths)
            self.assertIn("/dark_en.jpg", paths)
            by_fp = {p["file_path"]: p for p in gal["posters"]}
            self.assertEqual((by_fp["/dark_s1_alt.jpg"]["width"], by_fp["/dark_s1_alt.jpg"]["height"]), (2000, 3000))
            self.assertEqual((by_fp["/dark_main.jpg"]["width"], by_fp["/dark_main.jpg"]["height"]), (1000, 1500))
            with urllib.request.urlopen(f"{base_url}/api/tmdb/posters?id={ep1_id}", timeout=5) as r:
                self.assertIn("max-age=300", r.headers.get("Cache-Control", ""))
                gal2 = json.loads(r.read().decode("utf-8"))
            self.assertEqual(gal2["posters"], gal["posters"])

            # 4) Pick TMDB poster & apply to whole season folder (both S01E01 & S01E02 updated!)
            req = urllib.request.Request(
                f"{base_url}/api/cover/{ep1_id}",
                data=json.dumps({"tmdb_path": "/dark_s1_alt.jpg", "apply_folder": True}).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=5) as r:
                upd = json.loads(r.read().decode("utf-8"))
            self.assertEqual(upd["updated"], 2)
            self.assertEqual(len(upd.get("updated_items") or {}), 2)
            self.assertIn(str(ep1_id), upd["updated_items"])
            self.assertEqual(f_ep1.read_bytes()[-40 * 10:], orig_ep1_tail)

            # Verify live GET /api/cover/<ep1_id> returns the newly selected JPEG
            with urllib.request.urlopen(f"{base_url}/api/cover/{ep1_id}", timeout=5) as r:
                self.assertEqual(r.read(), tmdb_cov)

            # 5) Custom image upload on Matrix (1999)
            req_up = urllib.request.Request(
                f"{base_url}/api/cover/{movie_id}",
                data=json.dumps({"image_b64": base64.b64encode(custom_cov).decode("ascii")}).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req_up, timeout=5) as r:
                upd2 = json.loads(r.read().decode("utf-8"))
            self.assertEqual(upd2["updated"], 1)
            with urllib.request.urlopen(f"{base_url}/api/cover/{movie_id}", timeout=5) as r:
                self.assertEqual(r.read(), custom_cov)
            # Updating cover must keep original video added timestamp stable
            with urllib.request.urlopen(f"{base_url}/api/library", timeout=5) as r:
                lib_after = json.loads(r.read().decode("utf-8"))
            by_name_after = {it["name"]: it for it in lib_after["items"]}
            self.assertEqual(by_name_after["Matrix (1999)"]["added"], 1700000000 * 1000)
        finally:
            srv.shutdown()
            srv.server_close()

    def test_08_nas_matcher_rejects_static_false_positive_and_locks_real_motion(self) -> None:
        import importlib.util
        spec_s = importlib.util.spec_from_file_location("scan_nas_mod8", SCAN_NAS)
        assert spec_s and spec_s.loader
        smod = importlib.util.module_from_spec(spec_s)
        spec_s.loader.exec_module(smod)

        spec_m = importlib.util.spec_from_file_location("nas_matcher_mod8", TOOLS_DIR / "nas-matcher.py")
        assert spec_m and spec_m.loader
        mmod = importlib.util.module_from_spec(spec_m)
        spec_m.loader.exec_module(mmod)

        media = self.root / "fp-media"
        media.mkdir()
        # Film 1: exact frozen title-card hashes captured from MobLand pos=249..268 (only 1-3 bits variation)
        frozen_hashes = [
            0x7fe402768f12ad51, 0x7fe402768f12a951, 0x7fe402768f52ad51, 0x7fe602768f52ad51,
            0x7fe602768f52ad51, 0x7fe402768f12a951, 0x7fe402768f12ad51, 0x7fe402768f12ad59,
            0x7fe402768f12a951, 0x7fe402768f12a951, 0x7fe402768f12a951, 0x7fe402768f12a951,
            0x7fe402768f12a951, 0x7fe402768f12a959, 0x7fe402768f12a951, 0x7fe402768f12a951,
            0x7fe402768f12a951, 0x7fe402768f52a959, 0x7fe702768f52a951, 0x7fe402768f12a951,
        ]
        # Dynamic movie scene with a real cut halfway through (> 25 bits variation)
        scene_a = 0x123456789abcdef0
        scene_b = 0xf0e1d2c3b4a59687
        moving_hashes = [scene_a ^ (i & 3) for i in range(10)] + [scene_b ^ (i & 3) for i in range(10)]
        recs = [(h, 120, 40) for h in (frozen_hashes + moving_hashes)]
        (media / "TestFilm.deng").write_bytes(smod.encode_deng("TestFilm", recs, b""))

        idx = mmod.LibraryIndex([media])
        idx.refresh()

        # 1) Static menu/still frame within ~12 bits of MobLand title card MUST be rejected
        static_query = [0x7fe402768f12a951 ^ 0x0000000000000fff] * 20
        res_static, diag_static = idx.match(static_query, [False] * 20)
        self.assertIsNone(res_static, f"Static query must not false-lock: {diag_static}")

        # 2) Even a moving query accidentally close to the frozen title card MUST be rejected (static film window)
        pseudo_moving = [0x7fe402768f12a951 ^ (0x000000000000003f if i < 10 else 0x0000000000000fc0) for i in range(20)]
        res_fstat, diag_fstat = idx.match(pseudo_moving, [False] * 20)
        self.assertIsNone(res_fstat, f"Frozen film window must not false-lock: {diag_fstat}")

        # 3) Real moving scene with ~6% capture noise (4 flipped bits per bucket) MUST lock cleanly at pos=20
        noisy_moving = [h ^ 0x000000000000000f for h in moving_hashes]
        res_ok, diag_ok = idx.match(noisy_moving, [False] * 20)
        self.assertIsNotNone(res_ok, f"Real moving scene should lock: {diag_ok}")
        film, pos = res_ok
        self.assertEqual(film.name, "TestFilm")
        self.assertEqual(pos, 20)


if __name__ == "__main__":
    unittest.main(verbosity=2)
