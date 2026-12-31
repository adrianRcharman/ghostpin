#!/usr/bin/env python3
"""Zero-dependency CLI client for GhostPin's Local HTTP API."""

import argparse
import hashlib
import json
import os
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request


def validate_base_url(base_url: str) -> str:
    parsed = urllib.parse.urlparse(base_url)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError(f"Only http:// and https:// URLs are allowed (got: {base_url!r})")
    return base_url.rstrip("/")


def build_ssl_context(insecure: bool, pin_sha256: str) -> ssl.SSLContext | None:
    if not insecure and not pin_sha256:
        return None
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    return ctx


def verify_pinned_cert(base_url: str, pin_sha256: str) -> None:
    parsed = urllib.parse.urlparse(base_url)
    if parsed.scheme != "https" or not pin_sha256:
        return
    port = parsed.port or 443
    pem = ssl.get_server_certificate((parsed.hostname, port))
    der = ssl.PEM_cert_to_DER_cert(pem)
    actual = ":".join(f"{b:02X}" for b in hashlib.sha256(der).digest())
    expected = pin_sha256.strip().upper()
    if actual != expected:
        print(f"TLS fingerprint mismatch!\n  Expected: {expected}\n  Actual:   {actual}", file=sys.stderr)
        sys.exit(2)


def request(
    base_url: str,
    path: str,
    token: str = "",
    body: dict | None = None,
    ssl_ctx: ssl.SSLContext | None = None,
) -> dict | list:
    url = validate_base_url(base_url) + path
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(
        url, data=data, headers=headers, method="POST" if data is not None else "GET"
    )
    try:
        with urllib.request.urlopen(req, timeout=10, context=ssl_ctx) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        print(f"HTTP {e.code}: {e.read().decode('utf-8', errors='replace')}", file=sys.stderr)
        sys.exit(1)
    except Exception as e:
        print(f"Request failed: {e}", file=sys.stderr)
        sys.exit(1)


