#!/usr/bin/env python3
"""
Fetches live starter catalog snapshots from MultiMovies, MovieNation, and HDPlay4u
plus their compressed poster/backdrop assets into assets/ for instant zero-network first paint.
"""

import hashlib
import html
import json
import os
import re
import ssl
import subprocess
import tempfile
import time
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS_DIR = os.path.join(ROOT_DIR, "assets")
BOOTSTRAP_PATH = os.path.join(ASSETS_DIR, "bootstrap", "feed.json")
POSTERS_DIR = os.path.join(ASSETS_DIR, "posters")

UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
SSL_CTX = ssl.create_default_context()


def fetch_text(url, headers=None, timeout=14):
    req_headers = {"User-Agent": UA, "Accept-Encoding": "identity"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, headers=req_headers)
    with urllib.request.urlopen(req, timeout=timeout, context=SSL_CTX) as resp:
        return resp.read().decode("utf-8", "replace"), resp.geturl()


def strip_tags(s):
    if not s:
        return ""
    s = re.sub(r"<[^>]+>", " ", s)
    s = re.sub(r"[ \t\r\n]+", " ", s)
    return html.unescape(s).strip()


def first_match(pat, text, grp=1, flags=0):
    m = re.search(pat, text, flags)
    return m.group(grp) if m else ""


def fix_image_url(raw, tmdb_size="w500"):
    if not raw or "no-poster" in raw or "default-col" in raw:
        return ""
    raw = raw.strip()
    if raw.startswith("http://") or raw.startswith("https://"):
        return raw
    if raw.startswith("/t/p/"):
        return "https://image.tmdb.org" + raw
    if raw.startswith("/") and (raw.endswith(".jpg") or raw.endswith(".png")) and not raw.startswith("/assets"):
        return f"https://image.tmdb.org/t/p/{tmdb_size}{raw}"
    if raw.startswith("/"):
        return "https://m1.multimovies.bar" + raw
    return f"https://image.tmdb.org/t/p/{tmdb_size}/{raw}"


def upgrade_tmdb_poster(url, target_size):
    if not url:
        return ""
    url = url.replace("/t/p/w185/", f"/t/p/{target_size}/").replace("/t/p/w342/", f"/t/p/{target_size}/")
    if target_size == "w500" and "/t/p/original/" in url:
        url = url.replace("/t/p/original/", "/t/p/w500/")
    return url


def size_bucket(width):
    if width <= 0:
        return 0
    if width <= 100:
        return 92
    if width <= 200:
        return 185
    if width <= 440:
        return 342
    if width <= 600:
        return 500
    if width <= 1000:
        return 780
    return 1280


def sized_url(url, bucket):
    if not url:
        return ""
    norm = ("https://" + url[7:]) if url.startswith("http://image.tmdb.org/t/p/") else url
    prefix = "https://image.tmdb.org/t/p/"
    if not norm.startswith(prefix) or bucket == 0:
        return norm
    slash = norm.find("/", len(prefix))
    if slash < 0:
        return norm
    return f"{prefix}w{bucket}{norm[slash:]}"


def image_hash_key(url, width):
    bucket = size_bucket(width)
    remote = sized_url(url, bucket)
    raw_key = f"{remote}#{bucket}"
    return hashlib.sha1(raw_key.encode("utf-8")).hexdigest(), remote


def java_string_hash(s):
    h = 0
    for ch in s:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    if h >= 0x80000000:
        h -= 0x100000000
    return h


# ---------------- HDPlay4u ----------------

