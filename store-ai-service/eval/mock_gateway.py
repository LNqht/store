#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""离线 mock 网关（仅用于 CI / 本地无中间件时跑 AI 评测）：
实现 AI 服务用到的只读接口子集：/user/login、/product/search、/product/bycategory、
/product/all、/product/detail、/product/category/list、/order/list。
数据与 sql/init_full.sql 的演示种子保持一致（15 个商品）。
用法：python3 eval/mock_gateway.py [port]
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CATEGORIES = [
    {"category_id": 1, "category_name": "手机"},
    {"category_id": 2, "category_name": "电脑"},
    {"category_id": 3, "category_name": "家电"},
    {"category_id": 4, "category_name": "配件"},
]


def _p(pid, name, cat, title, intro, price, selling, num, sales):
    return {"product_id": pid, "product_name": name, "category_id": str(cat), "product_title": title,
            "product_intro": intro, "product_picture": "/public/imgs/demo.jpg", "product_price": price,
            "product_selling_price": selling, "product_num": num, "product_sales": sales}


PRODUCTS = [
    _p(1, "华为 Pura 70", 1, "超高速风驰闪拍 | 第二代昆仑玻璃", "华为 Pura 70 手机，12GB+256GB 示例配置。", 5999.00, 5499.00, 120, 88),
    _p(2, "华为 Pura 70 Pro", 1, "影像旗舰 | 鸿蒙系统", "华为 Pura 70 Pro 手机，12GB+512GB 示例配置。", 6999.00, 6499.00, 80, 56),
    _p(3, "iQOO Neo9", 1, "双芯性能旗舰 | 120W 快充", "iQOO Neo9 手机，16GB+256GB 示例配置。", 2599.00, 2299.00, 200, 173),
    _p(4, "iQOO Neo9 Pro", 1, "天玑旗舰 | 电竞屏", "iQOO Neo9 Pro 手机，12GB+512GB 示例配置。", 3299.00, 2999.00, 150, 91),
    _p(5, "Redmi K30 5G", 1, "双模 5G | 120Hz 流速屏", "Redmi K30 5G 手机，8GB+128GB 示例配置。", 2299.00, 1999.00, 100, 67),
    _p(6, "Redmi Note 8", 1, "4800 万全场景四摄", "Redmi Note 8 手机，6GB+128GB 示例配置。", 1199.00, 999.00, 300, 255),
    _p(7, "小米电视 4A 32 英寸", 3, "高清智能电视 | 海量内容", "小米电视 4A 32 英寸，1GB+4GB 示例配置。", 1199.00, 999.00, 60, 42),
    _p(8, "小米电视 4A 65 英寸", 3, "4K 超高清 | 人工智能语音", "小米电视 4A 65 英寸，2GB+8GB 示例配置。", 2999.00, 2699.00, 40, 21),
    _p(9, "米家洗烘一体机 10kg", 3, "洗烘一体 | 10kg 大容量", "米家互联网洗烘一体机 10kg 演示商品。", 2299.00, 1999.00, 30, 12),
    _p(10, "米家空调 F3W1", 3, "新一级能效 | 智能控温", "米家空调 F3W1 演示商品。", 2699.00, 2399.00, 35, 9),
    _p(11, "小米移动电源 10000mAh", 4, "双向快充 | 轻薄便携", "小米移动电源 10000mAh 演示商品。", 89.00, 69.00, 500, 420),
    _p(12, "小米 60W 充电器", 4, "60W 快充 | 智能输出", "小米 60W 充电器演示商品。", 99.00, 79.00, 300, 180),
    _p(13, "小米 9 保护壳", 4, "防摔防刮 | 亲肤手感", "小米 9 保护壳演示商品。", 39.00, 29.00, 400, 310),
    _p(14, "小米 CC9 钢化膜", 4, "全屏覆盖 | 防指纹", "小米 CC9 钢化膜演示商品。", 49.00, 35.00, 250, 130),
    _p(15, "Redmi Note 8 Pro", 1, "6400 万四摄 | 液冷游戏芯", "Redmi Note 8 Pro 手机，6GB+128GB 示例配置。", 1399.00, 1199.00, 200, 141),
]

ORDERS = [[{
    "order_id": 20261231000001, "user_id": 1, "product_id": 1, "product_num": 1, "product_price": 5499.00,
    "order_time": 1798718400000, "product_name": "华为 Pura 70",
    "product_picture": "/public/imgs/phone/HUAWEIPura70.jpg", "pay_status": "PAID", "total_amount": 5499.00,
}]]


def _text(p):
    return " ".join(str(p.get(k, "")) for k in ("product_name", "product_title", "product_intro")).lower()


def _search(body):
    q = str(body.get("search") or "").strip().lower()
    limit = int(body.get("pageSize") or 12)
    if not q:
        matched = PRODUCTS
    else:
        tokens = [t for t in q.split() if t]
        matched = [p for p in PRODUCTS if any(t in _text(p) for t in tokens)]
    return {"code": "001", "total": len(matched), "data": matched[:limit]}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):  # 静默日志
        pass

    def _send(self, obj, status=200):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):  # noqa: N802
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw.decode("utf-8") or "{}")
        except Exception:  # noqa: BLE001
            body = {}
        path = self.path.split("?")[0]
        if path == "/user/login":
            if body.get("userName") == "alice":
                return self._send({"code": "001", "data": {"token": "mock-token-alice", "user": {"userId": 1, "userName": "alice"}}})
            return self._send({"code": "004", "msg": "账号或者密码错误!"})
        if path == "/product/search":
            return self._send(_search(body))
        if path == "/product/bycategory" or path == "/product/all":
            ids = [int(x) for x in (body.get("categoryID") or [])]
            matched = [p for p in PRODUCTS if not ids or int(p["category_id"]) in ids]
            page = max(1, int(body.get("currentPage") or 1))
            size = max(1, int(body.get("pageSize") or 12))
            start = (page - 1) * size
            return self._send({"code": "001", "total": len(matched), "data": matched[start:start + size]})
        if path == "/product/detail":
            pid = int(body.get("productID") or 0)
            p = next((x for x in PRODUCTS if x["product_id"] == pid), None)
            return self._send({"code": "001", "data": p})
        if path == "/product/category/list":
            return self._send({"code": "001", "data": CATEGORIES})
        if path == "/order/list":
            auth = self.headers.get("Authorization") or ""
            if not auth.startswith("Bearer mock-token"):
                return self._send({"code": "401", "msg": "未登录：请登录后查看订单"}, status=401)
            return self._send({"code": "001", "data": ORDERS})
        return self._send({"code": "004", "msg": "mock 未实现: " + path}, status=404)


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 9000
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    print("[mock-gateway] listening on 127.0.0.1:%d" % port, flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
