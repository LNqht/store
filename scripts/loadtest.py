#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
轻量压测脚本（仅用 Python 标准库，Windows / Linux 均可直接运行）。

场景：
  browse   首页/分类/详情 混合只读流量（默认 50 并发 20 秒）
  search   搜索接口（走 ES）流量（默认 30 并发 15 秒）
  oversell 并发下单抢库存：对指定商品以并发请求创建订单，验证“不超卖”
  all      依次跑 browse、search、oversell

用法示例：
  python scripts/loadtest.py --base http://192.168.200.134:3000 browse --threads 50 --duration 20
  python scripts/loadtest.py --base http://192.168.200.134:3000 search --threads 30 --duration 15
  python scripts/loadtest.py --base http://192.168.200.134:3000 oversell --product-id 14 --requests 60

oversell 场景需要：商品当前库存 < 请求数（先把库存用 SQL 调小，例如 20），
账号默认 alice / Alice@123456，可覆盖。结束后打印 JSON 结果，成功订单号一并输出便于清理/取消。
"""
import argparse
import http.client
import json
import random
import sys
import threading
import time
import uuid
from urllib.parse import urlparse


class Client:
    """线程内复用的 keep-alive HTTP 客户端。"""

    def __init__(self, base, timeout=15.0):
        u = urlparse(base)
        self.host = u.hostname
        self.port = u.port or (443 if u.scheme == "https" else 80)
        self.https = u.scheme == "https"
        self.timeout = timeout
        self.conn = None
        self.lock = threading.Lock()

    def _connect(self):
        if self.https:
            return http.client.HTTPSConnection(self.host, self.port, timeout=self.timeout)
        return http.client.HTTPConnection(self.host, self.port, timeout=self.timeout)

    def post(self, path, body=None, token=None):
        payload = json.dumps(body if body is not None else {}).encode("utf-8")
        headers = {"Content-Type": "application/json", "Accept": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        last_err = None
        for attempt in range(2):
            try:
                if self.conn is None:
                    self.conn = self._connect()
                self.conn.request("POST", path, body=payload, headers=headers)
                resp = self.conn.getresponse()
                raw = resp.read()
                status = resp.status
                if status >= 500:
                    last_err = RuntimeError("HTTP %d" % status)
                    self.conn.close()
                    self.conn = None
                    continue
                try:
                    data = json.loads(raw.decode("utf-8"))
                except Exception:
                    data = {"_raw": raw[:200].decode("utf-8", "replace")}
                return status, data
            except Exception as exc:  # noqa: BLE001
                last_err = exc
                try:
                    if self.conn is not None:
                        self.conn.close()
                except Exception:  # noqa: BLE001
                    pass
                self.conn = None
        raise last_err if last_err else RuntimeError("request failed")

    def close(self):
        try:
            if self.conn is not None:
                self.conn.close()
        except Exception:  # noqa: BLE001
            pass


def percentile(sorted_values, p):
    if not sorted_values:
        return 0.0
    k = (len(sorted_values) - 1) * p / 100.0
    f = int(k)
    c = min(f + 1, len(sorted_values) - 1)
    if f == c:
        return sorted_values[f]
    return sorted_values[f] + (sorted_values[c] - sorted_values[f]) * (k - f)


def summarize(name, durations, codes, errors, elapsed):
    lat = sorted(durations)
    total = len(lat)
    ok = sum(1 for c in codes if c == "ok")
    summary = {
        "scenario": name,
        "requests": total,
        "duration_s": round(elapsed, 2),
        "rps": round(total / elapsed, 1) if elapsed > 0 else 0,
        "success": ok,
        "failed": total - ok,
        "error_rate": round((total - ok) / total * 100, 2) if total else 0,
        "latency_ms": {
            "p50": round(percentile(lat, 50), 1),
            "p90": round(percentile(lat, 90), 1),
            "p95": round(percentile(lat, 95), 1),
            "p99": round(percentile(lat, 99), 1),
            "max": round(lat[-1], 1) if lat else 0,
            "avg": round(sum(lat) / total, 1) if total else 0,
        },
        "errors_sample": (errors[:5] if errors else []),
    }
    return summary


def check_biz_code(data):
    """多数业务接口用 code=001 表示成功（也存在直接返回数据的接口）。"""
    if isinstance(data, dict):
        code = data.get("code")
        if code is None:
            return True
        return str(code) == "001"
    return True


# ------------------------------------------------------------------ 读场景
def run_read(client_factory, name, duration, threads, path_fn, body_fn, check_fn, headers_token=None):
    stop_at = time.time() + duration
    lock = threading.Lock()
    durations, codes, errors = [], [], []
    threads_list = []

    def worker(seed):
        rnd = random.Random(seed)
        c = client_factory()
        local_d, local_c, local_e = [], [], []
        try:
            while time.time() < stop_at:
                path, body = path_fn(rnd), None
                body = body_fn(rnd)
                t0 = time.time()
                try:
                    status, data = c.post(path, body, token=headers_token)
                    dt = (time.time() - t0) * 1000.0
                    local_d.append(dt)
                    if status == 200 and check_biz_code(data) and check_fn(data):
                        local_c.append("ok")
                    else:
                        local_c.append("biz_err")
                        local_e.append("%s -> HTTP %s %s" % (path, status, json.dumps(data, ensure_ascii=False)[:160]))
                except Exception as exc:  # noqa: BLE001
                    local_d.append((time.time() - t0) * 1000.0)
                    local_c.append("net_err")
                    local_e.append("%s -> %s" % (path, str(exc)[:160]))
        finally:
            c.close()
        with lock:
            durations.extend(local_d)
            codes.extend(local_c)
            errors.extend(local_e)

    started = time.time()
    for i in range(threads):
        t = threading.Thread(target=worker, args=(i,), daemon=True)
        threads_list.append(t)
        t.start()
    for t in threads_list:
        t.join()
    elapsed = time.time() - started
    return summarize(name, durations, codes, errors, elapsed)


def scenario_browse(base, threads, duration):
    factory = lambda: Client(base)
    paths = ["/product/all", "/product/detail", "/product/category/list"]

    def path_fn(rnd):
        return rnd.choice(paths)

    def body_fn(rnd):
        return None

    def check_fn(data):
        return True

    # 为减少同一请求形态偏差：按权重随机 path/body 组合，这里用简单线程分配
    stop_at = time.time() + duration
    lock = threading.Lock()
    durations, codes, errors = [], [], []

    def worker(seed):
        rnd = random.Random(seed)
        c = factory()
        local_d, local_c, local_e = [], [], []
        try:
            while time.time() < stop_at:
                kind = rnd.random()
                if kind < 0.55:
                    path, body = "/product/all", {"currentPage": rnd.randint(1, 3), "pageSize": 8}
                elif kind < 0.80:
                    path, body = "/product/detail", {"productID": rnd.randint(1, 15)}
                elif kind < 0.92:
                    path, body = "/product/category/list", {}
                else:
                    path, body = "/product/bycategory", {"categoryID": [rnd.randint(1, 4)], "currentPage": 1, "pageSize": 12}
                t0 = time.time()
                try:
                    status, data = c.post(path, body)
                    dt = (time.time() - t0) * 1000.0
                    local_d.append(dt)
                    if status == 200 and check_biz_code(data):
                        local_c.append("ok")
                    else:
                        local_c.append("biz_err")
                        local_e.append("%s -> HTTP %s %s" % (path, status, json.dumps(data, ensure_ascii=False)[:160]))
                except Exception as exc:  # noqa: BLE001
                    local_d.append((time.time() - t0) * 1000.0)
                    local_c.append("net_err")
                    local_e.append("%s -> %s" % (path, str(exc)[:160]))
        finally:
            c.close()
        with lock:
            durations.extend(local_d)
            codes.extend(local_c)
            errors.extend(local_e)

    started = time.time()
    ts = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(threads)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    return summarize("browse", durations, codes, errors, time.time() - started)


def scenario_search(base, threads, duration):
    stop_at = time.time() + duration
    lock = threading.Lock()
    durations, codes, errors = [], [], []
    keywords = ["手机", "Redmi", "电视", "充电", "钢化膜", "洗衣机", "华为", "小米", "耳机", "空调"]

    def worker(seed):
        rnd = random.Random(seed)
        c = Client(base)
        local_d, local_c, local_e = [], [], []
        try:
            while time.time() < stop_at:
                kw = rnd.choice(keywords)
                body = {"search": kw, "currentPage": rnd.randint(1, 2), "pageSize": 8}
                t0 = time.time()
                try:
                    status, data = c.post("/product/search", body)
                    dt = (time.time() - t0) * 1000.0
                    local_d.append(dt)
                    if status == 200 and check_biz_code(data):
                        local_c.append("ok")
                    else:
                        local_c.append("biz_err")
                        local_e.append("/product/search -> HTTP %s %s" % (status, json.dumps(data, ensure_ascii=False)[:160]))
                except Exception as exc:  # noqa: BLE001
                    local_d.append((time.time() - t0) * 1000.0)
                    local_c.append("net_err")
                    local_e.append("/product/search -> %s" % str(exc)[:160])
        finally:
            c.close()
        with lock:
            durations.extend(local_d)
            codes.extend(local_c)
            errors.extend(local_e)

    started = time.time()
    ts = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(threads)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    return summarize("search", durations, codes, errors, time.time() - started)


# ------------------------------------------------------------------ 抢库存场景
def scenario_oversell(base, product_id, requests, user, password, concurrency=None):
    concurrency = concurrency or requests
    # 1) 登录拿 token
    c = Client(base)
    status, data = c.post("/user/login", {"userName": user, "password": password})
    token = ((data or {}).get("data") or {}).get("token") if isinstance(data, dict) else None
    if not token:
        raise RuntimeError("登录失败：%s" % json.dumps(data, ensure_ascii=False)[:200])

    # 2) 并发抢占前对齐一个起点，尽量制造真实并发
    barrier = threading.Barrier(concurrency)
    lock = threading.Lock()
    results = []  # (index, latency_ms, ok, code, msg, order_id)
    codes_counter = {}

    def worker(i):
        cl = Client(base)
        rid = str(uuid.uuid4())
        barrier.wait()
        t0 = time.time()
        try:
            st, resp = cl.post("/order/save", {"request_id": rid, "products": [{"productID": product_id, "num": 1}]}, token=token)
            dt = (time.time() - t0) * 1000.0
            ok = st == 200 and isinstance(resp, dict) and str(resp.get("code")) == "001"
            data_obj = resp.get("data") if isinstance(resp, dict) else None
            order_id = data_obj.get("order_id") if isinstance(data_obj, dict) else None
            msg = (resp.get("msg") if isinstance(resp, dict) else "") or ""
            key = "ok" if ok else ("biz:" + msg[:40])
            with lock:
                results.append((i, dt, ok, st, msg, order_id))
                codes_counter[key] = codes_counter.get(key, 0) + 1
        except Exception as exc:  # noqa: BLE001
            dt = (time.time() - t0) * 1000.0
            with lock:
                results.append((i, dt, False, -1, str(exc)[:80], None))
                codes_counter["net_err"] = codes_counter.get("net_err", 0) + 1
        finally:
            cl.close()

    ts = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(concurrency)]
    started = time.time()
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    elapsed = time.time() - started

    success_orders = [r[5] for r in results if r[2] and r[5]]
    lats = sorted(r[1] for r in results)
    out = {
        "scenario": "oversell",
        "product_id": product_id,
        "concurrent_requests": requests,
        "duration_s": round(elapsed, 2),
        "rps": round(len(results) / elapsed, 1) if elapsed > 0 else 0,
        "success_orders": len(success_orders),
        "failed_requests": len(results) - len(success_orders),
        "result_breakdown": codes_counter,
        "latency_ms": {
            "p50": round(percentile(lats, 50), 1),
            "p95": round(percentile(lats, 95), 1),
            "p99": round(percentile(lats, 99), 1),
            "max": round(lats[-1], 1) if lats else 0,
        },
        "order_ids": success_orders,
    }
    c.close()
    return out


def cancel_orders(base, order_ids, user, password, parallel=8):
    """压测后取消成功订单，释放预扣库存（演示环境清理用）。"""
    c = Client(base)
    status, data = c.post("/user/login", {"userName": user, "password": password})
    token = ((data or {}).get("data") or {}).get("token")
    cancelled, failed = 0, 0
    if order_ids:
        idx = {"i": 0}
        lock = threading.Lock()

        def worker():
            cl = Client(base)
            while True:
                with lock:
                    if idx["i"] >= len(order_ids):
                        break
                    oid = order_ids[idx["i"]]
                    idx["i"] += 1
                try:
                    st, resp = cl.post("/order/cancel", {"order_id": oid}, token=token)
                    ok = st == 200 and isinstance(resp, dict) and str(resp.get("code")) == "001"
                except Exception:  # noqa: BLE001
                    ok = False
                with lock:
                    nonlocal cancelled, failed
                    if ok:
                        cancelled += 1
                    else:
                        failed += 1
            cl.close()

        ts = [threading.Thread(target=worker) for _ in range(min(parallel, len(order_ids)))]
        for t in ts:
            t.start()
        for t in ts:
            t.join()
    c.close()
    return {"cancelled": cancelled, "failed": failed}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:3000", help="网关地址，例如 http://192.168.200.134:3000")
    sub = ap.add_subparsers(dest="cmd", required=True)

    for nm in ("browse", "search", "all"):
        p = sub.add_parser(nm)
        p.add_argument("--threads", type=int, default=50)
        p.add_argument("--duration", type=int, default=20)

    p = sub.add_parser("oversell")
    p.add_argument("--product-id", type=int, required=True)
    p.add_argument("--requests", type=int, default=60)
    p.add_argument("--user", default="alice")
    p.add_argument("--password", default="Alice@123456")

    p = sub.add_parser("cancel")
    p.add_argument("--order-ids", required=True, help="逗号分隔订单号")
    p.add_argument("--user", default="alice")
    p.add_argument("--password", default="Alice@123456")

    args = ap.parse_args()
    base = args.base.rstrip("/")

    if args.cmd == "browse":
        print(json.dumps(scenario_browse(base, args.threads, args.duration), ensure_ascii=False, indent=2))
    elif args.cmd == "search":
        print(json.dumps(scenario_search(base, args.threads, args.duration), ensure_ascii=False, indent=2))
    elif args.cmd == "all":
        res = [scenario_browse(base, args.threads, args.duration), scenario_search(base, max(10, args.threads // 2), max(8, args.duration // 2))]
        print(json.dumps(res, ensure_ascii=False, indent=2))
    elif args.cmd == "oversell":
        print(json.dumps(scenario_oversell(base, args.product_id, args.requests, args.user, args.password), ensure_ascii=False, indent=2))
    elif args.cmd == "cancel":
        ids = [int(x) for x in args.order_ids.split(",") if x.strip()]
        print(json.dumps(cancel_orders(base, ids, args.user, args.password), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # noqa: BLE001
        print("ERROR:", e, file=sys.stderr)
        sys.exit(1)
