#!/usr/bin/env python3
"""Zero-dependency CLI client for GhostPin's Local HTTP API."""

import argparse
import json
import sys
import urllib.request
import urllib.error


def request(base_url: str, path: str, token: str = "", body: dict | None = None) -> dict:
    url = base_url.rstrip("/") + path
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, headers=headers, method="POST" if data is not None else "GET")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        print(f"HTTP {e.code}: {e.read().decode('utf-8', errors='replace')}", file=sys.stderr)
        sys.exit(1)
    except Exception as e:
        print(f"Request failed: {e}", file=sys.stderr)
        sys.exit(1)


def main() -> None:
    parser = argparse.ArgumentParser(description="Control GhostPin Android app over HTTP")
    parser.add_argument("--host", default="http://127.0.0.1:8765", help="GhostPin server URL")
    parser.add_argument("--token", default="", help="Optional Bearer API token")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="Show live telemetry status")
    sub.add_parser("pause", help="Pause active spoofing")
    sub.add_parser("resume", help="Resume paused spoofing")
    sub.add_parser("stop", help="Emergency Kill Stop (restore real GPS)")
    sub.add_parser("favorites", help="List saved favorites")
    sub.add_parser("routes", help="List saved routes")

    tp = sub.add_parser("teleport", help="Teleport to latitude/longitude")
    tp.add_argument("lat", type=float)
    tp.add_argument("lng", type=float)
    tp.add_argument("--name", default="CLI Teleport")

    mv = sub.add_parser("move", help="Step along bearing in meters")
    mv.add_argument("bearing", type=float, help="Degrees (0=N, 90=E, 180=S, 270=W)")
    mv.add_argument("distance", type=float, help="Meters")

    sp = sub.add_parser("speed", help="Set movement speed in km/h")
    sp.add_argument("kmh", type=float)

    args = parser.parse_args()
    if args.cmd == "status":
        res = request(args.host, "/api/status", args.token)
    elif args.cmd == "teleport":
        res = request(args.host, "/api/teleport", args.token, {"lat": args.lat, "lng": args.lng, "name": args.name})
    elif args.cmd == "move":
        res = request(args.host, "/api/move", args.token, {"bearing": args.bearing, "distance_meters": args.distance})
    elif args.cmd == "speed":
        res = request(args.host, "/api/speed", args.token, {"speed_kmh": args.kmh})
    elif args.cmd == "pause":
        res = request(args.host, "/api/pause", args.token, {})
    elif args.cmd == "resume":
        res = request(args.host, "/api/resume", args.token, {})
    elif args.cmd == "stop":
        res = request(args.host, "/api/stop", args.token, {})
    elif args.cmd == "favorites":
        res = request(args.host, "/api/favorites", args.token)
    elif args.cmd == "routes":
        res = request(args.host, "/api/routes", args.token)
    else:
        parser.error(f"Unknown command: {args.cmd}")
        return

    print(json.dumps(res, indent=2))


if __name__ == "__main__":
    main()
