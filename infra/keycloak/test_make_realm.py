"""Run: python3 -m unittest discover -s infra/keycloak  (CI job "infra")."""
import json
import pathlib
import unittest
import importlib.util

HERE = pathlib.Path(__file__).parent
spec = importlib.util.spec_from_file_location("make_realm", HERE / "make-realm.py")
make_realm = importlib.util.module_from_spec(spec)
spec.loader.exec_module(make_realm)
DEV = json.loads((HERE / "amracare-realm.json").read_text(encoding="utf-8"))
SECRET = "server-secret-0123456789abcdef"


def client(realm, cid):
    return next(c for c in realm["clients"] if c["clientId"] == cid)


class MakeRealmTest(unittest.TestCase):
    def test_server_addresses_only(self):
        r = make_realm.make(DEV, "app.amracare.in", SECRET)
        web = client(r, "amracare-web")
        self.assertEqual(web["redirectUris"], ["https://app.amracare.in/*"])
        self.assertEqual(web["webOrigins"], ["https://app.amracare.in"])
        self.assertEqual(web["attributes"]["post.logout.redirect.uris"], "https://app.amracare.in/*")
        self.assertEqual(client(r, "amracare-patient")["redirectUris"], ["in.amracare.patient:/callback"])
        self.assertNotIn("localhost", json.dumps(r))

    def test_no_demo_users_and_strict_settings(self):
        r = make_realm.make(DEV, "app.amracare.in", SECRET)
        self.assertEqual([u["username"] for u in r["users"]], ["service-account-amracare-backend"])   # demo users gone
        self.assertNotIn("password", json.dumps(r["users"]))
        self.assertEqual(r["sslRequired"], "all")
        self.assertTrue(r["bruteForceProtected"])

    def test_keeps_flows_roles_and_mappers(self):
        r = make_realm.make(DEV, "app.amracare.in", SECRET)
        self.assertEqual(r["browserFlow"], DEV["browserFlow"])
        self.assertEqual([x["name"] for x in r["roles"]["realm"]], [x["name"] for x in DEV["roles"]["realm"]])
        self.assertEqual(client(r, "amracare-patient")["protocolMappers"], client(DEV, "amracare-patient")["protocolMappers"])
        self.assertEqual(DEV["users"][0]["username"], "demo.doctor")  # the input is not changed

    def test_backend_service_account_gets_the_server_secret(self):
        r = make_realm.make(DEV, "app.amracare.in", SECRET)
        backend = client(r, "amracare-backend")
        self.assertEqual(backend["secret"], SECRET)
        self.assertTrue(backend["serviceAccountsEnabled"])
        self.assertFalse(backend["standardFlowEnabled"] or backend["directAccessGrantsEnabled"] or backend["publicClient"])
        roles = r["users"][0]["clientRoles"]["realm-management"]
        self.assertEqual(sorted(roles), ["manage-users", "query-users", "view-realm", "view-users"])   # users only, not the realm
        self.assertNotIn("change-me", json.dumps(r))
        for weak in ["", "short", "change-me-local-only-but-long-enough"]:
            with self.assertRaises(ValueError, msg=weak):
                make_realm.make(DEV, "app.amracare.in", weak)

    def test_refuses_bad_host_names(self):
        for bad in ["", "localhost", "https://app.amracare.in", "app.amracare.in/x", "APP.amracare.in"]:
            with self.assertRaises(ValueError, msg=bad):
                make_realm.make(DEV, bad, SECRET)


if __name__ == "__main__":
    unittest.main()
