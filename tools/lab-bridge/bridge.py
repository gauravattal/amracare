#!/usr/bin/env python3
"""AmraCare lab bridge (DEV-096, handbook 9bl).

Runs on the lab PC next to the analyser. Speaks the analyser's protocol on a TCP port (or a serial port through a
TCP-serial adapter) and posts each complete message to AmraCare with the analyser's key, which the admin got once
when adding the analyser (Lab, Analysers).

  HL7 v2 over MLLP (Mindray BC-5150/BC-6000 and most haematology analysers): each message framed <VT>...<FS><CR>;
  the bridge answers with AmraCare's ACK, so the analyser knows the result arrived.
  ASTM E1381/E1394 (Erba/Transasia XL-series and most biochemistry analysers): ENQ, numbered STX frames with a
  checksum, EOT; the bridge ACKs each good frame (NAK for a bad checksum, the analyser sends it again) and posts the
  joined records at EOT.

Standard library only (Python 3.9+). Settings by flags or the same names in the environment:
  --protocol hl7|astm   --listen 0.0.0.0:5100   --url https://api.amracare.in   --key an_...
If AmraCare cannot be reached the message is kept in --spool (a folder) and sent again every minute; for HL7 the
analyser gets an AE so it keeps its own copy too.
"""
import argparse, os, socket, socketserver, sys, threading, time, urllib.error, urllib.request, uuid, pathlib

VT, FS, CR = b"\x0b", b"\x1c", b"\x0d"
ENQ, ACK, NAK, EOT, STX, ETX, ETB = b"\x05", b"\x06", b"\x15", b"\x04", b"\x02", b"\x03", b"\x17"


class Config:
    def __init__(self, a):
        self.protocol, self.url, self.key = a.protocol, a.url.rstrip("/"), a.key
        self.spool = pathlib.Path(a.spool)
        self.spool.mkdir(parents=True, exist_ok=True)


def post(cfg, message: str) -> tuple:
    """Posts one message; returns (ok, answer text). Network failures and 5xx are (False, reason)."""
    req = urllib.request.Request(cfg.url + "/api/lab-bridge/messages", data=message.encode("utf-8"), method="POST",
                                 headers={"Content-Type": "text/plain; charset=utf-8", "X-Analyser-Key": cfg.key})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return True, r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        return (e.code < 500), e.read().decode("utf-8", "replace")
    except (urllib.error.URLError, OSError) as e:
        return False, str(e)


def deliver(cfg, message: str) -> tuple:
    ok, answer = post(cfg, message)
    if not ok:
        name = cfg.spool / ("%d-%s.msg" % (time.time(), uuid.uuid4().hex[:8]))
        name.write_text(message, encoding="utf-8")
        log("AmraCare not reached, kept %s: %s" % (name.name, answer))
    return ok, answer


def resend_loop(cfg):
    while True:
        time.sleep(60)
        for f in sorted(cfg.spool.glob("*.msg")):
            ok, answer = post(cfg, f.read_text(encoding="utf-8"))
            if not ok:
                break
            f.unlink()
            log("sent %s" % f.name)


def log(text):
    print(time.strftime("%Y-%m-%d %H:%M:%S"), text, flush=True)


def hl7_ack_error(message: str, text: str) -> bytes:
    control = ""
    for seg in message.split("\r"):
        if seg.startswith("MSH"):
            f = seg.split(seg[3])
            control = f[9] if len(f) > 9 else ""
    return ("MSH|^~\\&|AMRACARE-BRIDGE||ANALYSER||%s||ACK^R01|B%s|P|2.3.1\rMSA|AE|%s|%s\r" % (
        time.strftime("%Y%m%d%H%M%S"), control, control, text.replace("|", " ")[:80])).encode("utf-8")


class Hl7Handler(socketserver.BaseRequestHandler):
    def handle(self):
        cfg, buf = self.server.cfg, b""
        while True:
            data = self.request.recv(65536)
            if not data:
                return
            buf += data
            while FS + CR in buf:
                frame, buf = buf.split(FS + CR, 1)
                message = frame.split(VT, 1)[-1].decode("utf-8", "replace")
                ok, answer = deliver(cfg, message)
                reply = answer.encode("utf-8") if ok and answer.startswith("MSH") else hl7_ack_error(message, answer if not ok else "refused: " + answer)
                self.request.sendall(VT + reply + FS + CR)
                log("HL7 message: %s" % ("delivered" if ok else "kept to send later"))


def astm_checksum(body: bytes) -> bytes:
    return ("%02X" % (sum(body) % 256)).encode("ascii")


class AstmHandler(socketserver.BaseRequestHandler):
    def handle(self):
        cfg, buf, records, partial = self.server.cfg, b"", [], b""
        while True:
            data = self.request.recv(65536)
            if not data:
                return
            buf += data
            while buf:
                c = buf[:1]
                if c == ENQ:
                    buf, records, partial = buf[1:], [], b""
                    self.request.sendall(ACK)
                elif c == EOT:
                    buf = buf[1:]
                    if records:
                        ok, answer = deliver(cfg, "\r".join(records) + "\r")
                        log("ASTM message: %s" % ("delivered" if ok else "kept to send later"))
                    records = []
                elif c == STX:
                    end = min([i for i in (buf.find(ETX), buf.find(ETB)) if i != -1], default=-1)
                    if end == -1 or len(buf) < end + 5:
                        break   # wait for the rest of the frame: ETX/ETB, two checksum characters, CR LF
                    body, check = buf[1:end + 1], buf[end + 1:end + 3]
                    buf = buf[end + 5:]
                    if astm_checksum(body) != check.upper():
                        self.request.sendall(NAK)
                        continue
                    text = body[1:-1]   # drop the frame number and ETX/ETB
                    partial += text
                    if body.endswith(ETX):
                        for rec in partial.decode("latin-1").split("\r"):
                            if rec:
                                records.append(rec)
                        partial = b""
                    self.request.sendall(ACK)
                else:
                    buf = buf[1:]


class Server(socketserver.ThreadingMixIn, socketserver.TCPServer):
    allow_reuse_address = True
    daemon_threads = True


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--protocol", default=os.environ.get("PROTOCOL", "hl7"), choices=["hl7", "astm"])
    p.add_argument("--listen", default=os.environ.get("LISTEN", "0.0.0.0:5100"))
    p.add_argument("--url", default=os.environ.get("URL", "https://api.amracare.in"))
    p.add_argument("--key", default=os.environ.get("KEY"))
    p.add_argument("--spool", default=os.environ.get("SPOOL", os.path.join(os.path.expanduser("~"), "amracare-lab-bridge-spool")))
    a = p.parse_args(argv)
    if not a.key:
        p.error("--key is required (the analyser's key from AmraCare)")
    cfg = Config(a)
    host, port = a.listen.rsplit(":", 1)
    server = Server((host, int(port)), Hl7Handler if a.protocol == "hl7" else AstmHandler)
    server.cfg = cfg
    threading.Thread(target=resend_loop, args=(cfg,), daemon=True).start()
    log("AmraCare lab bridge: %s on %s, sending to %s" % (a.protocol.upper(), a.listen, cfg.url))
    server.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