def parse_hdp_cards(html_text, base):
    items = []
    for attrs, inner in re.findall(r'<article\s+class=["\']poster-card["\']([^>]*)>([\s\S]*?)</article>', html_text, re.I):
        href = first_match(r'href=["\']([^"\']+)["\']', inner, 1, re.I)
        if not href:
            continue
        parsed = urllib.parse.urlparse(href)
        rel = parsed.path + (f"?{parsed.query}" if parsed.query else "")
        rel = re.sub(r'[?&]embed=1(?=&|$)', '', rel).rstrip('?&')
        if not rel or ("/watch/" not in rel and "/series/" not in rel):
            continue
        title = html.unescape(first_match(r'data-title=["\']([^"\']*)["\']', attrs, 1, re.I)).strip()
        if not title:
            title = strip_tags(first_match(r'class=["\'](?:poster|related)-name["\'][^>]*>([\s\S]*?)</(?:span|p|div)>', inner, 1, re.I))
        if not title:
            continue
        year = first_match(r'data-year=["\']([^"\']*)["\']', attrs, 1, re.I).strip()
        if not year:
            sub = strip_tags(first_match(r'class=["\'](?:poster|related)-sub["\'][^>]*>([\s\S]*?)</(?:span|p|div)>', inner, 1, re.I))
            year = first_match(r'\b(19\d{2}|20\d{2})\b', sub, 1)
        quality = first_match(r'data-quality=["\']([^"\']*)["\']', attrs, 1, re.I).strip()
        img = first_match(r'<img[^>]+src=["\']([^"\']+)["\']', inner, 1, re.I)
        if img.startswith("//"):
            img = "https:" + img
        elif img.startswith("/"):
            img = base + img
        poster = upgrade_tmdb_poster(img, "w500")
        if not poster:
            continue
        title_id = 3_000_000_000 + abs(java_string_hash(rel))
        items.append({
            "titleId": title_id,
            "title": title,
            "url": rel,
            "source": "hdplay4u",
            "type": "tv" if rel.startswith("/series/") else "movie",
            "year": year,
            "quality": quality,
            "poster": poster,
            "backdrop": poster,
            "overview": "",
            "label": "",
        })
    return items


def scrape_hdplay4u():
    base = "https://hdplay4u.tv"
    hdrs = {"Origin": base, "Referer": base + "/"}
    paths = ["/", "/?page=2", "/?type=movie", "/?type=series", "/?industry=bollywood"]
    results = {}
    with ThreadPoolExecutor(max_workers=5) as ex:
        futs = {p: ex.submit(fetch_text, base + p, hdrs) for p in paths}
        for p, fut in futs.items():
            try:
                html_text, _ = fut.result()
                results[p] = parse_hdp_cards(html_text, base)
            except Exception as e:
                print(f"[warn] hdplay4u {p}: {e}")
                results[p] = []

    latest = results.get("/", [])
    hero = []
    for it in latest[:8]:
        h = dict(it)
        h["label"] = "HDPLAY4U"
        hero.append(h)

    shelves = []
    if latest:
        shelves.append({"kicker": "NEW ON HDPLAY4U", "title": "Latest Releases", "path": "/", "items": latest[:20]})
    for p, k, t in [
        ("/?type=movie", "HD MOVIES", "Movies"),
        ("/?type=series", "BINGE SERIES", "Web Series"),
        ("/?industry=bollywood", "BOLLYWOOD", "Bollywood Releases"),
    ]:
        arr = results.get(p, [])
        if arr:
            shelves.append({"kicker": k, "title": t, "path": p, "items": arr[:20]})

    catalog = []
    for p in ["/", "/?page=2", "/?type=movie", "/?type=series"]:
        catalog.extend(results.get(p, []))
    return {"hero": hero, "shelves": shelves, "catalog": catalog}


# ---------------- MultiMovies ----------------

