"""Verify a finished APK's size, movie snapshot and local poster cache keys."""
import json
from pathlib import Path
import sys
import zipfile
from bundle_bootstrap import image_hash_key, is_valid_image_bytes


def verify(apk):
    size = apk.stat().st_size
    if size >= 100_000_000:
        raise ValueError(f'APK exceeds size budget: {size} bytes')
    seen = set()
    with zipfile.ZipFile(apk) as archive:
        for page in range(1, 61):
            batch = json.loads(archive.read(f'assets/bootstrap/movies/{page}.json'))
            if batch['page'] != page or len(batch['items']) != 30 or batch['total'] < page:
                raise ValueError(f'Bad page {page}')
            for item in batch['items']:
                url = item['url']
                if not url or not item['title'] or url in seen:
                    raise ValueError(f'Invalid or duplicate title on page {page}: {url}')
                seen.add(url)
                key, _ = image_hash_key(item['poster'], 342)
                data = archive.read('assets/posters/' + key)
                if not is_valid_image_bytes(data):
                    raise ValueError(f'Invalid local artwork for {url}')
    print(f'{size:,} bytes, {len(seen)} distinct movies with bundled posters')


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
