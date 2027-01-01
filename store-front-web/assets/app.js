/* ============================================================================
 * 云集市 消费者端（原生 JS，无构建步骤）
 * 约定：
 *   - 所有请求走同源相对路径，由 Nginx 反向代理到网关 http://gateway:3000（避免 CORS）
 *   - 登录后 token 存 localStorage，请求头 Authorization: Bearer <token>
 *   - 后端统一返回 R { code:'001' 成功 / 其它失败, msg, data, total }
 * ========================================================================== */
(function () {
  'use strict';

  var API_BASE = (window.STORE_API_BASE || '').replace(/\/$/, '');
  var KEYS = {
    token: 'store_token',
    user: 'store_user',
    cart: 'store_cart_count',
    checkoutItems: 'store_checkout_items',
    checkoutRequestId: 'store_checkout_request_id',
    buyNow: 'store_buy_now'
  };
  var PAGE_SIZE = 12;

  var PLACEHOLDER = 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="400">' +
    '<rect width="100%" height="100%" fill="#eef0f4"/>' +
    '<text x="50%" y="50%" fill="#a4adbd" font-size="22" text-anchor="middle" dominant-baseline="middle" font-family="sans-serif">暂无图片</text>' +
    '</svg>'
  );
  window.__imgFallback = function (el) {
    el.onerror = null;
    el.src = PLACEHOLDER;
  };

  var state = {
    token: localStorage.getItem(KEYS.token) || '',
    user: readJson(localStorage.getItem(KEYS.user)),
    cartCount: Number(localStorage.getItem(KEYS.cart)) || 0,
    categories: null
  };

  /* ------------------------------------------------------------------ 工具 */
  function readJson(text) {
    try { return text ? JSON.parse(text) : null; } catch (e) { return null; }
  }
  function $(sel, root) { return (root || document).querySelector(sel); }
  function esc(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (ch) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch];
    });
  }
  function money(value) {
    var n = Number(value);
    return '¥' + (isFinite(n) ? n : 0).toFixed(2);
  }
  function fmtTime(ms) {
    if (!ms) return '-';
    var d = new Date(Number(ms));
    if (isNaN(d.getTime())) return '-';
    function p(n) { return n < 10 ? '0' + n : '' + n; }
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes());
  }
  function imgUrl(path) {
    if (!path) return PLACEHOLDER;
    return path;
  }
  function qs(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }
  function navigate(path) {
    if (location.hash.slice(1) === path) { route(); } else { location.hash = path; }
  }
  function uuid() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') return window.crypto.randomUUID();
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, function (c) {
      var r = Math.random() * 16 | 0;
      return (c === 'x' ? r : (r & 0x3 | 0x8)).toString(16);
    });
  }

  /* ------------------------------------------------------------------ 会话 */
  function getToken() { return state.token; }
  function saveSession(token, user) {
    state.token = token || '';
    state.user = user || null;
    if (token) localStorage.setItem(KEYS.token, token); else localStorage.removeItem(KEYS.token);
    if (user) localStorage.setItem(KEYS.user, JSON.stringify(user)); else localStorage.removeItem(KEYS.user);
  }
  function clearSession() {
    state.token = '';
    state.user = null;
    state.cartCount = 0;
    localStorage.removeItem(KEYS.token);
    localStorage.removeItem(KEYS.user);
    localStorage.removeItem(KEYS.cart);
  }
  function setCartCount(n) {
    state.cartCount = Math.max(0, Number(n) || 0);
    localStorage.setItem(KEYS.cart, String(state.cartCount));
    var el = document.getElementById('cart-badge');
    if (el) {
      el.textContent = state.cartCount > 99 ? '99+' : String(state.cartCount);
      el.style.display = state.cartCount > 0 ? '' : 'none';
    }
  }
  function refreshCartCount() {
    if (!state.token) { setCartCount(0); return Promise.resolve(); }
    return api('/cart/list', {}).then(function (res) {
      setCartCount((res.data || []).length);
    }).catch(function () { /* 忽略角标刷新失败 */ });
  }

  /* ------------------------------------------------------------------ 请求 */
  function ApiError(message, code, payload) {
    this.name = 'ApiError';
    this.message = message || '请求失败';
    this.code = code;
    this.payload = payload;
  }
  ApiError.prototype = Object.create(Error.prototype);

  function api(path, body, options) {
    options = options || {};
    var method = options.method || 'POST';
    var headers = { 'Accept': 'application/json' };
    if (method !== 'GET') headers['Content-Type'] = 'application/json';
    if (state.token && options.auth !== false) headers['Authorization'] = 'Bearer ' + state.token;

    return fetch(API_BASE + path, {
      method: method,
      headers: headers,
      body: method === 'GET' ? undefined : JSON.stringify(body == null ? {} : body)
    }).then(function (res) {
      return res.text().then(function (text) {
        var data = null;
        if (text) {
          try { data = JSON.parse(text); } catch (e) {
            if (!res.ok) throw new ApiError('服务返回异常（HTTP ' + res.status + '）', res.status);
            throw new ApiError('服务返回了非 JSON 内容，请确认后端已启动、Nginx 代理正常', 'BAD_JSON');
          }
        }
        if (res.status === 401) {
          var needLogin = /未登录|过期|无效|token/i.test((data && data.msg) || '');
          if (needLogin && state.token) {
            clearSession();
            renderHeader();
          }
          throw new ApiError((data && data.msg) || '请先登录', 401, data);
        }
        if (!res.ok) throw new ApiError((data && data.msg) || ('请求失败（HTTP ' + res.status + '）'), res.status, data);
        if (data && typeof data === 'object' && typeof data.code !== 'undefined' && data.code !== '001') {
          throw new ApiError(data.msg || '请求失败', data.code, data);
        }
        return data;
      });
    }, function (netErr) {
      throw new ApiError('网络异常，无法连接服务：' + (netErr && netErr.message ? netErr.message : '未知错误'), 'NETWORK');
    });
  }

  /* ------------------------------------------------------------------ 提示 */
  function toast(message, type) {
    var box = document.getElementById('toasts');
    if (!box) return;
    var el = document.createElement('div');
    el.className = 'toast' + (type ? ' ' + type : '');
    el.textContent = message;
    box.appendChild(el);
    setTimeout(function () {
      el.style.transition = 'opacity .25s';
      el.style.opacity = '0';
      setTimeout(function () { if (el.parentNode) el.parentNode.removeChild(el); }, 260);
    }, 2600);
  }

  /* ------------------------------------------------------------------ 头部 */
  function renderHeader(currentPath) {
    if (!currentPath) currentPath = parseHash().path;
    var q = parseHash().query.q || '';
    var header = document.getElementById('header');
    if (!header) return;

    function navLink(href, label, active) {
      return '<a href="#' + href + '"' + (active ? ' class="active"' : '') + '>' + label + '</a>';
    }
    var onProducts = currentPath === '/products' || /^\/(category|product)\//.test(currentPath);
    var badgeStyle = state.cartCount > 0 ? '' : ' style="display:none"';
    var userZone;
    if (state.token && state.user) {
      var name = state.user.userName || '用户';
      userZone =
        '<a class="user-chip" href="#/orders" title="我的订单">' + esc(name) + '</a>' +
        '<a class="link-btn" href="#/address" title="收货地址">地址</a>' +
        '<button class="link-btn" id="btn-logout" type="button" title="退出登录">退出</button>';
    } else {
      userZone =
        '<a class="btn btn-sm btn-ghost" href="#/login">登录</a>' +
        '<a class="btn btn-sm btn-primary" href="#/register">注册</a>';
    }

    header.innerHTML =
      '<div class="header-inner">' +
        '<a class="logo" href="#/">' +
          '<span class="logo-mark">云</span>' +
          '<span>云集市<small>B2C · 微服务商城</small></span>' +
        '</a>' +
        '<nav class="main-nav">' +
          navLink('/', '首页', currentPath === '/') +
          navLink('/products', '全部商品', onProducts) +
          navLink('/cart', '购物车<span class="badge" id="cart-badge"' + badgeStyle + '>' + (state.cartCount > 99 ? '99+' : state.cartCount) + '</span>') +
          navLink('/collect', '我的收藏', currentPath === '/collect') +
          navLink('/orders', '我的订单', currentPath === '/orders' || currentPath === '/order') +
        '</nav>' +
        '<form class="search-form" id="search-form" role="search">' +
          '<input name="q" type="search" placeholder="搜索商品名称、描述…" value="' + esc(q) + '" autocomplete="off" />' +
          '<button type="submit">搜索</button>' +
        '</form>' +
        '<div class="user-zone">' + userZone + '</div>' +
      '</div>';

    var form = document.getElementById('search-form');
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var keyword = form.querySelector('input').value.trim();
      navigate('/search?q=' + encodeURIComponent(keyword));
    });
    var logoutBtn = document.getElementById('btn-logout');
    if (logoutBtn) {
      logoutBtn.addEventListener('click', function () {
        clearSession();
        renderHeader();
        toast('已退出登录');
        navigate('/');
      });
    }
  }

  /* ------------------------------------------------------------------ 路由 */
  var cleanupFns = [];
  var routeSeq = 0;
  function onCleanup(fn) { cleanupFns.push(fn); }

  function parseHash() {
    var raw = location.hash.replace(/^#/, '');
    if (!raw) raw = '/';
    var qi = raw.indexOf('?');
    var path = qi >= 0 ? raw.slice(0, qi) : raw;
    var query = {};
    if (qi >= 0) {
      new URLSearchParams(raw.slice(qi + 1)).forEach(function (v, k) { query[k] = v; });
    }
    return { path: path || '/', query: query };
  }

  function route() {
    var seq = ++routeSeq;
    cleanupFns.splice(0).forEach(function (fn) { try { fn(); } catch (e) { /* ignore */ } });
    var parsed = parseHash();
    var view = document.getElementById('view');
    renderHeader(parsed.path);
    var ctx = {
      path: parsed.path,
      query: parsed.query,
      alive: function () { return seq === routeSeq; }
    };
    document.title = '云集市 · B2C 商城';
    Promise.resolve().then(function () {
      return resolveRoute(parsed.path, view, ctx);
    }).catch(function (err) {
      if (seq !== routeSeq) return;
      renderError(view, err);
    }).then(function () {
      if (seq === routeSeq) window.scrollTo(0, 0);
    });
  }

  function resolveRoute(path, view, ctx) {
    var m;
    if (path === '/' || path === '') return viewHome(view, ctx);
    if (path === '/products') return viewProducts(view, ctx);
    if ((m = path.match(/^\/category\/(\d+)$/))) { ctx.catId = Number(m[1]); return viewCategory(view, ctx); }
    if ((m = path.match(/^\/product\/(\d+)$/))) { ctx.productId = Number(m[1]); return viewProduct(view, ctx); }
    if (path === '/search') return viewSearch(view, ctx);
    if (path === '/login') return viewLogin(view, ctx);
    if (path === '/register') return viewRegister(view, ctx);
    if (path === '/cart') return viewCart(view, ctx);
    if (path === '/collect') return viewCollect(view, ctx);
    if (path === '/checkout') return viewCheckout(view, ctx);
    if ((m = path.match(/^\/order\/(\d+)$/))) { ctx.orderId = m[1]; return viewOrderDetail(view, ctx); }
    if (path === '/orders' || path === '/order') return viewOrders(view, ctx);
    if (path === '/address') return viewAddress(view, ctx);
    view.innerHTML = '<div class="empty"><div class="big">404</div><h3>页面不存在</h3><p class="muted">地址：' + esc(path) + '</p><a class="btn btn-primary" href="#/">回到首页</a></div>';
    return Promise.resolve();
  }

  function loadingHtml(text) {
    return '<div class="loading"><div class="spinner"></div>' + esc(text || '加载中…') + '</div>';
  }

  function renderError(view, err) {
    var msg = (err && err.message) || '加载失败';
    view.innerHTML =
      '<div class="empty">' +
        '<div class="big">!</div>' +
        '<h3>加载失败</h3>' +
        '<p class="muted">' + esc(msg) + '</p>' +
        '<p><button class="btn btn-primary" id="btn-retry" type="button">重试</button></p>' +
      '</div>';
    var btn = document.getElementById('btn-retry');
    if (btn) btn.addEventListener('click', function () { route(); });
  }

  function requireLogin() {
    if (state.token) return true;
    var current = location.hash.replace(/^#/, '') || '/';
    toast('请先登录', 'warn');
    navigate('/login?redirect=' + encodeURIComponent(current));
    return false;
  }

  /* ------------------------------------------------------------------ 组件 */
  function starsHtml(rating) {
    var n = Math.round(Number(rating) || 0);
    if (n < 0) n = 0;
    if (n > 5) n = 5;
    var out = '';
    for (var i = 1; i <= 5; i++) out += (i <= n ? '★' : '☆');
    return '<span class="stars" aria-label="' + n + ' 星">' + out + '</span>';
  }
  function productCard(p) {
    var selling = p.product_selling_price != null ? p.product_selling_price : p.product_price;
    var oldPrice = (p.product_price != null && p.product_selling_price != null && Number(p.product_price) > Number(p.product_selling_price))
      ? '<s>' + money(p.product_price) + '</s>' : '';
    return '<a class="product-card" href="#/product/' + encodeURIComponent(p.product_id) + '">' +
      '<div class="thumb"><img src="' + esc(imgUrl(p.product_picture)) + '" alt="' + esc(p.product_name) + '" loading="lazy" onerror="__imgFallback(this)" /></div>' +
      '<div class="p-info">' +
        '<div class="p-name">' + esc(p.product_name) + '</div>' +
        (p.product_title ? '<div class="p-sub">' + esc(p.product_title) + '</div>' : '') +
        '<div class="p-price">' + money(selling) + oldPrice + '</div>' +
        '<div class="p-meta">已售 ' + (p.product_sales || 0) + ' · 库存 ' + (p.product_num == null ? '-' : p.product_num) + '</div>' +
      '</div>' +
    '</a>';
  }

  function gridHtml(list) {
    if (!list || !list.length) {
      return '<div class="empty"><div class="big">∅</div><h3>没有找到商品</h3><p class="muted">换个关键词或分类试试</p></div>';
    }
    return '<div class="grid-products">' + list.map(productCard).join('') + '</div>';
  }

  function pagerHtml(page, pageSize, total, hrefFor) {
    var totalPages = Math.max(1, Math.ceil((Number(total) || 0) / pageSize));
    if (totalPages <= 1) return '';
    var html = '<div class="pager">';
    if (page > 1) html += '<a href="' + hrefFor(page - 1) + '">上一页</a>';
    else html += '<span class="disabled">上一页</span>';
    var from = Math.max(1, page - 2);
    var to = Math.min(totalPages, page + 2);
    if (from > 1) html += '<a href="' + hrefFor(1) + '">1</a>' + (from > 2 ? '<span class="disabled">…</span>' : '');
    for (var i = from; i <= to; i++) {
      html += i === page ? '<span class="current">' + i + '</span>' : '<a href="' + hrefFor(i) + '">' + i + '</a>';
    }
    if (to < totalPages) html += (to < totalPages - 1 ? '<span class="disabled">…</span>' : '') + '<a href="' + hrefFor(totalPages) + '">' + totalPages + '</a>';
    if (page < totalPages) html += '<a href="' + hrefFor(page + 1) + '">下一页</a>';
    else html += '<span class="disabled">下一页</span>';
    html += '</div>';
    return html;
  }

  function ensureCategories() {
    if (state.categories) return Promise.resolve(state.categories);
    return api('/product/category/list', {}).then(function (res) {
      state.categories = res.data || [];
      return state.categories;
    });
  }

  function categoryPillsHtml(activeId) {
    var cats = state.categories || [];
    if (!cats.length) return '';
    return '<div class="cat-strip">' +
      cats.map(function (c) {
        var active = String(c.category_id) === String(activeId);
        return '<a class="cat-pill" href="#/category/' + encodeURIComponent(c.category_id) + '" style="' + (active ? 'border-color:#ff5a1f;color:#e0440c;background:#fff7f3' : '') + '">' +
          '<span class="ico">' + esc(String(c.category_name || '?').slice(0, 1)) + '</span>' +
          '<span>' + esc(c.category_name) + '</span></a>';
      }).join('') +
    '</div>';
  }

  function payStatusText(status) {
    switch (status) {
      case 'PAID': return '已支付';
      case 'PENDING': return '待支付';
      case 'CANCELLED': return '已取消';
      case 'CLOSED': return '已关闭';
      case 'REFUNDED': return '已退款';
      default: return status || '未知';
    }
  }
  function payStatusClass(status) {
    if (status === 'PAID') return 'tag tag-ok';
    if (status === 'PENDING') return 'tag tag-warn';
    if (status === 'CANCELLED' || status === 'CLOSED') return 'tag tag-err';
    return 'tag';
  }

  /* ------------------------------------------------------------------ 首页 */
  function viewHome(view, ctx) {
    view.innerHTML = loadingHtml('正在加载首页…');
    return ensureCategories().then(function (cats) {
      var names = cats.map(function (c) { return c.category_name; }).filter(Boolean);
      var carouselReq = api('/carousel/list', {}).catch(function () { return { data: [] }; });
      var hotsReq = names.length ? api('/product/hots', { categoryName: names }).catch(function () { return { data: [] }; }) : Promise.resolve({ data: [] });
      return Promise.all([carouselReq, hotsReq]).then(function (arr) {
        var slides = arr[0].data || [];
        var hots = arr[1].data || [];
        var promoCat = cats[0];
        var promoReq = promoCat
          ? api('/product/promo', { categoryName: promoCat.category_name }).then(function (r) { return r.data || []; }).catch(function () { return []; })
          : Promise.resolve([]);
        return promoReq.then(function (promo) {
          if (!ctx.alive()) return;
          renderHome(view, ctx, { slides: slides, cats: cats, hots: hots, promoCat: promoCat, promo: promo });
        });
      });
    });
  }

  function renderHome(view, ctx, data) {
    var slides = data.slides;
    var html = '';

    if (slides.length) {
      html += '<section class="carousel" id="carousel" aria-label="推荐轮播">' +
        '<div class="carousel-track">' +
        slides.map(function (s) {
          var inner = '<img src="' + esc(imgUrl(s.imgPath)) + '" alt="' + esc(s.describes || '推荐') + '" onerror="__imgFallback(this)" />' +
            (s.describes ? '<div class="carousel-caption">' + esc(s.describes) + '</div>' : '');
          return s.product_id
            ? '<a class="carousel-slide" href="#/product/' + encodeURIComponent(s.product_id) + '">' + inner + '</a>'
            : '<div class="carousel-slide">' + inner + '</div>';
        }).join('') +
        '</div>' +
        '<div class="carousel-dots">' + slides.map(function (s, i) { return '<button type="button" aria-label="第 ' + (i + 1) + ' 张"' + (i === 0 ? ' class="active"' : '') + '></button>'; }).join('') + '</div>' +
      '</section>';
    } else {
      html += '<section class="panel" style="padding:38px 28px;background:linear-gradient(135deg,#fff6f1,#ffe9dc);border-color:#ffd7c4">' +
        '<h1 style="font-size:26px">云集市 · 精选好物</h1>' +
        '<p class="muted" style="margin:8px 0 0">当前没有配置轮播图，可直接浏览下方分类与热门商品。</p>' +
      '</section>';
    }

    if (data.cats.length) {
      html += '<section class="section"><div class="section-head"><h2 class="section-title">全部分类</h2></div>' + categoryPillsHtml(null) + '</section>';
    }

    html += '<section class="section">' +
      '<div class="section-head"><h2 class="section-title">热门商品<small>按销量排序</small></h2><a class="section-more" href="#/products">查看全部 →</a></div>' +
      gridHtml(data.hots && data.hots.length ? data.hots : data.promo) +
      '</section>';

    if (data.promo && data.promo.length && data.promoCat) {
      html += '<section class="section">' +
        '<div class="section-head"><h2 class="section-title">' + esc(data.promoCat.category_name) + ' · 热销推荐</h2>' +
        '<a class="section-more" href="#/category/' + encodeURIComponent(data.promoCat.category_id) + '">更多' + esc(data.promoCat.category_name) + ' →</a></div>' +
        gridHtml(data.promo) +
        '</section>';
    }

    view.innerHTML = html;
    document.title = '云集市 · B2C 商城';

    // 轮播交互
    var track = $('#carousel .carousel-track', view);
    if (track && slides.length > 1) {
      var dots = qs('.carousel-dots button', view);
      var idx = 0;
      var go = function (i) {
        idx = (i + slides.length) % slides.length;
        track.style.transform = 'translateX(-' + (idx * 100) + '%)';
        dots.forEach(function (d, j) { d.classList.toggle('active', j === idx); });
      };
      dots.forEach(function (d, j) { d.addEventListener('click', function () { go(j); }); });
      var timer = setInterval(function () { go(idx + 1); }, 4500);
      onCleanup(function () { clearInterval(timer); });
    }
  }

  /* ------------------------------------------------------------------ 商品列表 */
  function renderPagedGrid(view, ctx, opts) {
    return ensureCategories().then(function () {
      if (!ctx.alive()) return;
      var parts = [];
      if (opts.notice) parts.push('<div class="notice">' + esc(opts.notice) + '</div>');
      if (opts.topHtml) parts.push(opts.topHtml);
      parts.push('<div class="page-head"><h1 class="page-title">' + esc(opts.title) + (typeof opts.total !== 'undefined' && opts.total !== null ? ' <span class="muted" style="font-size:13px;font-weight:400">共 ' + opts.total + ' 件</span>' : '') + '</h1>' + (opts.headExtra || '') + '</div>');
      parts.push(gridHtml(opts.list));
      parts.push(pagerHtml(opts.page, opts.pageSize, opts.total, opts.hrefFor));
      view.innerHTML = parts.join('');
      document.title = (opts.title || '商品') + ' · 云集市';
    });
  }

  function viewProducts(view, ctx) {
    var page = Math.max(1, parseInt(ctx.query.page, 10) || 1);
    view.innerHTML = loadingHtml('加载商品列表…');
    return ensureCategories().then(function () {
      return api('/product/all', { currentPage: page, pageSize: PAGE_SIZE });
    }).then(function (res) {
      if (!ctx.alive()) return;
      return renderPagedGrid(view, ctx, {
        title: '全部商品',
        list: res.data || [],
        total: res.total || 0,
        page: page,
        pageSize: PAGE_SIZE,
        hrefFor: function (p) { return '#/products?page=' + p; },
        topHtml: categoryPillsHtml(null)
      });
    });
  }

  function viewCategory(view, ctx) {
    var catId = ctx.catId;
    var page = Math.max(1, parseInt(ctx.query.page, 10) || 1);
    view.innerHTML = loadingHtml('加载分类商品…');
    return ensureCategories().then(function (cats) {
      var cat = null;
      cats.forEach(function (c) { if (String(c.category_id) === String(catId)) cat = c; });
      if (!cat) throw new ApiError('分类不存在（ID: ' + catId + '）', 'NOT_FOUND');
      return api('/product/bycategory', { categoryID: [catId], currentPage: page, pageSize: PAGE_SIZE }).then(function (res) {
        if (!ctx.alive()) return;
        return renderPagedGrid(view, ctx, {
          title: cat.category_name,
          list: res.data || [],
          total: res.total || 0,
          page: page,
          pageSize: PAGE_SIZE,
          hrefFor: function (p) { return '#/category/' + catId + '?page=' + p; },
          topHtml: '<div class="breadcrumb"><a href="#/">首页</a> / <a href="#/products">全部商品</a> / ' + esc(cat.category_name) + '</div>' + categoryPillsHtml(catId)
        });
      });
    });
  }

  function viewSearch(view, ctx) {
    var keyword = (ctx.query.q || '').trim();
    var page = Math.max(1, parseInt(ctx.query.page, 10) || 1);
    view.innerHTML = loadingHtml('搜索中…');
    var req;
    if (!keyword) {
      req = api('/product/all', { currentPage: page, pageSize: PAGE_SIZE }).then(function (res) {
        return { list: res.data || [], total: res.total || 0, notice: '' };
      });
    } else {
      req = api('/product/search', { search: keyword, currentPage: page, pageSize: PAGE_SIZE }).then(function (res) {
        return { list: res.data || [], total: res.total || 0, notice: '' };
      }).catch(function () {
        // 搜索服务/ES 未就绪时，退化为拉全量后本地筛选
        return api('/product/all', { currentPage: 1, pageSize: 500 }).then(function (res) {
          var all = res.data || [];
          var kw = keyword.toLowerCase();
          var matched = all.filter(function (p) {
            return [p.product_name, p.product_title, p.product_intro].join(' ').toLowerCase().indexOf(kw) >= 0;
          });
          var start = (page - 1) * PAGE_SIZE;
          return {
            list: matched.slice(start, start + PAGE_SIZE),
            total: matched.length,
            notice: '搜索服务（Elasticsearch）暂不可用，已切换为本地筛选，结果可能不完整。'
          };
        });
      });
    }
    return req.then(function (r) {
      if (!ctx.alive()) return;
      return renderPagedGrid(view, ctx, {
        title: keyword ? '搜索“' + keyword + '”' : '全部商品',
        list: r.list,
        total: r.total,
        page: page,
        pageSize: PAGE_SIZE,
        hrefFor: function (p) { return '#/search?q=' + encodeURIComponent(keyword) + '&page=' + p; },
        notice: r.notice
      });
    });
  }

  /* ------------------------------------------------------------------ 商品详情 */
  function viewProduct(view, ctx) {
    var id = ctx.productId;
    view.innerHTML = loadingHtml('加载商品详情…');
    return Promise.all([
      api('/product/detail', { productID: id }),
      api('/product/pictures', { productID: id }).catch(function () { return { data: [] }; }),
      ensureCategories().catch(function () { return []; }),
      api('/product/review/list', { productID: id, currentPage: 1, pageSize: 20 }).catch(function () {
        return { data: { list: [], total: 0, avg_rating: 0 } };
      })
    ]).then(function (arr) {
      if (!ctx.alive()) return;
      var product = arr[0].data;
      var pictures = arr[1].data || [];
      var reviewData = (arr[3] && arr[3].data) || { list: [], total: 0, avg_rating: 0 };
      reviewData.list = reviewData.list || [];
      if (!product) {
        view.innerHTML = '<div class="empty"><div class="big">∅</div><h3>商品不存在或已下架</h3><a class="btn btn-primary" href="#/products">去逛逛</a></div>';
        return;
      }
      document.title = product.product_name + ' · 云集市';
      var cat = null;
      (state.categories || []).forEach(function (c) { if (String(c.category_id) === String(product.category_id)) cat = c; });

      var gallery = [product.product_picture];
      pictures.forEach(function (p) { if (p.product_picture && gallery.indexOf(p.product_picture) < 0) gallery.push(p.product_picture); });
      gallery = gallery.filter(Boolean);
      if (!gallery.length) gallery = [null];

      var selling = product.product_selling_price != null ? product.product_selling_price : product.product_price;
      var stock = product.product_num == null ? 0 : product.product_num;
      var soldOut = stock <= 0;

      var html = '' +
        '<div class="breadcrumb"><a href="#/">首页</a> / <a href="#/products">全部商品</a>' +
        (cat ? ' / <a href="#/category/' + encodeURIComponent(cat.category_id) + '">' + esc(cat.category_name) + '</a>' : '') +
        ' / ' + esc(product.product_name) + '</div>' +
        '<div class="detail">' +
          '<div class="gallery">' +
            '<div class="gallery-main"><img id="gallery-main-img" src="' + esc(imgUrl(gallery[0])) + '" alt="' + esc(product.product_name) + '" onerror="__imgFallback(this)" /></div>' +
            (gallery.length > 1 ? '<div class="gallery-thumbs">' + gallery.map(function (g, i) {
              return '<button type="button" data-img="' + esc(imgUrl(g)) + '" class="' + (i === 0 ? 'active' : '') + '"><img src="' + esc(imgUrl(g)) + '" alt="图 ' + (i + 1) + '" onerror="__imgFallback(this)" /></button>';
            }).join('') + '</div>' : '') +
          '</div>' +
          '<div class="detail-info">' +
            '<h1>' + esc(product.product_name) + '</h1>' +
            (product.product_title ? '<div class="detail-sub">' + esc(product.product_title) + '</div>' : '') +
            '<div class="price-box">' +
              '<div><span class="price-now"><small>¥</small>' + Number(selling || 0).toFixed(2) + '</span>' +
              (Number(product.product_price) > Number(selling) ? '<span class="price-old">原价 ' + money(product.product_price) + '</span>' : '') + '</div>' +
              '<div class="price-tags">' +
                (soldOut ? '<span class="tag tag-err">已售罄</span>' : '<span class="tag tag-ok">库存 ' + stock + ' 件</span>') +
                '<span class="tag">已售 ' + (product.product_sales || 0) + ' 件</span>' +
                '<span class="tag tag-brand">正品保障</span>' +
                '<span class="tag">服务端计价</span>' +
              '</div>' +
            '</div>' +
            (product.product_intro ? '<div class="detail-desc">' + esc(product.product_intro) + '</div>' : '') +
            '<div class="buy-row">' +
              '<span class="muted">数量</span>' +
              '<div class="qty">' +
                '<button type="button" id="qty-minus" aria-label="减少">−</button>' +
                '<input id="qty-input" type="number" min="1" max="' + Math.max(1, stock) + '" value="1" ' + (soldOut ? 'disabled' : '') + ' />' +
                '<button type="button" id="qty-plus" aria-label="增加">＋</button>' +
              '</div>' +
            '</div>' +
            '<div class="buy-row">' +
              '<button class="btn btn-primary btn-lg" id="btn-add-cart" type="button"' + (soldOut ? ' disabled' : '') + '>' + (soldOut ? '已售罄' : '加入购物车') + '</button>' +
              '<button class="btn btn-lg" id="btn-buy-now" type="button"' + (soldOut ? ' disabled' : '') + '>立即购买</button>' +
              '<button class="btn btn-lg btn-ghost" id="btn-collect" type="button">☆ 收藏</button>' +
            '</div>' +
            '<p class="form-note" style="margin-top:12px">下单金额由服务端重新计价并原子预扣库存；每次提交会携带唯一 request_id 防止重复下单。</p>' +
          '</div>' +
        '</div>' +
        (pictures.length ? '<section class="section"><div class="section-head"><h2 class="section-title">商品详情图</h2></div><div class="detail-pictures">' +
          pictures.map(function (p) {
            return '<figure><img src="' + esc(imgUrl(p.product_picture)) + '" alt="' + esc(p.intro || '详情图') + '" loading="lazy" onerror="__imgFallback(this)" /><figcaption>' + esc(p.intro || '') + '</figcaption></figure>';
          }).join('') + '</div></section>' : '') +
        '<section class="section" id="review-section">' +
          '<div class="section-head">' +
            '<h2 class="section-title">商品评价 <span class="muted" style="font-size:13px;font-weight:400">' + (reviewData.total || 0) + ' 条</span></h2>' +
            (Number(reviewData.total) > 0 ? '<div class="review-summary">' + starsHtml(reviewData.avg_rating) + ' <strong>' + Number(reviewData.avg_rating || 0).toFixed(1) + '</strong> 分</div>' : '') +
          '</div>' +
          (reviewData.list.length
            ? '<div class="review-list">' + reviewData.list.map(function (rv) {
                return '<div class="review-item">' +
                  '<div class="review-head"><strong>' + esc(rv.user_name || '匿名用户') + '</strong>' + starsHtml(rv.rating) +
                    '<span class="review-time">' + esc(rv.created_at || '') + '</span></div>' +
                  '<div class="review-content">' + esc(rv.content || '') + '</div>' +
                '</div>';
              }).join('') + '</div>'
            : '<p class="muted" style="padding:6px 0 2px">还没有评价，购买并支付后可以来写第一条评价。</p>') +
          '<div class="review-form-wrap">' +
            (state.token
              ? '<form id="review-form" class="review-form">' +
                  '<div class="review-form-row"><label for="review-rating">评分</label>' +
                    '<select id="review-rating" class="input">' +
                      '<option value="5">★★★★★ 非常满意</option>' +
                      '<option value="4">★★★★☆ 满意</option>' +
                      '<option value="3">★★★☆☆ 一般</option>' +
                      '<option value="2">★★☆☆☆ 不太满意</option>' +
                      '<option value="1">★☆☆☆☆ 不满意</option>' +
                    '</select></div>' +
                  '<textarea id="review-content" class="input" rows="3" maxlength="500" placeholder="说说使用感受（至少 5 个字；仅购买并支付成功的用户可以评价）"></textarea>' +
                  '<button class="btn btn-primary btn-sm" type="submit" id="review-submit">提交评价</button>' +
                '</form>'
              : '<p class="muted">登录并购买该商品后可以发表评价。<a href="#/login?redirect=' + encodeURIComponent('#/product/' + id) + '">去登录</a></p>') +
          '</div>' +
        '</section>';

      view.innerHTML = html;

      // 图片切换
      qs('.gallery-thumbs button', view).forEach(function (btn) {
        btn.addEventListener('click', function () {
          qs('.gallery-thumbs button', view).forEach(function (b) { b.classList.remove('active'); });
          btn.classList.add('active');
          var main = document.getElementById('gallery-main-img');
          main.onerror = function () { window.__imgFallback(main); };
          main.src = btn.getAttribute('data-img');
        });
      });

      var qtyInput = document.getElementById('qty-input');
      function readQty() {
        var n = parseInt(qtyInput.value, 10);
        if (!isFinite(n) || n < 1) n = 1;
        var max = Math.max(1, stock);
        if (n > max) { n = max; toast('数量不能超过库存', 'warn'); }
        qtyInput.value = String(n);
        return n;
      }
      document.getElementById('qty-minus').addEventListener('click', function () {
        qtyInput.value = String(Math.max(1, (parseInt(qtyInput.value, 10) || 1) - 1));
      });
      document.getElementById('qty-plus').addEventListener('click', function () {
        qtyInput.value = String((parseInt(qtyInput.value, 10) || 1) + 1);
        readQty();
      });
      qtyInput.addEventListener('change', readQty);

      document.getElementById('btn-add-cart').addEventListener('click', function (ev) {
        if (!requireLogin()) return;
        var num = readQty();
        var btn = ev.currentTarget;
        btn.disabled = true;
        api('/cart/save', { product_id: product.product_id, num: num }).then(function (res) {
          toast(res.msg || '已加入购物车', 'ok');
          refreshCartCount();
        }).catch(function (err) {
          toast(err.message, 'err');
        }).then(function () { btn.disabled = false; });
      });

      document.getElementById('btn-buy-now').addEventListener('click', function () {
        if (!requireLogin()) return;
        var num = readQty();
        sessionStorage.setItem(KEYS.buyNow, JSON.stringify([{
          product_id: product.product_id,
          name: product.product_name,
          img: product.product_picture,
          price: selling,
          num: num
        }]));
        sessionStorage.removeItem(KEYS.checkoutItems);
        sessionStorage.removeItem(KEYS.checkoutRequestId);
        navigate('/checkout');
      });

      document.getElementById('btn-collect').addEventListener('click', function () {
        if (!requireLogin()) return;
        api('/collect/save', { product_id: product.product_id }).then(function (res) {
          toast(res.msg || '收藏成功', 'ok');
        }).catch(function (err) {
          toast(err.message, 'warn');
        });
      });

      var reviewForm = document.getElementById('review-form');
      if (reviewForm) {
        reviewForm.addEventListener('submit', function (ev) {
          ev.preventDefault();
          var ratingEl = document.getElementById('review-rating');
          var contentEl = document.getElementById('review-content');
          var submitBtn = document.getElementById('review-submit');
          var rating = Number(ratingEl.value || 5);
          var content = (contentEl.value || '').trim();
          if (content.length < 5) { toast('评价内容至少 5 个字', 'warn'); return; }
          submitBtn.disabled = true;
          api('/product/review/add', { productID: id, rating: rating, content: content }).then(function (res) {
            toast(res.msg || '评价成功', 'ok');
            route();
          }).catch(function (err) {
            toast(err.message || '评价失败', 'err');
            submitBtn.disabled = false;
          });
        });
      }
    });
  }

  /* ------------------------------------------------------------------ 登录 / 注册 */
  function viewLogin(view, ctx) {
    var redirect = ctx.query.redirect || '';
    view.innerHTML =
      '<div class="auth-wrap"><div class="panel">' +
        '<h1 class="auth-title">欢迎回来</h1>' +
        '<p class="auth-sub">登录后可加入购物车、收藏、下单与查看订单</p>' +
        '<form id="login-form" novalidate>' +
          '<div class="field"><label for="lg-user">用户名</label><input class="input" id="lg-user" name="userName" autocomplete="username" placeholder="如 alice" required /></div>' +
          '<div class="field"><label for="lg-pass">密码</label><input class="input" id="lg-pass" name="password" type="password" autocomplete="current-password" placeholder="请输入密码" required /></div>' +
          '<div class="form-error" id="lg-error"></div>' +
          '<button class="btn btn-primary btn-block btn-lg" id="lg-submit" type="submit">登录</button>' +
        '</form>' +
        '<div class="auth-switch">还没有账号？<a href="#/register' + (redirect ? '?redirect=' + encodeURIComponent(redirect) : '') + '">立即注册</a></div>' +
        '<div class="form-note" style="margin-top:14px;padding-top:12px;border-top:1px dashed var(--line)">演示账号：alice / Alice@123456（种子数据首次登录会自动升级为 BCrypt 存储）</div>' +
      '</div></div>';
    document.title = '登录 · 云集市';

    var form = document.getElementById('login-form');
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var userName = form.userName.value.trim();
      var password = form.password.value;
      var errEl = document.getElementById('lg-error');
      errEl.textContent = '';
      if (!userName || !password) { errEl.textContent = '请输入用户名和密码'; return; }
      var btn = document.getElementById('lg-submit');
      btn.disabled = true; btn.textContent = '登录中…';
      api('/user/login', { userName: userName, password: password }, { auth: false }).then(function (res) {
        var data = res.data || {};
        if (!data.token) throw new ApiError('登录响应缺少 token', 'BAD_RESPONSE');
        saveSession(data.token, data.user || { userName: userName });
        setCartCount(0);
        refreshCartCount();
        toast('登录成功', 'ok');
        renderHeader();
        navigate(redirect || '/');
      }).catch(function (err) {
        errEl.textContent = err.message || '登录失败';
        btn.disabled = false; btn.textContent = '登录';
      });
    });
  }

  function viewRegister(view, ctx) {
    var redirect = ctx.query.redirect || '';
    view.innerHTML =
      '<div class="auth-wrap"><div class="panel">' +
        '<h1 class="auth-title">创建账号</h1>' +
        '<p class="auth-sub">注册后即可购物；密码会以 BCrypt 哈希保存</p>' +
        '<form id="reg-form" novalidate>' +
          '<div class="field"><label for="rg-user">用户名</label><input class="input" id="rg-user" name="userName" autocomplete="username" placeholder="3-20 位字母/数字/下划线" required /></div>' +
          '<div class="field"><label for="rg-pass">密码</label><input class="input" id="rg-pass" name="password" type="password" autocomplete="new-password" placeholder="至少 6 位" required /></div>' +
          '<div class="field"><label for="rg-pass2">确认密码</label><input class="input" id="rg-pass2" name="password2" type="password" autocomplete="new-password" placeholder="再次输入密码" required /></div>' +
          '<div class="field"><label for="rg-phone">手机号（选填）</label><input class="input" id="rg-phone" name="userPhonenumber" inputmode="tel" placeholder="用于联系，可留空" /></div>' +
          '<div class="form-error" id="rg-error"></div>' +
          '<button class="btn btn-primary btn-block btn-lg" id="rg-submit" type="submit">注册并登录</button>' +
        '</form>' +
        '<div class="auth-switch">已有账号？<a href="#/login' + (redirect ? '?redirect=' + encodeURIComponent(redirect) : '') + '">直接登录</a></div>' +
        '<div class="form-note" style="margin-top:14px;padding-top:12px;border-top:1px dashed var(--line)">说明：邮箱验证码接口（/user/getcode、/user/checkcode）依赖 163 邮箱授权码配置，当前注册流程未强制校验邮箱验证码；配置 MAIL_* 后可扩展。</div>' +
      '</div></div>';
    document.title = '注册 · 云集市';

    var form = document.getElementById('reg-form');
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var userName = form.userName.value.trim();
      var password = form.password.value;
      var password2 = form.password2.value;
      var phone = form.userPhonenumber.value.trim();
      var errEl = document.getElementById('rg-error');
      errEl.textContent = '';
      if (!/^[A-Za-z0-9_]{3,20}$/.test(userName)) { errEl.textContent = '用户名需为 3-20 位字母、数字或下划线'; return; }
      if (password.length < 6) { errEl.textContent = '密码至少 6 位'; return; }
      if (password !== password2) { errEl.textContent = '两次输入的密码不一致'; return; }
      var payload = { userName: userName, password: password };
      if (phone) payload.userPhonenumber = phone;
      var btn = document.getElementById('rg-submit');
      btn.disabled = true; btn.textContent = '注册中…';
      api('/user/register', payload, { auth: false }).then(function () {
        // 注册成功后自动登录
        return api('/user/login', { userName: userName, password: password }, { auth: false });
      }).then(function (res) {
        var data = res.data || {};
        saveSession(data.token, data.user || { userName: userName });
        setCartCount(0);
        toast('注册成功，已自动登录', 'ok');
        renderHeader();
        navigate(redirect || '/');
      }).catch(function (err) {
        errEl.textContent = err.message || '注册失败';
        btn.disabled = false; btn.textContent = '注册并登录';
      });
    });
  }

  /* ------------------------------------------------------------------ 购物车 */
  function viewCart(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    view.innerHTML = loadingHtml('加载购物车…');
    return api('/cart/list', {}).then(function (res) {
      if (!ctx.alive()) return;
      var items = (res.data || []).map(function (it) {
        return {
          productID: it.productID, productName: it.productName, productImg: it.productImg,
          price: Number(it.price) || 0, num: it.num, maxNum: it.maxNum,
          checked: true
        };
      });
      renderCart(view, items);
      refreshCartCount();
    });
  }

  function renderCart(view, items) {
    document.title = '购物车 · 云集市';

    if (!items.length) {
      view.innerHTML =
        '<div class="page-head"><h1 class="page-title">购物车</h1></div>' +
        '<div class="empty"><div class="big">∅</div><h3>购物车还是空的</h3><p class="muted">去挑几件喜欢的商品吧</p><a class="btn btn-primary" href="#/products">去逛逛</a></div>';
      return;
    }

    var rows = items.map(function (it, i) {
      return '' +
        '<div class="cart-row" data-index="' + i + '">' +
          '<input class="cb" type="checkbox" ' + (it.checked ? 'checked' : '') + ' aria-label="选择 ' + esc(it.productName) + '" />' +
          '<a class="cart-thumb" href="#/product/' + encodeURIComponent(it.productID) + '"><img src="' + esc(imgUrl(it.productImg)) + '" alt="' + esc(it.productName) + '" onerror="__imgFallback(this)" /></a>' +
          '<div class="cart-info">' +
            '<a class="cart-name" href="#/product/' + encodeURIComponent(it.productID) + '">' + esc(it.productName) + '</a>' +
            '<span class="cart-unit">单价 ' + money(it.price) + ' · 库存 ' + (it.maxNum == null ? '-' : it.maxNum) + '</span>' +
          '</div>' +
          '<div class="qty">' +
            '<button type="button" data-act="dec" aria-label="减少">−</button>' +
            '<input type="number" min="1" value="' + it.num + '" data-act="input" aria-label="数量" />' +
            '<button type="button" data-act="inc" aria-label="增加">＋</button>' +
          '</div>' +
          '<div class="cart-subtotal">' + money(it.price * it.num) + '</div>' +
          '<button class="btn btn-sm btn-danger cart-remove" type="button" data-act="remove">删除</button>' +
        '</div>';
    }).join('');

    view.innerHTML = '' +
      '<div class="page-head"><h1 class="page-title">购物车 <span class="muted" style="font-size:13px;font-weight:400">共 ' + items.length + ' 种商品</span></h1>' +
      '<a class="btn btn-sm" href="#/collect">我的收藏</a></div>' +
      '<div class="cart-list">' + rows + '</div>' +
      '<div class="cart-summary">' +
        '<label style="display:inline-flex;align-items:center;gap:8px;cursor:pointer"><input class="cb" id="cart-check-all" type="checkbox" style="width:18px;height:18px;accent-color:#ff5a1f" /> 全选</label>' +
        '<div class="total">已选 <strong id="sum-count" style="font-size:16px">0</strong> 件　合计 <strong id="sum-total">¥0.00</strong></div>' +
        '<button class="btn btn-primary btn-lg" id="btn-checkout" type="button">去结算</button>' +
      '</div>';

    var checkAll = document.getElementById('cart-check-all');
    var btnCheckout = document.getElementById('btn-checkout');

    function selected() { return items.filter(function (it) { return it.checked; }); }
    function updateSummary() {
      var sel = selected();
      var count = sel.reduce(function (a, it) { return a + it.num; }, 0);
      var total = sel.reduce(function (a, it) { return a + it.num * it.price; }, 0);
      document.getElementById('sum-count').textContent = String(count);
      document.getElementById('sum-total').textContent = money(total);
      checkAll.checked = sel.length === items.length && items.length > 0;
      checkAll.indeterminate = sel.length > 0 && sel.length < items.length;
      btnCheckout.disabled = sel.length === 0;
      btnCheckout.textContent = sel.length ? '去结算（' + count + ' 件）' : '请选择商品';
    }

    function updateRow(index) {
      var row = view.querySelector('.cart-row[data-index="' + index + '"]');
      if (!row) return;
      var it = items[index];
      row.querySelector('.qty input').value = String(it.num);
      row.querySelector('.cart-subtotal').textContent = money(it.price * it.num);
    }

    async function changeNum(index, nextNum) {
      var it = items[index];
      var max = it.maxNum == null ? 9999 : Number(it.maxNum);
      if (nextNum < 1) nextNum = 1;
      if (nextNum > max) { toast('不能超过库存/限购数量（' + max + '）', 'warn'); nextNum = max; }
      if (nextNum === it.num) { updateRow(index); return; }
      var prev = it.num;
      it.num = nextNum;
      updateRow(index);
      updateSummary();
      try {
        await api('/cart/update', { product_id: it.productID, num: nextNum });
      } catch (err) {
        it.num = prev;
        updateRow(index);
        updateSummary();
        toast(err.message || '修改数量失败', 'err');
      }
    }

    // 行内事件
    qs('.cart-row', view).forEach(function (row) {
      var index = Number(row.getAttribute('data-index'));
      row.querySelector('.cb').addEventListener('change', function (ev) {
        items[index].checked = ev.target.checked;
        updateSummary();
      });
      row.querySelector('[data-act="dec"]').addEventListener('click', function () {
        changeNum(index, items[index].num - 1);
      });
      row.querySelector('[data-act="inc"]').addEventListener('click', function () {
        changeNum(index, items[index].num + 1);
      });
      row.querySelector('[data-act="input"]').addEventListener('change', function (ev) {
        var n = parseInt(ev.target.value, 10);
        changeNum(index, isFinite(n) ? n : items[index].num);
      });
      row.querySelector('[data-act="remove"]').addEventListener('click', function () {
        var it = items[index];
        if (!window.confirm('确定从购物车删除「' + it.productName + '」？')) return;
        api('/cart/remove', { product_id: it.productID }).then(function () {
          items.splice(index, 1);
          toast('已删除', 'ok');
          renderCart(view, items);
          refreshCartCount();
        }).catch(function (err) { toast(err.message, 'err'); });
      });
    });

    checkAll.addEventListener('change', function () {
      items.forEach(function (it) { it.checked = checkAll.checked; });
      qs('.cart-row .cb', view).forEach(function (cb) { cb.checked = checkAll.checked; });
      updateSummary();
    });

    btnCheckout.addEventListener('click', function () {
      var sel = selected();
      if (!sel.length) return;
      var payload = sel.map(function (it) {
        return { product_id: it.productID, name: it.productName, img: it.productImg, price: it.price, num: it.num };
      });
      sessionStorage.setItem(KEYS.checkoutItems, JSON.stringify(payload));
      sessionStorage.removeItem(KEYS.buyNow);
      sessionStorage.removeItem(KEYS.checkoutRequestId);
      navigate('/checkout');
    });

    updateSummary();
  }

  /* ------------------------------------------------------------------ 收藏 */
  function viewCollect(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    view.innerHTML = loadingHtml('加载收藏…');
    return api('/collect/list', {}).then(function (res) {
      if (!ctx.alive()) return;
      var list = (res.data || []).filter(function (p) { return p && p.product_id != null; });
      document.title = '我的收藏 · 云集市';
      if (!list.length) {
        view.innerHTML = '<div class="page-head"><h1 class="page-title">我的收藏</h1></div>' +
          '<div class="empty"><div class="big">☆</div><h3>还没有收藏商品</h3><p class="muted">在商品详情页点击“收藏”即可加入这里</p><a class="btn btn-primary" href="#/products">去逛逛</a></div>';
        return;
      }
      view.innerHTML =
        '<div class="page-head"><h1 class="page-title">我的收藏 <span class="muted" style="font-size:13px;font-weight:400">共 ' + list.length + ' 件</span></h1></div>' +
        '<div class="grid-products">' +
          list.map(function (p) {
            return '<div class="collect-card" style="display:flex;flex-direction:column;gap:8px">' +
              productCard(p) +
              '<div style="display:flex;gap:8px">' +
                '<button class="btn btn-sm btn-primary" style="flex:1" type="button" data-act="addcart" data-id="' + p.product_id + '">加入购物车</button>' +
                '<button class="btn btn-sm btn-danger" type="button" data-act="uncollect" data-id="' + p.product_id + '">取消收藏</button>' +
              '</div>' +
            '</div>';
          }).join('') +
        '</div>';

      qs('[data-act="addcart"]', view).forEach(function (btn) {
        btn.addEventListener('click', function () {
          api('/cart/save', { product_id: Number(btn.getAttribute('data-id')), num: 1 }).then(function (r) {
            toast(r.msg || '已加入购物车', 'ok');
            refreshCartCount();
          }).catch(function (err) { toast(err.message, 'err'); });
        });
      });
      qs('[data-act="uncollect"]', view).forEach(function (btn) {
        btn.addEventListener('click', function () {
          api('/collect/remove', { product_id: Number(btn.getAttribute('data-id')) }).then(function () {
            toast('已取消收藏', 'ok');
            route();
          }).catch(function (err) { toast(err.message, 'err'); });
        });
      });
    });
  }

  /* ------------------------------------------------------------------ 结算 */
  function viewCheckout(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    var items = readJson(sessionStorage.getItem(KEYS.checkoutItems)) || readJson(sessionStorage.getItem(KEYS.buyNow)) || [];
    if (!items.length) {
      toast('没有待结算的商品', 'warn');
      navigate('/cart');
      return Promise.resolve();
    }
    view.innerHTML = loadingHtml('加载结算信息…');
    return api('/user/address/list', {}).then(function (res) {
      if (!ctx.alive()) return;
      var addresses = res.data || [];
      var selectedId = addresses.length ? addresses[0].id : null;
      renderCheckout(view, items, addresses, selectedId);
      document.title = '确认订单 · 云集市';
    });
  }

  function renderCheckout(view, items, addresses, selectedId) {
    var totalQty = items.reduce(function (a, it) { return a + Number(it.num); }, 0);
    var totalAmount = items.reduce(function (a, it) { return a + Number(it.price) * Number(it.num); }, 0);

    var addrHtml;
    if (addresses.length) {
      addrHtml = '<div class="addr-list" id="addr-list">' + addresses.map(function (a) {
        return '<div class="addr-card' + (a.id === selectedId ? ' active' : '') + '" data-id="' + a.id + '" role="button" tabindex="0">' +
          '<div class="who">' + esc(a.linkman || '收货人') + '<span>' + esc(a.phone || '') + '</span></div>' +
          '<div class="where">' + esc(a.address || '') + '</div>' +
        '</div>';
      }).join('') + '</div>';
    } else {
      addrHtml = '<div class="notice">还没有收货地址，请先在下方新增一个地址。</div>';
    }

    var itemsHtml = items.map(function (it) {
      return '<div class="order-item">' +
        '<div class="thumb"><img src="' + esc(imgUrl(it.img)) + '" alt="' + esc(it.name) + '" onerror="__imgFallback(this)" /></div>' +
        '<div class="meta"><div class="name">' + esc(it.name) + '</div><div class="sub">单价 ' + money(it.price) + ' × ' + it.num + '</div></div>' +
        '<div style="font-weight:700;color:#e0440c">' + money(Number(it.price) * Number(it.num)) + '</div>' +
      '</div>';
    }).join('');

    view.innerHTML = '' +
      '<div class="page-head"><h1 class="page-title">确认订单</h1><a class="btn btn-sm" href="#/cart">返回购物车</a></div>' +
      '<div class="panel">' +
        '<div class="section-head" style="margin-bottom:12px"><h2 class="panel-title" style="margin:0">收货地址</h2>' +
        '<button class="btn btn-sm" type="button" id="btn-toggle-addr">＋ 新增地址</button></div>' +
        addrHtml +
        '<form id="addr-form" style="display:none;margin-top:16px;padding-top:16px;border-top:1px dashed var(--line)">' +
          '<div class="field"><label for="ck-linkman">收货人</label><input class="input" id="ck-linkman" name="linkman" placeholder="姓名" required /></div>' +
          '<div class="field"><label for="ck-phone">手机号</label><input class="input" id="ck-phone" name="phone" inputmode="tel" placeholder="联系电话" required /></div>' +
          '<div class="field"><label for="ck-address">详细地址</label><textarea class="input" id="ck-address" name="address" placeholder="省市区 + 街道门牌号" required></textarea></div>' +
          '<div style="display:flex;gap:10px"><button class="btn btn-primary" type="submit">保存地址</button><button class="btn" type="button" id="btn-addr-cancel">取消</button></div>' +
          '<div class="form-error" id="ck-addr-error" style="margin-top:8px"></div>' +
        '</form>' +
      '</div>' +
      '<div class="panel">' +
        '<h2 class="panel-title">商品清单（' + items.length + ' 种 / ' + totalQty + ' 件）</h2>' +
        itemsHtml +
      '</div>' +
      '<div class="cart-summary">' +
        '<div class="total">应付总额（以服务端计算为准）<strong>' + money(totalAmount) + '</strong></div>' +
        '<button class="btn btn-primary btn-lg" id="btn-submit-order" type="button">提交订单</button>' +
      '</div>';

    var addrForm = document.getElementById('addr-form');
    var toggleBtn = document.getElementById('btn-toggle-addr');
    toggleBtn.addEventListener('click', function () {
      addrForm.style.display = addrForm.style.display === 'none' ? '' : 'none';
    });
    document.getElementById('btn-addr-cancel').addEventListener('click', function () {
      addrForm.style.display = 'none';
    });

    function bindAddrCards() {
      qs('#addr-list .addr-card').forEach(function (card) {
        card.addEventListener('click', function () {
          selectedId = Number(card.getAttribute('data-id'));
          qs('#addr-list .addr-card').forEach(function (c) { c.classList.toggle('active', Number(c.getAttribute('data-id')) === selectedId); });
        });
      });
    }
    bindAddrCards();

    addrForm.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var linkman = addrForm.linkman.value.trim();
      var phone = addrForm.phone.value.trim();
      var address = addrForm.address.value.trim();
      var errEl = document.getElementById('ck-addr-error');
      errEl.textContent = '';
      if (!linkman || !phone || !address) { errEl.textContent = '请完整填写收货人、手机号和详细地址'; return; }
      api('/user/address/save', { add: { linkman: linkman, phone: phone, address: address } }).then(function (res) {
        var list = res.data || [];
        var newest = list.length ? list[list.length - 1] : null;
        if (newest) selectedId = newest.id;
        toast('地址已保存', 'ok');
        renderCheckout(view, items, list, selectedId);
      }).catch(function (err) {
        errEl.textContent = err.message || '保存失败';
      });
    });

    var submitBtn = document.getElementById('btn-submit-order');
    submitBtn.addEventListener('click', function () {
      if (!selectedId) {
        toast('请先选择或新增收货地址', 'warn');
        return;
      }
      var requestId = sessionStorage.getItem(KEYS.checkoutRequestId);
      if (!requestId) {
        requestId = uuid();
        sessionStorage.setItem(KEYS.checkoutRequestId, requestId);
      }
      submitBtn.disabled = true;
      submitBtn.textContent = '提交中…';
      api('/order/save', {
        request_id: requestId,
        products: items.map(function (it) { return { productID: Number(it.product_id), num: Number(it.num) }; })
      }).then(function (res) {
        var data = res.data || {};
        // 下单成功：清理一次性结算态
        sessionStorage.removeItem(KEYS.checkoutItems);
        sessionStorage.removeItem(KEYS.buyNow);
        sessionStorage.removeItem(KEYS.checkoutRequestId);
        refreshCartCount();
        renderOrderResult(view, data, res.msg || '下单成功');
      }).catch(function (err) {
        toast(err.message || '下单失败', 'err');
        // 若返回体里带 data（如已支付/已取消），直接展示结果
        if (err.payload && err.payload.data && (err.payload.data.order_id || err.payload.data.pay_status)) {
          renderOrderResult(view, err.payload.data, err.message, true);
        } else {
          submitBtn.disabled = false;
          submitBtn.textContent = '提交订单';
        }
      });
    });
  }

  function renderOrderResult(view, data, title, isError) {
    var statusTag = '<span class="' + payStatusClass(data.pay_status) + '">' + esc(payStatusText(data.pay_status)) + '</span>';
    var payBtn = '';
    if (data.pay_form) {
      payBtn = '<button class="btn btn-primary btn-lg" id="btn-pay" type="button">去支付宝支付</button>';
    }
    view.innerHTML =
      '<div class="panel pay-result">' +
        '<div class="mark" style="' + (isError ? 'background:var(--warn-soft);color:var(--warn)' : '') + '">' + (isError ? '!' : '✓') + '</div>' +
        '<h2>' + esc(title || '下单成功') + '</h2>' +
        '<p>订单已创建，请在 15 分钟内完成支付，超时订单会自动取消并释放库存。</p>' +
        '<dl class="kv">' +
          '<dt>订单号</dt><dd>' + esc(data.order_id != null ? data.order_id : '-') + '</dd>' +
          '<dt>应付金额</dt><dd style="color:#e0440c">' + money(data.total_amount) + '</dd>' +
          '<dt>支付状态</dt><dd>' + statusTag + '</dd>' +
        '</dl>' +
        (payBtn ? '<div style="margin-bottom:14px">' + payBtn + '</div>' : '') +
        '<div><a class="btn" href="#/orders">查看我的订单</a> <a class="btn btn-ghost" href="#/products">继续逛逛</a></div>' +
        (payBtn ? '<p class="form-note" style="margin-top:14px">点击“去支付宝支付”会在新标签页打开支付宝收银台（沙箱环境为 openapi-sandbox.dl.alipaydev.com）。<br/>支付结果需支付宝异步通知到公网可达的 ALIPAY_NOTIFY_URL；未配置回调时订单状态会保持待支付。</p>' : '') +
      '</div>';

    var btn = document.getElementById('btn-pay');
    if (btn) {
      btn.addEventListener('click', function () { submitPayForm(data.pay_form); });
    }
  }

  function submitPayForm(formHtml) {
    if (!formHtml || typeof formHtml !== 'string') { toast('支付表单为空', 'err'); return; }
    var holder = document.createElement('div');
    holder.style.display = 'none';
    holder.innerHTML = formHtml;
    document.body.appendChild(holder);
    var form = holder.querySelector('form');
    if (!form) {
      holder.remove();
      toast('支付表单格式异常，无法跳转支付宝', 'err');
      return;
    }
    form.setAttribute('target', '_blank');
    form.setAttribute('rel', 'noopener');
    form.submit();
    setTimeout(function () { if (holder.parentNode) holder.parentNode.removeChild(holder); }, 1500);
  }

  /* ------------------------------------------------------------------ 订单 */
  function viewOrders(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    view.innerHTML = loadingHtml('加载订单…');
    // 支付宝同步回跳（ALIPAY_RETURN_URL=#/order）会带上 out_trade_no：先主动查单兜底，再加载列表
    var returnOrderId = ctx.query && ctx.query.out_trade_no ? String(ctx.query.out_trade_no) : '';
    var pre = returnOrderId
      ? api('/order/sync', { order_id: returnOrderId }).catch(function () { return null; }).then(function (syncRes) {
          if (!ctx.alive()) return syncRes;
          var sd = (syncRes && syncRes.data) || {};
          if (sd.synced) {
            toast('支付成功，订单状态已更新为已支付', 'ok');
          } else if (sd.pay_status === 'PENDING') {
            toast('正在确认支付结果，请稍候…', 'warn');
          }
          // 清掉地址栏里的支付宝回跳参数，避免刷新时重复查单
          try { history.replaceState(null, '', '#/order'); } catch (e) { /* ignore */ }
          return syncRes;
        })
      : Promise.resolve(null);

    return pre.then(function () {
      if (!ctx.alive()) return null;
      return Promise.all([
        api('/order/list', {}),
        api('/order/refund/list', {}).catch(function () { return { data: [] }; })
      ]);
    }).then(function (arr) {
      if (!arr || !ctx.alive()) return;
      var res = arr[0];
      var refunds = (arr[1] && arr[1].data) || [];
      var refundByOrder = {};
      refunds.forEach(function (rf) { refundByOrder[String(rf.order_id)] = rf; });
      var groups = (res.data || []).filter(function (g) { return Array.isArray(g) && g.length; });
      document.title = '我的订单 · 云集市';
      if (!groups.length) {
        view.innerHTML = '<div class="page-head"><h1 class="page-title">我的订单</h1></div>' +
          '<div class="empty"><div class="big">≡</div><h3>还没有订单</h3><p class="muted">下单后可以在这里查看支付状态与订单详情</p><a class="btn btn-primary" href="#/products">去逛逛</a></div>';
        return;
      }
      // 最新订单排前面
      var sorted = groups.slice().sort(function (a, b) {
        return Number(b[0].order_id) - Number(a[0].order_id);
      });
      var html = '<div class="page-head"><h1 class="page-title">我的订单 <span class="muted" style="font-size:13px;font-weight:400">共 ' + sorted.length + ' 笔</span></h1>' +
        '<a class="btn btn-sm" href="#/address">管理收货地址</a></div>';
      html += sorted.map(function (g) {
        var head = g[0];
        var qty = g.reduce(function (a, o) { return a + Number(o.product_num || 0); }, 0);
        var amount = head.total_amount != null ? head.total_amount : g.reduce(function (a, o) { return a + Number(o.product_price || 0) * Number(o.product_num || 0); }, 0);
        var rows = g.map(function (o) {
          return '<div class="order-item">' +
            '<a class="thumb" href="#/product/' + encodeURIComponent(o.product_id) + '"><img src="' + esc(imgUrl(o.product_picture)) + '" alt="' + esc(o.product_name) + '" onerror="__imgFallback(this)" /></a>' +
            '<div class="meta">' +
              '<div class="name"><a href="#/product/' + encodeURIComponent(o.product_id) + '">' + esc(o.product_name) + '</a></div>' +
              '<div class="sub">' + money(o.product_price) + ' × ' + o.product_num + '</div>' +
            '</div>' +
            '<div style="font-weight:600">' + money(Number(o.product_price || 0) * Number(o.product_num || 0)) + '</div>' +
          '</div>';
        }).join('');
        var refund = refundByOrder[String(head.order_id)] || null;
        var refundTag = refund
          ? '<span class="tag ' + (refund.status === 'APPROVED' ? 'tag-ok' : (refund.status === 'REJECTED' ? 'tag-err' : 'tag-warn')) + '">' + esc(refundStatusText(refund.status)) + '</span>'
          : '';
        return '<div class="order-card">' +
          '<div class="order-head">' +
            '<span>订单号 <strong>' + esc(head.order_id) + '</strong></span>' +
            '<span>' + esc(fmtTime(head.order_time)) + '</span>' +
            '<span class="' + payStatusClass(head.pay_status) + '">' + esc(payStatusText(head.pay_status)) + '</span>' +
            refundTag +
          '</div>' +
          rows +
          '<div class="order-foot"><span>共 ' + qty + ' 件商品</span><span>实付/应付 <strong>' + money(amount) + '</strong></span>' +
            orderActionButtons(head, refund) +
            '<a class="btn btn-sm btn-ghost" href="#/order/' + encodeURIComponent(head.order_id) + '">查看详情</a>' +
          '</div>' +
        '</div>';
      }).join('');
      view.innerHTML = html;

      bindOrderCardActions(view);

      // 存在待支付订单时自动轮询支付状态（最长约 30 秒），状态变化后自动刷新页面
      var pendingCount = sorted.filter(function (g) {
        return g[0].pay_status === 'PENDING';
      }).length;
      if (pendingCount > 0) {
        startPendingOrderWatch(ctx, pendingCount);
      }
    });
  }

  // 支付结果兜底轮询：回调延迟/丢失时主动刷新订单状态（最多 10 次 × 3 秒）
  function startPendingOrderWatch(ctx, initialPending) {
    var tries = 0;
    var maxTries = 10;
    var timer = null;
    function stop() {
      if (timer) { clearTimeout(timer); timer = null; }
    }
    onCleanup(stop);
    function tick() {
      if (!ctx.alive() || tries >= maxTries) { stop(); return; }
      tries++;
      api('/order/list', {}).then(function (res) {
        if (!ctx.alive()) { stop(); return; }
        var groups = (res.data || []).filter(function (g) { return Array.isArray(g) && g.length; });
        var pending = groups.filter(function (g) { return g[0].pay_status === 'PENDING'; }).length;
        if (pending < initialPending) {
          stop();
          toast('支付状态已更新', 'ok');
          route();
          return;
        }
        timer = setTimeout(tick, 3000);
      }).catch(function () {
        timer = setTimeout(tick, 3000);
      });
    }
    timer = setTimeout(tick, 3000);
  }

  function refundStatusText(status) {
    if (status === 'APPLIED') return '售后处理中';
    if (status === 'APPROVED') return '已退款';
    if (status === 'REJECTED') return '售后被拒绝';
    return status || '';
  }

  function orderActionButtons(head, refund) {
    var html = '';
    if (head.pay_status === 'PENDING') {
      html += '<button class="btn btn-primary btn-sm" type="button" data-repay="' + esc(head.order_id) + '">继续支付</button>';
      html += '<button class="btn btn-sm btn-danger" type="button" data-cancel-order="' + esc(head.order_id) + '">取消订单</button>';
    } else if (head.pay_status === 'PAID') {
      if (!refund) {
        html += '<button class="btn btn-sm" type="button" data-refund="' + esc(head.order_id) + '">申请售后</button>';
      } else if (refund.status === 'REJECTED') {
        html += '<button class="btn btn-sm" type="button" data-refund="' + esc(head.order_id) + '">重新申请售后</button>';
      }
    }
    return html;
  }

  function bindOrderCardActions(root) {
    // 待支付订单：取消订单（状态 PENDING -> CANCELLED 并回补库存）
    qs('[data-cancel-order]', root).forEach(function (btn) {
      btn.addEventListener('click', function () {
        var oid = btn.getAttribute('data-cancel-order');
        if (!window.confirm('确定取消这笔订单吗？取消后预扣的库存会释放，需要重新下单。')) return;
        var oldText = btn.textContent;
        btn.disabled = true;
        btn.textContent = '取消中…';
        api('/order/cancel', { order_id: oid }).then(function (res) {
          toast(res.msg || '订单已取消', 'ok');
          route();
        }).catch(function (err) {
          toast(err.message || '取消订单失败', 'err');
          btn.disabled = false;
          btn.textContent = oldText;
          if (/已支付|不存在/.test(err.message || '')) route();
        });
      });
    });

    // 待支付订单：继续支付（重新向后端申请支付宝表单）
    qs('[data-repay]', root).forEach(function (btn) {
      btn.addEventListener('click', function () {
        var oid = btn.getAttribute('data-repay');
        var oldText = btn.textContent;
        btn.disabled = true;
        btn.textContent = '生成支付表单…';
        api('/order/pay', { order_id: oid }).then(function (r) {
          var data = r.data || {};
          btn.disabled = false;
          btn.textContent = oldText;
          if (data.pay_form) {
            submitPayForm(data.pay_form);
          } else {
            toast('后端未返回支付表单', 'err');
          }
        }).catch(function (err) {
          toast(err.message || '继续支付失败', 'err');
          btn.disabled = false;
          btn.textContent = oldText;
          if (/已支付|已取消|超过支付时限/.test(err.message || '')) route();
        });
      });
    });

    // 已支付订单：申请售后（提交退款申请，由后台审核；通过后人工在支付宝后台退款）
    qs('[data-refund]', root).forEach(function (btn) {
      btn.addEventListener('click', function () {
        var oid = btn.getAttribute('data-refund');
        var reason = window.prompt('请填写售后/退款原因（如：商品质量问题、不想要了等，2~200 字）：', '');
        if (reason === null) return;
        reason = (reason || '').trim();
        if (reason.length < 2) { toast('请填写至少 2 个字的售后原因', 'warn'); return; }
        var oldText = btn.textContent;
        btn.disabled = true;
        btn.textContent = '提交中…';
        api('/order/refund/apply', { order_id: oid, reason: reason }).then(function (res) {
          toast(res.msg || '售后申请已提交', 'ok');
          route();
        }).catch(function (err) {
          toast(err.message || '提交售后申请失败', 'err');
          btn.disabled = false;
          btn.textContent = oldText;
        });
      });
    });
  }

  /* ------------------------------------------------------------------ 订单详情 */
  function viewOrderDetail(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    var oid = String(ctx.orderId);
    view.innerHTML = loadingHtml('加载订单详情…');
    return Promise.all([
      api('/order/list', {}),
      api('/order/refund/list', {}).catch(function () { return { data: [] }; })
    ]).then(function (arr) {
      if (!ctx.alive()) return;
      var groups = (arr[0].data || []).filter(function (g) { return Array.isArray(g) && g.length; });
      var refunds = (arr[1] && arr[1].data) || [];
      var refund = null;
      refunds.forEach(function (rf) { if (String(rf.order_id) === oid) refund = rf; });
      var group = null;
      groups.forEach(function (g) { if (String(g[0].order_id) === oid) group = g; });
      if (!group) {
        view.innerHTML = '<div class="empty"><div class="big">∅</div><h3>订单不存在</h3><p class="muted">只能查看自己的订单</p><a class="btn btn-primary" href="#/orders">返回我的订单</a></div>';
        return;
      }
      document.title = '订单详情 ' + oid + ' · 云集市';
      var head = group[0];
      var qty = group.reduce(function (a, o) { return a + Number(o.product_num || 0); }, 0);
      var amount = head.total_amount != null ? head.total_amount : group.reduce(function (a, o) { return a + Number(o.product_price || 0) * Number(o.product_num || 0); }, 0);
      var itemsHtml = group.map(function (o) {
        return '<div class="order-item">' +
          '<a class="thumb" href="#/product/' + encodeURIComponent(o.product_id) + '"><img src="' + esc(imgUrl(o.product_picture)) + '" alt="' + esc(o.product_name) + '" onerror="__imgFallback(this)" /></a>' +
          '<div class="meta">' +
            '<div class="name"><a href="#/product/' + encodeURIComponent(o.product_id) + '">' + esc(o.product_name) + '</a></div>' +
            '<div class="sub">' + money(o.product_price) + ' × ' + o.product_num + '</div>' +
          '</div>' +
          '<div style="font-weight:600">' + money(Number(o.product_price || 0) * Number(o.product_num || 0)) + '</div>' +
        '</div>';
      }).join('');
      var refundHtml = '';
      if (refund) {
        refundHtml = '<div class="refund-box">' +
          '<div class="refund-title">售后信息 <span class="tag ' + (refund.status === 'APPROVED' ? 'tag-ok' : (refund.status === 'REJECTED' ? 'tag-err' : 'tag-warn')) + '">' + esc(refundStatusText(refund.status)) + '</span></div>' +
          '<dl class="kv">' +
            '<dt>申请编号</dt><dd>' + esc(refund.refund_id) + '</dd>' +
            '<dt>退款金额</dt><dd>' + money(refund.amount) + '</dd>' +
            '<dt>申请原因</dt><dd>' + esc(refund.reason || '') + '</dd>' +
            '<dt>申请时间</dt><dd>' + esc(refund.created_at || '') + '</dd>' +
            (refund.audited_at ? '<dt>审核时间</dt><dd>' + esc(refund.audited_at) + '</dd>' : '') +
            (refund.admin_remark ? '<dt>审核备注</dt><dd>' + esc(refund.admin_remark) + '</dd>' : '') +
          '</dl>' +
        '</div>';
      }
      view.innerHTML =
        '<div class="breadcrumb"><a href="#/">首页</a> / <a href="#/orders">我的订单</a> / 订单详情</div>' +
        '<div class="page-head"><h1 class="page-title">订单详情</h1></div>' +
        '<div class="panel">' +
          '<div class="order-card order-card-plain">' +
            '<div class="order-head">' +
              '<span>订单号 <strong>' + esc(head.order_id) + '</strong></span>' +
              '<span>' + esc(fmtTime(head.order_time)) + '</span>' +
              '<span class="' + payStatusClass(head.pay_status) + '">' + esc(payStatusText(head.pay_status)) + '</span>' +
            '</div>' +
            itemsHtml +
            '<div class="order-foot"><span>共 ' + qty + ' 件商品</span><span>实付/应付 <strong>' + money(amount) + '</strong></span></div>' +
          '</div>' +
          refundHtml +
          '<div class="detail-actions">' +
            orderActionButtons(head, refund) +
            '<a class="btn btn-ghost" href="#/orders">返回我的订单</a>' +
          '</div>' +
          '<p class="form-note" style="margin-top:10px">支付状态由支付宝异步通知更新；待支付订单 15 分钟未支付会自动取消并释放库存。售后申请审核通过后通过支付宝原路退回买家原支付账户（余额/银行卡），订单状态变为「已退款」。</p>' +
        '</div>';
      bindOrderCardActions(view);
    });
  }

  /* ------------------------------------------------------------------ 地址 */
  function viewAddress(view, ctx) {
    if (!requireLogin()) return Promise.resolve();
    view.innerHTML = loadingHtml('加载地址…');
    return api('/user/address/list', {}).then(function (res) {
      if (!ctx.alive()) return;
      var list = res.data || [];
      document.title = '收货地址 · 云集市';
      var listHtml = list.length
        ? '<div class="addr-list">' + list.map(function (a) {
            return '<div class="addr-card plain">' +
              '<div class="who">' + esc(a.linkman || '收货人') + '<span>' + esc(a.phone || '') + '</span></div>' +
              '<div class="where">' + esc(a.address || '') + '</div>' +
              '<div style="margin-top:10px"><button class="btn btn-sm btn-danger" type="button" data-remove="' + a.id + '">删除</button></div>' +
            '</div>';
          }).join('') + '</div>'
        : '<div class="empty" style="padding:28px"><h3>还没有收货地址</h3><p class="muted">在下方填写并保存一个地址</p></div>';

      view.innerHTML = '' +
        '<div class="page-head"><h1 class="page-title">收货地址</h1></div>' +
        '<div class="panel"><h2 class="panel-title">已保存的地址（' + list.length + '）</h2>' + listHtml + '</div>' +
        '<div class="panel">' +
          '<h2 class="panel-title">新增地址</h2>' +
          '<form id="addr-page-form" novalidate>' +
            '<div class="field"><label for="ad-linkman">收货人</label><input class="input" id="ad-linkman" name="linkman" placeholder="姓名" required /></div>' +
            '<div class="field"><label for="ad-phone">手机号</label><input class="input" id="ad-phone" name="phone" inputmode="tel" placeholder="联系电话" required /></div>' +
            '<div class="field"><label for="ad-address">详细地址</label><textarea class="input" id="ad-address" name="address" placeholder="省市区 + 街道门牌号" required></textarea></div>' +
            '<div class="form-error" id="ad-error"></div>' +
            '<button class="btn btn-primary" type="submit">保存地址</button>' +
          '</form>' +
        '</div>';

      qs('[data-remove]', view).forEach(function (btn) {
        btn.addEventListener('click', function () {
          var id = Number(btn.getAttribute('data-remove'));
          if (!window.confirm('确定删除这个收货地址？')) return;
          api('/user/address/remove', { id: id }).then(function () {
            toast('已删除', 'ok');
            route();
          }).catch(function (err) { toast(err.message, 'err'); });
        });
      });

      var form = document.getElementById('addr-page-form');
      form.addEventListener('submit', function (ev) {
        ev.preventDefault();
        var linkman = form.linkman.value.trim();
        var phone = form.phone.value.trim();
        var address = form.address.value.trim();
        var errEl = document.getElementById('ad-error');
        errEl.textContent = '';
        if (!linkman || !phone || !address) { errEl.textContent = '请完整填写收货人、手机号和详细地址'; return; }
        api('/user/address/save', { add: { linkman: linkman, phone: phone, address: address } }).then(function () {
          toast('地址已保存', 'ok');
          route();
        }).catch(function (err) { errEl.textContent = err.message || '保存失败'; });
      });
    });
  }


  /* ------------------------------------------------------------------ AI 导购/客服悬浮窗 */
  function initAiWidget() {
    var fab = document.getElementById('ai-fab');
    var panel = document.getElementById('ai-panel');
    if (!fab || !panel) return;
    var messages = document.getElementById('ai-messages');
    var form = document.getElementById('ai-form');
    var input = document.getElementById('ai-input');
    var sendBtn = document.getElementById('ai-send');
    var closeBtn = document.getElementById('ai-close');
    var greeted = false;
    var busy = false;

    function currentSession() {
      var id = sessionStorage.getItem('store_ai_session');
      if (!id) {
        id = 's-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 8);
        sessionStorage.setItem('store_ai_session', id);
      }
      return id;
    }
    function scrollBottom() { messages.scrollTop = messages.scrollHeight; }
    function appendUser(text) {
      var div = document.createElement('div');
      div.className = 'ai-msg user';
      div.textContent = text;
      messages.appendChild(div);
      scrollBottom();
    }
    function appendBot(text, meta) {
      meta = meta || {};
      var div = document.createElement('div');
      div.className = 'ai-msg bot';
      var body = document.createElement('div');
      // 先整体转义，再把 #/product/<id> 变成可点击的站内链接
      body.innerHTML = esc(text).replace(/#\/product\/(\d+)/g, '<a href="#/product/$1">查看商品 #$1</a>');
      div.appendChild(body);
      var hasMeta = !!meta.mode || (meta.tool_calls && meta.tool_calls.length) || (meta.citations && meta.citations.length);
      if (hasMeta) {
        var m = document.createElement('div');
        m.className = 'ai-msg-meta';
        var bits = [];
        if (meta.mode) bits.push(meta.mode === 'llm' ? '大模型模式' : '规则检索模式');
        if (meta.tool_calls && meta.tool_calls.length) {
          bits.push('工具: ' + meta.tool_calls.map(function (t) { return t.name; }).join(' → '));
        }
        if (meta.latency_ms != null) bits.push(meta.latency_ms + ' ms');
        m.textContent = bits.join(' · ');
        div.appendChild(m);
        if (meta.citations && meta.citations.length) {
          var c = document.createElement('div');
          c.className = 'ai-msg-cites';
          c.textContent = '参考: ' + meta.citations.map(function (x) { return x.title + '（' + x.source + '）'; }).join('；');
          div.appendChild(c);
        }
      }
      messages.appendChild(div);
      scrollBottom();
      return div;
    }
    function openPanel() {
      panel.classList.add('open');
      panel.setAttribute('aria-hidden', 'false');
      fab.style.display = 'none';
      if (!greeted) {
        greeted = true;
        appendBot('你好，我是云集市 AI 助手，可以帮你推荐商品、查询商城政策（配送 / 退换货 / 发票 / 保修等），登录后还能查询你自己的订单。试试下面的快捷问题吧。', {});
      }
      setTimeout(function () { input.focus(); }, 50);
    }
    function closePanel() {
      panel.classList.remove('open');
      panel.setAttribute('aria-hidden', 'true');
      fab.style.display = '';
    }
    function renderAiAnswer(text) {
      return esc(text).replace(/#\/product\/(\d+)/g, '<a href="#/product/$1">查看商品 #$1</a>');
    }
    function buildAiMeta(bubble, meta) {
      qs('.ai-msg-meta, .ai-msg-cites', bubble).forEach(function (n) { bubble.removeChild(n); });
      meta = meta || {};
      var hasMeta = !!meta.mode || (meta.tool_calls && meta.tool_calls.length) || (meta.citations && meta.citations.length);
      if (!hasMeta) return;
      var m = document.createElement('div');
      m.className = 'ai-msg-meta';
      var bits = [];
      if (meta.mode) bits.push(meta.mode === 'llm' ? '大模型模式' : '规则检索模式');
      if (meta.tool_calls && meta.tool_calls.length) {
        bits.push('工具: ' + meta.tool_calls.map(function (t) { return t.name; }).join(' → '));
      }
      if (meta.latency_ms != null) bits.push(meta.latency_ms + ' ms');
      m.textContent = bits.join(' · ');
      bubble.appendChild(m);
      if (meta.citations && meta.citations.length) {
        var c = document.createElement('div');
        c.className = 'ai-msg-cites';
        c.textContent = '参考: ' + meta.citations.map(function (x) { return x.title + '（' + x.source + '）'; }).join('；');
        bubble.appendChild(c);
      }
    }
    function sendMessage(text) {
      text = (text || '').trim();
      if (!text || busy) return;
      busy = true;
      input.value = '';
      sendBtn.disabled = true;
      appendUser(text);
      var bubble = document.createElement('div');
      bubble.className = 'ai-msg bot';
      var body = document.createElement('div');
      body.innerHTML = '<span class="ai-typing">正在思考…</span>';
      bubble.appendChild(body);
      messages.appendChild(bubble);
      scrollBottom();

      var acc = '';
      var gotDone = false;
      var meta = { mode: null, tool_calls: [], citations: [], latency_ms: null };
      function renderBody() { body.innerHTML = renderAiAnswer(acc); scrollBottom(); }
      function setTyping(t) { body.innerHTML = '<span class="ai-typing">' + esc(t) + '</span>'; scrollBottom(); }
      function handleEvent(ev) {
        if (!ev || !ev.type) return;
        if (ev.type === 'start') {
          meta.mode = ev.mode || meta.mode;
          if (ev.mode === 'llm' && !acc) setTyping('大模型正在生成…');
        } else if (ev.type === 'reset') {
          acc = '';
          meta.mode = ev.mode || 'rule';
          meta.tool_calls = [];
          meta.citations = [];
          renderBody();
        } else if (ev.type === 'tool') {
          setTyping('正在调用工具：' + ev.name + '…');
        } else if (ev.type === 'delta') {
          if (!acc) body.innerHTML = '';
          acc += (ev.content || '');
          renderBody();
        } else if (ev.type === 'done') {
          gotDone = true;
          meta.mode = ev.mode || meta.mode;
          meta.tool_calls = ev.tool_calls || meta.tool_calls || [];
          meta.citations = ev.citations || meta.citations || [];
          meta.latency_ms = ev.latency_ms;
          if (!acc) acc = '（无回答）';
          renderBody();
          buildAiMeta(bubble, meta);
          scrollBottom();
        } else if (ev.type === 'error') {
          acc += '\n[错误] ' + (ev.message || '未知错误');
          renderBody();
        }
      }

      var headers = { 'Content-Type': 'application/json', 'Accept': 'text/event-stream' };
      if (state.token) headers['Authorization'] = 'Bearer ' + state.token;
      fetch(API_BASE + '/ai/chat/stream', {
        method: 'POST',
        headers: headers,
        body: JSON.stringify({ message: text, session_id: currentSession() })
      }).then(function (res) {
        if (!res.ok || !res.body) {
          return res.text().then(function (t) {
            var d = null;
            try { d = t ? JSON.parse(t) : null; } catch (e) { /* ignore */ }
            var detail = d && (d.detail || d.msg);
            if (detail && typeof detail !== 'string') detail = JSON.stringify(detail);
            throw new Error(detail || ('HTTP ' + res.status));
          });
        }
        var reader = res.body.getReader();
        var decoder = new TextDecoder('utf-8');
        var buffer = '';
        function pump() {
          return reader.read().then(function (r) {
            if (r.done) return;
            buffer += decoder.decode(r.value, { stream: true });
            var idx;
            while ((idx = buffer.indexOf('\n\n')) >= 0) {
              var block = buffer.slice(0, idx);
              buffer = buffer.slice(idx + 2);
              block.split('\n').forEach(function (line) {
                if (line.indexOf('data:') === 0) {
                  try { handleEvent(JSON.parse(line.slice(5).trim())); } catch (e) { /* ignore */ }
                }
              });
            }
            return pump();
          });
        }
        return pump().then(function () {
          if (!gotDone && !acc) setTyping('连接已结束但未收到回答，请重试');
        });
      }).catch(function (err) {
        setTyping('AI 助手暂时不可用：' + (err && err.message ? err.message : '未知错误'));
      }).then(function () {
        busy = false;
        sendBtn.disabled = false;
        input.focus();
      });
    }

    fab.addEventListener('click', openPanel);
    closeBtn.addEventListener('click', closePanel);
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      sendMessage(input.value);
    });
    qs('#ai-quick button', panel).forEach(function (b) {
      b.addEventListener('click', function () { sendMessage(b.getAttribute('data-q')); });
    });
  }

  /* ------------------------------------------------------------------ 启动 */
  function init() {
    renderHeader();
    initAiWidget();
    window.addEventListener('hashchange', route);
    route();
    refreshCartCount();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