def parse_mm_cards(block):
    items = []
    for card in re.findall(r'<article class="poster-card">(.*?)</article>', block, re.S):
        raw_save = first_match(r'data-save-title="([^"]+)"', card, 1)
        item = None
        if raw_save:
            try:
                d = json.loads(html.unescape(raw_save))
                tid = int(d.get("titleId", d.get("id", 0)) or 0)
                title = str(d.get("title", d.get("name", "")) or "")
                url = str(d.get("url", "") or "")
                slug = str(d.get("slug", "") or "")
                raw_type = str(d.get("type", "") or "")
                if not raw_type and "/series/" in url:
                    raw_type = "tv"
                m_type = "tv" if raw_type.lower() in ("tv", "series") else "movie"
                if not url and tid > 0:
                    url = ("/series/" if m_type == "tv" else "/movie/") + (slug or str(tid))
                poster = fix_image_url(str(d.get("poster", d.get("poster_path", "")) or ""), "w500")
                backdrop = fix_image_url(str(d.get("backdrop", d.get("backdrop_path", "")) or ""), "w780")
                year = str(d.get("year", "") or "")
                if year == "0":
                    year = ""
                r = d.get("rating", "")
                rating = f"{float(r):.1f}" if isinstance(r, (int, float)) and r > 0 else ("" if str(r) == "0" else str(r))
                item = {
                    "titleId": tid,
                    "title": title,
                    "url": url,
                    "source": "mm",
                    "type": m_type,
                    "year": year,
                    "rating": rating,
                    "quality": str(d.get("quality", "") or ""),
                    "poster": poster,
                    "backdrop": backdrop,
                    "overview": "",
                    "label": "",
                }
            except Exception:
                item = None
        if item is None:
            href = first_match(r'href="(/[^\"]+)"', card, 1)
            img = fix_image_url(first_match(r'<img[^>]+src="([^"]+)"', card, 1), "w500")
            mid = first_match(r'-(\d+)(?:[/?#]|$)', href, 1)
            cap_idx = card.find("poster-caption")
            title = strip_tags(card[cap_idx:cap_idx + 350]) if cap_idx > 0 else ""
            if href and title:
                item = {
                    "titleId": int(mid) if mid else 0,
                    "title": title,
                    "url": href,
                    "source": "mm",
                    "type": "tv" if "/series/" in href else "movie",
                    "year": "",
                    "rating": "",
                    "quality": "",
                    "poster": img,
                    "backdrop": img,
                    "overview": "",
                    "label": "",
                }
        if item and item["title"] and item["url"]:
            rat = strip_tags(first_match(r'<span class="poster-rating">(.*?)</span>', card, 1, re.S)).replace("★", "").strip()
            if rat:
                item["rating"] = rat
            if item["poster"] or item["backdrop"]:
                items.append(item)
    return items


def scrape_multimovies():
    base = "https://m1.multimovies.bar"
    html_home, _ = fetch_text(base + "/")
    hero = []
    for blk in re.findall(r'<article class="cinema-slide[^\"]*"[^>]*>(.*?)</article>', html_home, re.S):
        backdrop = fix_image_url(first_match(r'class="cinema-backdrop"[^>]+(?:src|data-tv-src)="([^"]+)"', blk, 1), "w1280")
        label = strip_tags(first_match(r'<div class="hero-label">(.*?)</div>', blk, 1, re.S))
        title = strip_tags(first_match(r'<h2 class="hero-slide-heading">(.*?)</h2>', blk, 1, re.S))
        rating = strip_tags(first_match(r'<strong class="rating">(.*?)</strong>', blk, 1, re.S)).replace("★", "").strip()
        quality = strip_tags(first_match(r'<span class="quality-tag">(.*?)</span>', blk, 1, re.S))
        overview = strip_tags(first_match(r'<p>(.*?)</p>', blk, 1, re.S))
        url = first_match(r'class="hero-cta"[^>]*>\s*<a[^>]+href="(/[^\"]+)"', blk, 1, re.S)
        tid = first_match(r'-(\d+)(?:[/?#]|$)', url, 1)
        year = ""
        m_type = "tv" if "/series/" in url else "movie"
        for sp in re.findall(r'<span>(.*?)</span>', blk, re.S):
            t = strip_tags(sp)
            if re.match(r'^\d{4}.*', t) and not year:
                year = t
            elif t.lower() == "series":
                m_type = "tv"
            elif t.lower() == "movie":
                m_type = "movie"
        if title and url and backdrop:
            hero.append({
                "titleId": int(tid) if tid else 0,
                "title": title,
                "url": url,
                "source": "mm",
                "type": m_type,
                "year": year,
                "rating": rating,
                "quality": quality,
                "poster": "",
                "backdrop": backdrop,
                "overview": overview,
                "label": label,
            })

    def slice_mod(marker):
        s = html_home.find(marker)
        if s < 0:
            return ""
        n = html_home.find("data-home-module=", s + len(marker))
        return html_home[s:n] if n > s else html_home[s:]

    shelves = []
    for mod, k, t, p in [
        ('data-home-module="trending_shelf"', "YOUR NEXT DISCOVERY", "Featured selections", "/catalog?featured=1"),
        ('data-home-module="latest_movies"', "NEW RELEASES", "Recently updated movies", "/movies"),
        ('data-home-module="tv_series"', "BINGE WORTHY", "Recently updated series", "/series"),
    ]:
        sec = slice_mod(mod)
        cards = parse_mm_cards(sec) if sec else []
        if cards:
            shelves.append({"kicker": k, "title": t, "path": p, "items": cards})

    top_blk = slice_mod('data-home-module="top_rated"')
    top_movies, top_series = [], []
    if top_blk:
        idx_m = top_blk.find("top-list-movies")
        idx_t = top_blk.find("top-list-tv")
        top_m_html = top_blk[idx_m:idx_t] if (idx_m >= 0 and idx_t > idx_m) else ""
        top_t_html = top_blk[idx_t:] if idx_t >= 0 else ""
        for blk, target in [(top_m_html, top_movies), (top_t_html, top_series)]:
            for li in re.findall(r'<li>(.*?)</li>', blk, re.S)[:10]:
                arr = parse_mm_cards(f'<article class="poster-card">{li}</article>')
                if arr:
                    rat = strip_tags(first_match(r'<b>(.*?)</b>', li, 1, re.S)).replace("★", "").strip()
                    if rat:
                        arr[0]["rating"] = rat
                    target.append(arr[0])

    catalog = []
    for path in ["/catalog", "/catalog?page=2"]:
        try:
            cat_html, _ = fetch_text(base + path)
            catalog.extend(parse_mm_cards(cat_html))
        except Exception as e:
            print(f"[warn] mm {path}: {e}")

    return {"hero": hero, "shelves": shelves, "topMovies": top_movies, "topSeries": top_series, "catalog": catalog}


