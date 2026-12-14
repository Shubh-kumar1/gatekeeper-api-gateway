"""Run against the disposable release CI stack with an empty PostgreSQL database."""
import json
import os
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

CONTROL = "http://127.0.0.1:18082"
GATEWAY = "http://127.0.0.1:8080"


def request(method, url, data=None, token=None, key=None):
    headers = {"Content-Type": "application/json"} if data is not None else {}
    if key:
        headers["X-API-Key"] = key
    if token:
        headers["Authorization"] = "Bearer " + token
    payload = None if data is None else json.dumps(data).encode()
    try:
        response = urlopen(Request(url, data=payload, method=method, headers=headers), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        return response.status, response.headers, response.read()


def api(method, path, status, data=None, token=None):
    result, _, body = request(method, CONTROL + path, data, token)
    assert result == status, (method, path, result, status)
    return json.loads(body) if body else None


def login(user, password):
    return api("POST", "/api/auth/login", 200, {"username": user, "password": password})["token"]


def ready(url):
    for _ in range(90):
        try:
            if request("GET", url)[0] == 200:
                return
        except (OSError, URLError):
            pass
        time.sleep(2)
    raise RuntimeError("Application unavailable: " + url)


ready(CONTROL + "/console/index.html")
ready(GATEWAY + "/health")
assert request("GET", CONTROL + "/api/tenant/history")[0] == 401
assert request("GET", CONTROL + "/api/tenant/traffic")[0] == 401
operator = login("platform-admin", os.environ["GATEKEEPER_PLATFORM_PASSWORD"])
tenant_password = os.environ["CI_TENANT_PASSWORD"]
org = api("POST", "/api/platform/organizations", 201, {"name": "Release checks", "slug": "release"}, operator)
org_path = "/api/platform/organizations/" + str(org["id"])
api("PATCH", org_path + "/status", 200, {"status": "ACTIVE"}, operator)
api("POST", org_path + "/tenant-admin", 201, {"username": "release-admin", "password": tenant_password}, operator)
tenant = login("release-admin", tenant_password)
catalog = api("POST", "/api/tenant/routes", 201, {
    "routeId": "release-catalog", "name": "Catalog", "pathPattern": "/release/catalog",
    "targetBaseUrl": "http://upstream", "targetPathPrefix": "/", "allowedMethods": ["GET"],
    "active": True, "responseTimeoutMs": 5000, "requestsPerMinute": 100
}, tenant)
private = api("POST", "/api/tenant/routes", 201, {
    "routeId": "private-status", "name": "Private status", "pathPattern": "/release/private",
    "targetBaseUrl": "http://upstream", "targetPathPrefix": "/", "allowedMethods": ["GET"],
    "active": True, "responseTimeoutMs": 5000, "requestsPerMinute": 60
}, tenant)
path = "/release/status"
api("POST", "/api/tenant/routes", 201, {
    "routeId": "release-status", "name": "Release status", "pathPattern": path,
    "targetBaseUrl": "http://upstream", "targetPathPrefix": "/", "allowedMethods": ["GET"],
    "active": True, "responseTimeoutMs": 5000, "requestsPerMinute": 2
}, tenant)

for _ in range(50):
    status, _, _ = request("GET", GATEWAY + path)
    if status == 200:
        break
    assert status == 404, ("gateway", status)
    time.sleep(1)
else:
    raise RuntimeError("Gateway did not load the route")
assert request("GET", GATEWAY + path)[0] == 200
status, headers, _ = request("GET", GATEWAY + path)
assert status == 429 and int(headers["Retry-After"]) > 0
for _ in range(10):
    rows = api("GET", "/api/tenant/traffic", 200, token=tenant)
    if any(row["id"] == headers["X-GateKeeper-Request-Id"] and row["status"] == 429 for row in rows):
        break
    time.sleep(1)
else:
    raise RuntimeError("Tenant history is missing the rate-limit response")
print("Verified sign-in, forwarding, Redis rate limiting and scoped traffic history")

for _ in range(45):
    stored = api("GET", "/api/tenant/history", 200, token=tenant)
    if any(row["_id"] == 429 and row["count"] >= 1 for row in stored):
        break
    time.sleep(1)
else:
    raise RuntimeError("No stored rate-limit event in tenant history")

protected = GATEWAY + "/release/private"
assert request("GET", protected)[0] == 401
key = api("POST", "/api/tenant/keys", 201, {"route": private["id"]}, tenant)
assert request("GET", protected, key=key["secret"])[0] == 200
api("DELETE", "/api/tenant/keys/" + key["id"], 204, token=tenant)
assert request("GET", protected, key=key["secret"])[0] == 401
release = "/api/tenant/releases/" + str(catalog["id"])
target = GATEWAY + "/release/catalog"
change = {"revision": "0", "version": catalog["configurationVersion"], "weight": 20, "ttl": 60}
api("PUT", release, 200, change, tenant)
batch = [request("GET", target) for _ in range(10)]
assert all(status == 200 for status, _, _ in batch)
assert sum(h["X-GateKeeper-Release"] == "green" for _, h, _ in batch) == 2
assert batch[9][1]["X-GateKeeper-Cache"] == "HIT"
assert [request("GET", target + "?down=1")[0] for _ in range(15)] == [200, 200, 200, 200, 500] * 3
assert api("GET", release, 200, token=tenant)["state"]["state"] == "ROLLED_BACK"
assert request("GET", target)[1]["X-GateKeeper-Release"] == "blue"
api("PUT", "/api/tenant/releases/quota", 200, {"limit": 1}, tenant)
assert request("GET", target)[0] == 200
assert request("GET", target)[0] == 429
api("PUT", "/api/tenant/releases/quota", 200, {"limit": 0}, tenant)
api("POST", "/api/auth/logout", 204, token=tenant)
assert request("GET", CONTROL + "/api/tenant/routes", token=tenant)[0] == 401
print("Verified protected route, key revocation and session revocation")
