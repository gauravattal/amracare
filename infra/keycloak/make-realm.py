#!/usr/bin/env python3
"""DEV-016: turn the development realm (amracare-realm.json) into the realm for a server.

- amracare-web: redirect, web origin and post-logout addresses become https://<web host> only.
- amracare-patient: only the app's own redirect (in.amracare.patient:/callback) stays.
- Demo users (with their known passwords) are removed.
- SSL is required for every address, brute-force protection stays on.

Usage: make-realm.py --web-host app.amracare.in [--in amracare-realm.json] [--out realm.json]
Keycloak imports the result once, on first start (--import-realm); later changes go through the admin console.
"""
import argparse
import json
import re
import sys

HOST = re.compile(r"^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
PATIENT_REDIRECT = "in.amracare.patient:/callback"


def make(realm: dict, web_host: str) -> dict:
    if not HOST.match(web_host):
        raise ValueError(f"not a host name: {web_host!r}")
    origin = f"https://{web_host}"
    out = json.loads(json.dumps(realm))  # deep copy
    out["sslRequired"] = "all"
    out["bruteForceProtected"] = True
    out.pop("users", None)
    seen = set()
    for client in out.get("clients", []):
        cid = client.get("clientId")
        if cid == "amracare-web":
            client["redirectUris"] = [f"{origin}/*"]
            client["webOrigins"] = [origin]
            client.setdefault("attributes", {})["post.logout.redirect.uris"] = f"{origin}/*"
            seen.add(cid)
        elif cid == "amracare-patient":
            client["redirectUris"] = [PATIENT_REDIRECT]
            client["webOrigins"] = []
            client.setdefault("attributes", {})["post.logout.redirect.uris"] = PATIENT_REDIRECT
            seen.add(cid)
    missing = {"amracare-web", "amracare-patient"} - seen
    if missing:
        raise ValueError(f"realm has no client(s) {sorted(missing)}")
    text = json.dumps(out)
    if "localhost" in text:
        raise ValueError("a localhost address is still in the realm")
    return out


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--web-host", required=True)
    ap.add_argument("--in", dest="src", default="infra/keycloak/amracare-realm.json")
    ap.add_argument("--out", default="-")
    a = ap.parse_args()
    with open(a.src, encoding="utf-8") as f:
        realm = make(json.load(f), a.web_host)
    text = json.dumps(realm, indent=2, ensure_ascii=False) + "\n"
    if a.out == "-":
        sys.stdout.write(text)
    else:
        with open(a.out, "w", encoding="utf-8") as f:
            f.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