# ---------------- MovieNation ----------------

def parse_mn_cards(html_text, base):
    items = []
    for attrs, inner in re.findall(r'<a([^>]*class=["\'][^"\']*wp-dle-generated-card[^"\']*["\'][^>]*)>([\s\S]*?)</a>', html_text, re.I):
        href = first_match(r'href=["\']([^"\']+)["\']', attrs, 1, re.I)
        if not href:
            continue
        parsed = urllib.parse.urlparse(href)
        rel = parsed.path or "/"
        raw_title = html.unescape(first_match(r'data-title=["\']([^"\']+)["\']', attrs, 1, re.I)).strip()
        if not raw_title:
            raw_title = strip_tags(first_match(r'<p[^>]*class=["\'][^"\']*poster-title[^"\']*["\'][^>]*>([\s\S]*?)</p>', inner, 1, re.I))
        if not raw_title:
            continue
        img = first_match(r'<img[^>]+(?:data-src|src)=["\']([^"\']+)["\']', inner, 1, re.I)
        if img.startswith("//"):
            img = "https:" + img
        elif img.startswith("/"):
            img = base + img
        if not img:
            continue
        low = raw_title.lower()
        is_series = ("season" in low or "web series" in low or "episodes" in low
                     or bool(re.search(r'\bs0?\d{1,2}\b', low)))
        year = first_match(r'\((19\d{2}|20\d{2})\)', raw_title, 1)
        res = "4K" if ("2160p" in low or "4k" in low) else ("1080p" if "1080p" in low else ("720p" if "720p" in low else ("480p" if "480p" in low else "")))
        tag = "WEB-DL" if ("web-dl" in low or "webdl" in low) else ("BluRay" if "bluray" in low else ("PreDvD" if "predvd" in low else ("HQCam" if ("hqcam" in low or "hdcam" in low or "camrip" in low) else "")))
        quality = f"{tag} · {res}" if (tag and res) else (res or tag)

        s = re.sub(r'^Download\s+', '', raw_title.strip(), flags=re.I).strip()
        ym = re.search(r'\((19\d{2}|20\d{2})\)', s)
        base_name = s[:ym.start()].strip() if (ym and ym.start() > 0) else s
        base_name = re.sub(r'[|\-–]+$', '', base_name).strip()
        sm = re.search(r'(?:Season|S)[\s\-_]*0*(\d+)', raw_title, re.I)
        if is_series and sm and "season" not in base_name.lower():
            base_name = f"{base_name} · Season {int(sm.group(1))}"
        if len(base_name) > 64:
            base_name = base_name[:61].strip() + "…"

        pid = first_match(r'/(\d+)-', rel, 1)
        tid = (2_000_000_000 + int(pid)) if pid else (2_000_000_000 + abs(java_string_hash(rel)))
        items.append({
            "titleId": tid,
            "title": base_name,
            "url": rel,
            "source": "movienation",
            "type": "tv" if is_series else "movie",
            "year": year,
            "quality": quality,
            "poster": img,
            "backdrop": img,
            "overview": "",
            "label": "",
        })
    return items


