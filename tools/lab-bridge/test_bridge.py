"""Tests for the lab bridge against a stand-in AmraCare (DEV-096)."""
import http.server, socket, tempfile, threading, time, unittest
import bridge


class FakeAmraCare(http.server.BaseHTTPRequestHandler):
    received = []

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"])).decode()
        FakeAmraCare.received.append((self.headers["X-Analyser-Key"], body))
        answer = "MSH|^~\\&|AMRACARE||ANALYSER||20261227||ACK^R01|A1001|P|2.3.1\rMSA|AA|1001\r" if body.startswith("MSH") else "OK"
        self.send_response(200)
        self.end_headers()
        self.wfile.write(answer.encode())

    def log_message(self, *a):
        pass


def start(protocol, url):
    class A: pass
    a = A()
    a.protocol, a.url, a.key, a.spool = protocol, url, "an_test", tempfile.mkdtemp()
    server = bridge.Server(("127.0.0.1", 0), bridge.Hl7Handler if protocol == "hl7" else bridge.AstmHandler)
    server.cfg = bridge.Config(a)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


class BridgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.web = http.server.HTTPServer(("127.0.0.1", 0), FakeAmraCare)
        threading.Thread(target=cls.web.serve_forever, daemon=True).start()
        cls.url = "http://127.0.0.1:%d" % cls.web.server_port

    def setUp(self):
        FakeAmraCare.received.clear()

    def test_hl7_message_is_posted_and_acknowledged(self):
        server = start("hl7", self.url)
        msg = "MSH|^~\\&|BC-5150|Mindray|||20261227||ORU^R01|1001|P|2.3.1\rOBR|1||A1B2C3D4E5\rOBX|1|NM|718-7^HGB^LN||10.2|g/dL|12-16|L|||F\r"
        with socket.create_connection(server.server_address) as s:
            s.sendall(b"\x0b" + msg.encode() + b"\x1c\r")
            ack = s.recv(4096)
        self.assertIn(b"MSA|AA|1001", ack)
        self.assertEqual(FakeAmraCare.received, [("an_test", msg)])

    def test_astm_frames_with_checksums(self):
        server = start("astm", self.url)
        records = ["H|\\^&|||XL-640", "O|1|B2C3D4E5F6", "R|1|^^^GLU|142|mg/dL|70^110|H"]
        with socket.create_connection(server.server_address) as s:
            s.sendall(bridge.ENQ); self.assertEqual(s.recv(1), bridge.ACK)
            for i, rec in enumerate(records, 1):
                body = ("%d" % (i % 8)).encode() + rec.encode() + b"\r" + bridge.ETX
                bad = i == 2
                check = b"00" if bad else bridge.astm_checksum(body)
                s.sendall(bridge.STX + body + check + b"\r\n")
                if bad:   # a damaged frame is refused, then sent again
                    self.assertEqual(s.recv(1), bridge.NAK)
                    s.sendall(bridge.STX + body + bridge.astm_checksum(body) + b"\r\n")
                self.assertEqual(s.recv(1), bridge.ACK)
            s.sendall(bridge.EOT)
            for _ in range(50):
                if FakeAmraCare.received:
                    break
                time.sleep(0.05)
        self.assertEqual(FakeAmraCare.received, [("an_test", "\r".join(records) + "\r")])

    def test_unreachable_amracare_keeps_the_message(self):
        server = start("hl7", "http://127.0.0.1:9")
        with socket.create_connection(server.server_address) as s:
            s.sendall(b"\x0bMSH|^~\\&|X|Y|||1||ORU^R01|77|P|2.3.1\r\x1c\r")
            ack = s.recv(4096)
        self.assertIn(b"MSA|AE|77", ack)
        self.assertEqual(len(list(server.cfg.spool.glob("*.msg"))), 1)


if __name__ == "__main__":
    unittest.main()
