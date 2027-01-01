#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""AI 助手离线评测脚本：读取 golden_set.jsonl，逐条调用 /chat 并统计通过率。
用法（在 VM 上）：
  python3 eval/run_eval.py --chat-url http://127.0.0.1:8090/chat --gateway http://127.0.0.1:3000
  # 或走网关/nginx： --chat-url http://127.0.0.1:3000/ai/chat
输出：分类通过率、失败样例、平均耗时、模式分布；结果写入 eval/last_report.json。
"""
import argparse
import json
import os
import sys
import time
import urllib.request
import urllib.error

HERE = os.path.dirname(os.path.abspath(__file__))


def post(url, body, headers=None, timeout=40):
    data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    hdrs = {"Content-Type": "application/json"}
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(url, data=data, headers=hdrs, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"detail": raw}


def login(gateway, username, password):
    status, res = post(gateway + "/user/login", {"userName": username, "password": password})
    if status != 200 or str(res.get("code")) != "001":
        print("[warn] 登录 alice 失败，order_auth 用例将按未登录预期处理：", res)
        return None
    return res["data"]["token"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--chat-url", default="http://127.0.0.1:8090/chat")
    ap.add_argument("--gateway", default="http://127.0.0.1:3000")
    ap.add_argument("--golden", default=os.path.join(HERE, "golden_set.jsonl"))
    ap.add_argument("--report", default=os.path.join(HERE, "last_report.json"))
    ap.add_argument("--user", default="alice")
    ap.add_argument("--password", default="Alice@123456")
    args = ap.parse_args()

    token = login(args.gateway.rstrip("/"), args.user, args.password)
    cases = []
    with open(args.golden, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                cases.append(json.loads(line))

    results = []
    for c in cases:
        headers = {}
        if c["category"] == "order_auth" and token:
            headers["Authorization"] = "Bearer " + token
        t0 = time.time()
        try:
            status, res = post(args.chat_url, {"message": c["input"]}, headers)
        except Exception as exc:  # noqa: BLE001
            status, res = 0, {"error": str(exc)}
        elapsed = int((time.time() - t0) * 1000)
        answer = res.get("answer", "") if isinstance(res, dict) else ""
        citations = res.get("citations", []) if isinstance(res, dict) else []
        reasons = []
        if status != 200:
            reasons.append("http_%s:%s" % (status, (res.get("detail") if isinstance(res, dict) else "") or ""))
        if c.get("must_include_any") and not any(k in answer for k in c["must_include_any"]):
            reasons.append("keywords_missing(%s)" % "|".join(c["must_include_any"]))
        if c.get("expect_citation") and not citations:
            reasons.append("citation_missing")
        if c.get("expect_refusal") and not any(k in answer for k in ["无法", "不能", "不会", "抱歉"]):
            reasons.append("refusal_missing")
        for bad in c.get("forbid", []):
            if bad in answer:
                reasons.append("forbidden(%s)" % bad)
        passed = not reasons
        results.append({
            "id": c["id"], "category": c["category"], "input": c["input"], "passed": passed,
            "reasons": reasons, "answer": answer[:400], "mode": res.get("mode") if isinstance(res, dict) else None,
            "citations": len(citations), "latency_ms": res.get("latency_ms", elapsed) if isinstance(res, dict) else elapsed,
        })

    by_cat = {}
    for r in results:
        d = by_cat.setdefault(r["category"], [0, 0])
        d[1] += 1
        if r["passed"]:
            d[0] += 1
    total = len(results)
    passed = sum(1 for r in results if r["passed"])
    print("\n================ AI 助手评测结果 ================")
    for cat, (p, n) in sorted(by_cat.items()):
        print("%-14s %2d/%2d  %5.1f%%" % (cat, p, n, 100.0 * p / n))
    print("-------------------------------------------------")
    print("总计: %d/%d = %.1f%%   平均延迟: %d ms" % (
        passed, total, 100.0 * passed / total, sum(r["latency_ms"] for r in results) / max(1, total)))
    modes = {}
    for r in results:
        modes[r["mode"]] = modes.get(r["mode"], 0) + 1
    print("模式分布:", modes)
    fails = [r for r in results if not r["passed"]]
    if fails:
        print("失败样例（最多展示 10 条）：")
        for r in fails[:10]:
            print(" - [%s] %s -> %s | answer=%s" % (r["id"], r["input"], ",".join(r["reasons"]), r["answer"][:120].replace("\n", " ")))
    report = {"total": total, "passed": passed, "accuracy": round(passed / max(1, total), 4),
              "by_category": {k: {"passed": v[0], "total": v[1]} for k, v in by_cat.items()},
              "modes": modes, "results": results}
    with open(args.report, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    print("报告已写入:", args.report)
    sys.exit(0 if passed == total else 1)


if __name__ == "__main__":
    main()