def scrape_movienation():
    _, resolved = fetch_text("https://movienation.bond/")
    p = urllib.parse.urlparse(resolved)
    base = f"{p.scheme}://{p.netloc}"
    hdrs = {"Origin": base, "Referer": base + "/"}
    paths = ["/", "/page/2/", "/hollywood-hindi-movies/", "/web-series/", "/bollywood-movies/"]
    results = {}
    with ThreadPoolExecutor(max_workers=5) as ex:
        futs = {path: ex.submit(fetch_text, base + path, hdrs) for path in paths}
        for path, fut in futs.items():
            try:
                html_text, _ = fut.result()
                results[path] = parse_mn_cards(html_text, base)
            except Exception as e:
                print(f"[warn] movienation {path}: {e}")
                results[path] = []

    latest = results.get("/", [])
    hero = []
    for it in latest[:8]:
        h = dict(it)
        h["label"] = "MOVIENATION"
        hero.append(h)

    shelves = []
    if latest:
        shelves.append({"kicker": "NEW ON MOVIENATION", "title": "Latest Releases", "path": "/", "items": latest[:20]})
    for p_path, k, t in [
        ("/hollywood-hindi-movies/", "HOLLYWOOD HINDI", "Hollywood Hindi Dubbed"),
        ("/web-series/", "BINGE SERIES", "Web Series & Originals"),
        ("/bollywood-movies/", "INDIAN CINEMA", "Bollywood Releases"),
    ]:
        arr = results.get(p_path, [])
        if arr:
            shelves.append({"kicker": k, "title": t, "path": p_path, "items": arr[:18]})

    catalog = []
    for p_path in ["/", "/page/2/"]:
        catalog.extend(results.get(p_path, []))
    return {"hero": hero, "shelves": shelves, "catalog": catalog}


def is_valid_image_bytes(data):
    if not data or len(data) < 300:
        return False
    return (
        data[:3] == b"\xff\xd8\xff"
        or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")
        or data[:8] == b"\x89PNG\r\n\x1a\n"
    )


def optimize_image_bytes(data, target_width):
    if not data or target_width <= 0 or len(data) <= 42 * 1024:
        return data
    tmp_in = None
    tmp_out = None
    try:
        ext = ".webp" if (data[:4] == b"RIFF" and data[8:12] == b"WEBP") else ".img"
        fd_in, tmp_in = tempfile.mkstemp(suffix=ext)
        os.write(fd_in, data)
        os.close(fd_in)
        fd_out, tmp_out = tempfile.mkstemp(suffix=".webp")
        os.close(fd_out)
        vf = f"scale='min(iw,{target_width})':-2"
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-y", "-i", tmp_in, "-frames:v", "1",
             "-vf", vf, "-c:v", "libwebp", "-quality", "80", tmp_out],
            check=True,
            timeout=15,
        )
        with open(tmp_out, "rb") as f:
            out = f.read()
        if is_valid_image_bytes(out) and len(out) < len(data):
            return out
    except Exception:
        pass
    finally:
        for p in (tmp_in, tmp_out):
            if p and os.path.exists(p):
                try:
                    os.remove(p)
                except OSError:
                    pass
    return data