def main() -> None:
    parser = argparse.ArgumentParser(description="Control GhostPin Android app over HTTP(S)")
    parser.add_argument("--host", default="http://127.0.0.1:8765", help="GhostPin server URL (http/https)")
    parser.add_argument(
        "--token",
        default="",
        help="Bearer API token (prefer GHOSTPIN_TOKEN env var to avoid exposing in process lists)",
    )
    parser.add_argument("--insecure", action="store_true", help="Skip TLS verification for self-signed LAN certs")
    parser.add_argument("--pin-sha256", default="", help="Expected SHA-256 cert fingerprint (AA:BB:...)")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="Show live telemetry status")
    sub.add_parser("pause", help="Pause active spoofing")
    sub.add_parser("resume", help="Resume paused spoofing")
    sub.add_parser("stop", help="Emergency Kill Stop (restore real GPS)")
    sub.add_parser("favorites", help="List saved favorites")
    sub.add_parser("routes", help="List saved routes")
    sub.add_parser("route-stop", help="Stop active route playback (keep pin active)")
    sub.add_parser("profiles", help="List use-case profiles")

    tp = sub.add_parser("teleport", help="Teleport to latitude/longitude")
    tp.add_argument("lat", type=float)
    tp.add_argument("lng", type=float)
    tp.add_argument("--name", default="CLI Teleport")

    mv = sub.add_parser("move", help="Step along bearing in meters")
    mv.add_argument("bearing", type=float, help="Degrees (0=N, 90=E, 180=S, 270=W)")
    mv.add_argument("distance", type=float, help="Meters")

    sp = sub.add_parser("speed", help="Set movement speed in km/h")
    sp.add_argument("kmh", type=float)

    rs = sub.add_parser("route-start", help="Start a saved route by ID")
    rs.add_argument("route_id", type=int)
    rs.add_argument("--speed", type=float, default=None, help="Optional speed override in km/h")
    rs.add_argument("--loop", choices=["STOP", "LOOP", "PING_PONG"], default=None)

    sc = sub.add_parser("scrub", help="Scrub active route progress (0.0..1.0)")
    sc.add_argument("fraction", type=float)

    pt = sub.add_parser("patrol", help="Start geofence patrol around center")
    pt.add_argument("lat", type=float)
    pt.add_argument("lng", type=float)
    pt.add_argument("radius", type=float, help="Radius in meters")
    pt.add_argument("--speed", type=float, default=None)

    ap = sub.add_parser("apply-profile", help="Apply a profile by ID or name")
    ap.add_argument("profile", help="Numeric profile ID or profile name")

    w = sub.add_parser("watch", help="Watch live telemetry continuously")
    w.add_argument("--interval", type=float, default=1.0, help="Polling interval seconds")

    args = parser.parse_args()
    try:
        base_url = validate_base_url(args.host)
    except ValueError as err:
        print(str(err), file=sys.stderr)
        sys.exit(2)

    token = os.environ.get("GHOSTPIN_TOKEN", "")
    if args.token:
        print("Warning: passing --token on CLI exposes it in process lists; prefer GHOSTPIN_TOKEN.", file=sys.stderr)
        token = args.token

    if args.pin_sha256:
        verify_pinned_cert(base_url, args.pin_sha256)
    ssl_ctx = build_ssl_context(args.insecure, args.pin_sha256)

    if args.cmd == "watch":
        try:
            while True:
                st = request(base_url, "/api/status", token, ssl_ctx=ssl_ctx)
                print(json.dumps(st), flush=True)
                time.sleep(max(0.2, args.interval))
        except KeyboardInterrupt:
            return

    if args.cmd == "status":
        res = request(base_url, "/api/status", token, ssl_ctx=ssl_ctx)
    elif args.cmd == "teleport":
        res = request(base_url, "/api/teleport", token, {"lat": args.lat, "lng": args.lng, "name": args.name}, ssl_ctx)
    elif args.cmd == "move":
        res = request(base_url, "/api/move", token, {"bearing": args.bearing, "distance_meters": args.distance}, ssl_ctx)
    elif args.cmd == "speed":
        res = request(base_url, "/api/speed", token, {"speed_kmh": args.kmh}, ssl_ctx)
    elif args.cmd == "pause":
        res = request(base_url, "/api/pause", token, {}, ssl_ctx)
    elif args.cmd == "resume":
        res = request(base_url, "/api/resume", token, {}, ssl_ctx)
    elif args.cmd == "stop":
        res = request(base_url, "/api/stop", token, {}, ssl_ctx)
    elif args.cmd == "favorites":
        res = request(base_url, "/api/favorites", token, ssl_ctx=ssl_ctx)
    elif args.cmd == "routes":
        res = request(base_url, "/api/routes", token, ssl_ctx=ssl_ctx)
    elif args.cmd == "route-start":
        body = {"route_id": args.route_id}
        if args.speed is not None:
            body["speed_kmh"] = args.speed
        if args.loop is not None:
            body["loop_mode"] = args.loop
        res = request(base_url, "/api/route/start", token, body, ssl_ctx)
    elif args.cmd == "route-stop":
        res = request(base_url, "/api/route/stop", token, {}, ssl_ctx)
    elif args.cmd == "scrub":
        res = request(base_url, "/api/route/scrub", token, {"fraction": args.fraction}, ssl_ctx)
    elif args.cmd == "patrol":
        body = {"lat": args.lat, "lng": args.lng, "radius_meters": args.radius}
        if args.speed is not None:
            body["speed_kmh"] = args.speed
        res = request(base_url, "/api/patrol/start", token, body, ssl_ctx)
    elif args.cmd == "profiles":
        res = request(base_url, "/api/profiles", token, ssl_ctx=ssl_ctx)
    elif args.cmd == "apply-profile":
        body = {"profile_id": int(args.profile)} if args.profile.isdigit() else {"name": args.profile}
        res = request(base_url, "/api/profile/apply", token, body, ssl_ctx)
    else:
        parser.error(f"Unknown command: {args.cmd}")
        return

    print(json.dumps(res, indent=2))


if __name__ == "__main__":
    main()
