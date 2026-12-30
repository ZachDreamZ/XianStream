#!/usr/bin/env python3
"""Before/after harness for XianStream IDM streaming algorithms.

Models the hot paths in:
  - IdmMultiStreamDataSource.open / read (probe, chunk size, body.bytes)
  - VideoCacheManager.prebufferNextEpisode (serial 1 MiB ranges)
  - HlsSegmentPrefetcher vs playback contention (shared last-mile bandwidth)
  - awaitWithAdaptiveHedge (duplicate download waste)

Usage:
  python3 tools/perf/idm_network_harness.py
  python3 tools/perf/idm_network_harness.py --latency-ms 120 --shared-bps 250000
  python3 tools/perf/idm_network_harness.py --drop-first 1

No Android/Media3 required — copies the request schedule, not the APIs.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import http.server
import json
import statistics
import threading
import time
import urllib.error
import urllib.request


def parse_args() -> argparse.Namespace:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--file-size", type=int, default=64 * 1024 * 1024)
    p.add_argument("--latency-ms", type=int, default=100, help="Artificial header delay")
    p.add_argument(
        "--shared-bps",
        type=int,
        default=250_000,
        help="Shared last-mile bandwidth (bytes/sec). Models phone radio.",
    )
    p.add_argument("--chunk", type=int, default=1024 * 1024, help="IDM chunkSizeBytes")
    p.add_argument("--fast-start", type=int, default=256 * 1024, help="Documented FAST_START")
    p.add_argument("--segment", type=int, default=700 * 1024, help="Fake HLS segment size")
    p.add_argument("--prefetch-n", type=int, default=12, help="HLS segments ahead (current default)")
    p.add_argument("--parallel", type=int, default=8, help="idmParallelConnections default")
    p.add_argument("--prebuffer-bytes", type=int, default=24 * 1024 * 1024)
    p.add_argument("--drop-first", type=int, default=0, help="Abruptly close N connections")
    p.add_argument("--repeats", type=int, default=3)
    return p.parse_args()


class SharedPipe:
    def __init__(self, bps: int) -> None:
        self.bps = bps
        self.lock = threading.Lock()
        self.debt = 0.0

    def reset(self) -> None:
        with self.lock:
            self.debt = 0.0

    def send(self, nbytes: int) -> None:
        with self.lock:
            now = time.time()
            start = max(now, self.debt)
            self.debt = start + nbytes / self.bps
            wait = start - now
        if wait > 0:
            time.sleep(wait)
        leftover = nbytes / self.bps - max(wait, 0)
        if leftover > 0:
            time.sleep(min(leftover, 0.01))


def make_handler(file_size: int, latency_ms: int, pipe: SharedPipe, drop_state: dict):
    payload = bytearray(b"X" * 16_384)

    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_args) -> None:
            return

        def do_GET(self) -> None:  # noqa: N802
            with drop_state["lock"]:
                if drop_state["remaining"] > 0:
                    drop_state["remaining"] -= 1
                    try:
                        self.connection.close()
                    except OSError:
                        pass
                    return
            time.sleep(latency_ms / 1000.0)
            rng = self.headers.get("Range", "")
            if not rng.startswith("bytes="):
                self.send_response(200)
                self.send_header("Content-Length", str(file_size))
                self.end_headers()
                return
            a, b = rng[6:].split(",")[0].split("-")
            start = int(a) if a else 0
            end = int(b) if b else file_size - 1
            end = min(end, file_size - 1)
            length = end - start + 1
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{file_size}")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(length))
            self.end_headers()
            remaining = length
            while remaining > 0:
                n = min(16_384, remaining)
                pipe.send(n)
                self.wfile.write(bytes(payload[:n]))
                remaining -= n

    return Handler


def fetch_range(base: str, start: int, end: int) -> bytes:
    req = urllib.request.Request(base, headers={"Range": f"bytes={start}-{end}"})
    with urllib.request.urlopen(req, timeout=120) as resp:
        return resp.read()


def mean(xs: list[float]) -> float:
    return statistics.mean(xs) if xs else 0.0


def main() -> None:
    args = parse_args()
    pipe = SharedPipe(args.shared_bps)
    drop_state = {"remaining": 0, "lock": threading.Lock()}
    handler = make_handler(args.file_size, args.latency_ms, pipe, drop_state)
    httpd = http.server.ThreadingHTTPServer((args.host, args.port), handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    time.sleep(0.15)
    base = f"http://{args.host}:{args.port}/video.mp4"

    def current_open_ttff() -> float:
        """IdmMultiStreamDataSource.open today: probe 0-0 then full 1 MiB body.bytes()."""
        pipe.reset()
        t0 = time.perf_counter()
        fetch_range(base, 0, 0)
        fetch_range(base, 0, args.chunk - 1)
        return time.perf_counter() - t0

    def after_piggyback_faststart() -> float:
        """Proposed: first Range is useful FAST_START; Content-Range carries length."""
        pipe.reset()
        t0 = time.perf_counter()
        fetch_range(base, 0, args.fast_start - 1)
        return time.perf_counter() - t0

    def first_byte_full_buffer() -> float:
        pipe.reset()
        t0 = time.perf_counter()
        fetch_range(base, 0, args.chunk - 1)
        return time.perf_counter() - t0

    def first_byte_streaming(first: int = 65_536) -> float:
        pipe.reset()
        req = urllib.request.Request(base, headers={"Range": f"bytes=0-{args.chunk - 1}"})
        t0 = time.perf_counter()
        with urllib.request.urlopen(req, timeout=120) as resp:
            got = 0
            while got < first:
                piece = resp.read(16_384)
                if not piece:
                    break
                got += len(piece)
            return time.perf_counter() - t0

    def serial_prebuffer() -> float:
        """VideoCacheManager.prebufferNextEpisode progressive path."""
        pipe.reset()
        t0 = time.perf_counter()
        offset = 0
        while offset < args.prebuffer_bytes:
            end = min(offset + args.chunk - 1, args.prebuffer_bytes - 1)
            fetch_range(base, offset, end)
            offset += args.chunk
        return time.perf_counter() - t0

    def parallel_prebuffer(workers: int = 6) -> float:
        pipe.reset()
        ranges = []
        offset = 0
        while offset < args.prebuffer_bytes:
            end = min(offset + args.chunk - 1, args.prebuffer_bytes - 1)
            ranges.append((offset, end))
            offset += args.chunk
        t0 = time.perf_counter()
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
            list(ex.map(lambda ab: fetch_range(base, ab[0], ab[1]), ranges))
        return time.perf_counter() - t0

    def hls_contention(prefetch_n: int, parallel: int) -> float:
        pipe.reset()
        play = {"s": 0.0}

        def do_play() -> None:
            t0 = time.perf_counter()
            fetch_range(base, 0, args.segment - 1)
            play["s"] = time.perf_counter() - t0

        def do_pref() -> None:
            with concurrent.futures.ThreadPoolExecutor(max_workers=parallel) as ex:
                list(
                    ex.map(
                        lambda i: fetch_range(base, i * args.segment, (i + 1) * args.segment - 1),
                        range(1, prefetch_n + 1),
                    ),
                )

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as ex:
            a = ex.submit(do_play)
            b = ex.submit(do_pref)
            a.result()
            b.result()
        return play["s"]

    def hedge_waste(primary_extra_ms: int = 900, hedge_after_ms: int = 650) -> dict:
        """awaitWithAdaptiveHedge: duplicate Range after hedge delay."""
        pipe.reset()
        downloaded = {"n": 0}
        lock = threading.Lock()

        def primary() -> str:
            time.sleep(primary_extra_ms / 1000.0)
            data = fetch_range(base, 0, args.fast_start - 1)
            with lock:
                downloaded["n"] += len(data)
            return "primary"

        def hedge() -> str:
            data = fetch_range(base, 0, args.fast_start - 1)
            with lock:
                downloaded["n"] += len(data)
            return "hedge"

        t0 = time.perf_counter()
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as ex:
            p = ex.submit(primary)
            time.sleep(hedge_after_ms / 1000.0)
            h = ex.submit(hedge)
            done, _ = concurrent.futures.wait(
                [p, h],
                return_when=concurrent.futures.FIRST_COMPLETED,
            )
            winner = list(done)[0].result()
            for fut in (p, h):
                try:
                    fut.result()
                except Exception:
                    pass
        return {
            "elapsed_s": time.perf_counter() - t0,
            "winner": winner,
            "bytes_downloaded": downloaded["n"],
            "useful_bytes": args.fast_start,
            "waste_ratio": downloaded["n"] / args.fast_start,
        }

    def drop_then_retry() -> dict:
        drop_state["remaining"] = args.drop_first or 1
        t0 = time.perf_counter()
        attempts = 0
        result = "fail"
        for attempt in range(4):
            attempts += 1
            try:
                fetch_range(base, 0, 0)
                fetch_range(base, 0, args.fast_start - 1)
                result = "ok"
                break
            except (urllib.error.URLError, ConnectionError, OSError):
                time.sleep(0.180 * (1 << attempt))
        return {
            "elapsed_s": time.perf_counter() - t0,
            "attempts": attempts,
            "result": result,
        }

    cur = [current_open_ttff() for _ in range(args.repeats)]
    pig = [after_piggyback_faststart() for _ in range(args.repeats)]
    full = [first_byte_full_buffer() for _ in range(args.repeats)]
    stream = [first_byte_streaming() for _ in range(args.repeats)]
    serial = serial_prebuffer()
    parallel = parallel_prebuffer()
    contend = [hls_contention(args.prefetch_n, args.parallel) for _ in range(args.repeats)]
    limited = [hls_contention(2, 2) for _ in range(args.repeats)]
    hedge = hedge_waste()
    dropped = drop_then_retry()

    report = {
        "config": {
            "latency_ms": args.latency_ms,
            "shared_bps": args.shared_bps,
            "chunk": args.chunk,
            "fast_start": args.fast_start,
            "prefetch_n": args.prefetch_n,
            "parallel": args.parallel,
            "prebuffer_bytes": args.prebuffer_bytes,
        },
        "ttff_open_s": {
            "before_probe_then_1mb_mean": mean(cur),
            "after_piggyback_256kb_mean": mean(pig),
            "speedup": mean(cur) / mean(pig) if mean(pig) else None,
        },
        "first_useful_byte_in_chunk_s": {
            "before_body_bytes_mean": mean(full),
            "after_stream_64kb_mean": mean(stream),
            "speedup": mean(full) / mean(stream) if mean(stream) else None,
        },
        "next_episode_prebuffer_s": {
            "before_serial_24mb": serial,
            "after_parallel_x6": parallel,
            "speedup": serial / parallel if parallel else None,
        },
        "hls_first_segment_s": {
            "before_contention_12x8_mean": mean(contend),
            "after_limited_2x2_mean": mean(limited),
            "slowdown_from_prefetch": mean(contend) / mean(limited) if mean(limited) else None,
        },
        "hedge": hedge,
        "dropped_connection": dropped,
    }
    print(json.dumps(report, indent=2))
    httpd.shutdown()


if __name__ == "__main__":
    main()