def download_asset(task):
    hkey, remote_url, orig_url, target_w = task
    out_path = os.path.join(POSTERS_DIR, hkey)
    if os.path.exists(out_path) and os.path.getsize(out_path) >= 300:
        with open(out_path, "rb") as f:
            existing = f.read()
        opt = optimize_image_bytes(existing, target_w)
        if opt is not existing and len(opt) < len(existing):
            with open(out_path, "wb") as f:
                f.write(opt)
            return hkey, len(opt), True
        return hkey, len(existing), True

    for candidate in (remote_url, orig_url):
        if not candidate:
            continue
        try:
            origin = urllib.parse.urlparse(candidate)
            ref = f"{origin.scheme}://{origin.netloc}/"
            req = urllib.request.Request(
                candidate,
                headers={
                    "User-Agent": UA,
                    "Accept": "image/webp,image/apng,image/jpeg,image/*,*/*;q=0.8",
                    "Referer": ref,
                },
            )
            with urllib.request.urlopen(req, timeout=10, context=SSL_CTX) as resp:
                if resp.getcode() != 200:
                    continue
                data = resp.read()
            if is_valid_image_bytes(data):
                data = optimize_image_bytes(data, target_w)
                with open(out_path, "wb") as f:
                    f.write(data)
                return hkey, len(data), False
        except Exception:
            pass
    return hkey, 0, False


def main():
    t0 = time.time()
    os.makedirs(os.path.dirname(BOOTSTRAP_PATH), exist_ok=True)
    os.makedirs(POSTERS_DIR, exist_ok=True)

    print("Scraping live starter feeds (HDPlay4u, MultiMovies, MovieNation)...")
    with ThreadPoolExecutor(max_workers=3) as ex:
        f_hdp = ex.submit(scrape_hdplay4u)
        f_mm = ex.submit(scrape_multimovies)
        f_mn = ex.submit(scrape_movienation)
        hdp = f_hdp.result()
        mm = f_mm.result()
        mn = f_mn.result()

    bundle = {"generatedAt": int(time.time()), "hdplay4u": hdp, "mm": mm, "movienation": mn}
    with open(BOOTSTRAP_PATH, "w", encoding="utf-8") as f:
        json.dump(bundle, f, ensure_ascii=False, separators=(",", ":"))

    # Collect every artwork URL + exact bucket used by ImageLoader across all screens
    targets = {}  # hashKey -> (hashKey, remote, origUrl)

    def add_target(url, width):
        if not url:
            return
        bucket = size_bucket(width)
        hkey, remote = image_hash_key(url, width)
        if hkey not in targets:
            targets[hkey] = (hkey, remote, url, bucket)

    for prov in (hdp, mm, mn):
        for h in prov.get("hero", []):
            bg = h.get("backdrop") or h.get("poster") or ""
            add_target(bg, 960)   # Hero carousel (w780)
            add_target(h.get("poster") or bg, 342)  # Cards / Explore / Detail
        for sh in prov.get("shelves", []):
            for it in sh.get("items", []):
                art = it.get("poster") or it.get("backdrop") or ""
                add_target(art, 342)
        for it in prov.get("topMovies", []) + prov.get("topSeries", []):
            art = it.get("poster") or it.get("backdrop") or ""
            add_target(art, 138)  # 46dp Top list thumbs (w185)
            add_target(art, 342)
        for it in prov.get("catalog", []):
            art = it.get("poster") or it.get("backdrop") or ""
            add_target(art, 342)

    print(f"Found {len(targets)} unique image assets across {sum(len(p['catalog']) for p in (hdp, mm, mn))} catalog items.")
    ok_keys = set()
    total_bytes = 0
    with ThreadPoolExecutor(max_workers=18) as ex:
        for hkey, size, _ in ex.map(download_asset, targets.values()):
            if size > 0:
                ok_keys.add(hkey)
                total_bytes += size

    # Prune stale asset files not in current feed snapshot
    removed = 0
    for fn in os.listdir(POSTERS_DIR):
        if fn not in ok_keys:
            try:
                os.remove(os.path.join(POSTERS_DIR, fn))
                removed += 1
            except OSError:
                pass

    feed_kb = os.path.getsize(BOOTSTRAP_PATH) / 1024.0
    print(f"Bundled {len(ok_keys)}/{len(targets)} images ({total_bytes / (1024*1024):.2f} MB) + feed.json ({feed_kb:.1f} KB); pruned {removed} old files in {time.time() - t0:.2f}s.")


if __name__ == "__main__":
    main()
