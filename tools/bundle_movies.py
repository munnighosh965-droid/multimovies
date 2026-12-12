"""Build the offline movie grid and reuse ImageLoader's 342px cache keys."""
import concurrent.futures as futures
import http.client
import json
from pathlib import Path
import re
import threading
import urllib.parse
from bundle_bootstrap import ASSETS_DIR, UA, image_hash_key, is_valid_image_bytes, parse_mm_cards

assets = Path(ASSETS_DIR)
pages = assets / 'bootstrap' / 'movies'
local = threading.local()


def get(url):
    u = urllib.parse.urlsplit(url)
    if u.scheme != 'https' or u.hostname not in ('m1.multimovies.bar', 'image.tmdb.org'):
        raise ValueError(url)
    for attempt in range(3):
        try:
            if not hasattr(local, 'conn') or local.conn.host != u.hostname:
                local.conn = http.client.HTTPSConnection(u.hostname, timeout=10)
            local.conn.request('GET', u.path + ('?' + u.query if u.query else ''), headers={'User-Agent': UA})
            response = local.conn.getresponse()
            data = response.read()
            if response.status == 200:
                return data
            if response.status in (404, 429):
                break
        except (OSError, http.client.HTTPException):
            local.conn.close()
    raise IOError(url)


def page(n):
    html = get('https://m1.multimovies.bar/movies?page=' + str(n)).decode()
    current, total = map(int, re.search(r'Page (\d+) of (\d+)', html).groups())
    items = parse_mm_cards(html)
    if n != current or not items:
        raise ValueError(n)
    return dict(page=n, total=total, items=items)


def poster(url):
    key, remote = image_hash_key(url, 342)
    path = assets / 'posters' / key
    if path.exists():
        return True
    for candidate in dict.fromkeys([remote, url]):
        try:
            data = get(candidate)
            if is_valid_image_bytes(data) and len(data) < 350000:
                path.write_bytes(data)
                return True
        except (ValueError, IOError):
            pass
    return False


if __name__ == '__main__':
    pages.mkdir(parents=True, exist_ok=True)
    with futures.ThreadPoolExecutor(4) as pool:
        catalog = list(pool.map(page, range(1, 61)))
    for batch in catalog:
        (pages / (str(batch['page']) + '.json')).write_text(json.dumps(batch, ensure_ascii=False, separators=(',', ':')))
    urls = list(dict.fromkeys(i['poster'] for b in catalog for i in b['items'] if i['poster']))
    print('Unique posters', len(urls), flush=True)
    with futures.ThreadPoolExecutor(8) as pool:
        for i in range(0, len(urls), 100):
            chunk = urls[i:i+100]
            print(i, sum(pool.map(poster, chunk)), '/', len(chunk), flush=True)
