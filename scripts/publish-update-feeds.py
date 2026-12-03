"""Authenticate release metadata with the fixed private signer; publish only public envelopes."""
import argparse
import base64
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

REPO = 'StQuasimodo/Media-Library'
DOMAIN = b'MY_CINEMA_UPDATE_V1\n'
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('signer', ROOT / 'scripts/prepare-tv-signer.py')
signer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(signer)


def gh(*args):
    return subprocess.check_output(['gh', *args], text=True)


def version_tool(*args):
    return subprocess.check_output(['node', str(ROOT / 'scripts/release-version.mjs'), *args], text=True).strip()


def release_version(tag, platform):
    prefix = 'tv-v' if platform == 'tv' else 'v'
    return tag[len(prefix):] if tag.startswith(prefix) else None


def require_forward_feed(previous, candidate):
    order = int(version_tool('compare', candidate['version'], previous['version']))
    if order < 0 or (order == 0 and candidate != previous):
        raise ValueError('An existing feed version must not change or move backward')
    if candidate['platform'] == 'tv' and order > 0 and candidate['versionCode'] <= previous['versionCode']:
        raise ValueError('Android versionCode must also increase')


def sign(payload, key):
    expected = (ROOT / 'android-tv/development-signing.sha256').read_text().strip()
    if signer.fingerprint(key) != expected:
        raise ValueError('Private key does not match the pinned certificate')
    public = json.loads((ROOT / 'src/shared/data/update-signing.json').read_text())['certificatePem']
    pem = subprocess.run(['openssl', 'pkcs12', '-in', str(key), '-passin', 'pass:android', '-nodes', '-nocerts'], check=True, capture_output=True).stdout
    body = json.dumps(payload, ensure_ascii=False, separators=(',', ':'), sort_keys=True).encode()
    with tempfile.TemporaryDirectory(prefix='mycinema-update-sign-') as folder:
        root = Path(folder)
        (root / 'payload').write_bytes(DOMAIN + body)
        signature = subprocess.run(['openssl', 'dgst', '-sha256', '-sign', '/dev/stdin', str(root / 'payload')], input=pem, check=True, capture_output=True).stdout
        (root / 'signature').write_bytes(signature)
        pubkey = subprocess.run(['openssl', 'x509', '-pubkey', '-noout'], input=public.encode(), check=True, capture_output=True).stdout
        (root / 'public.pem').write_bytes(pubkey)
        subprocess.run(['openssl', 'dgst', '-sha256', '-verify', str(root / 'public.pem'), '-signature', str(root / 'signature'), str(root / 'payload')], check=True, capture_output=True)
    return {'payload': base64.b64encode(body).decode(), 'signature': base64.b64encode(signature).decode()}


def manifest(release, platform, channel):
    assets = [asset for asset in release['assets'] if asset['name'].endswith('.apk' if platform == 'tv' else '-Setup.exe')]
    if len(assets) != 1:
        raise ValueError('Expected one installable release asset')
    asset = assets[0]
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', asset.get('digest', '')):
        raise ValueError('GitHub asset digest missing')
    tag = release['tag_name']
    identity = json.loads(version_tool('read', platform, tag))
    if identity['version'] != release_version(tag, platform):
        raise ValueError('Release tag does not match the version in its source')
    result = {'format': 1, 'platform': platform, 'channel': channel, 'version': identity['version'],
              'versionCode': identity.get('versionCode', 0), 'minSdk': identity.get('minSdk', 0),
              'releaseUrl': release['html_url'], 'publishedAt': release['published_at'],
              'asset': {'name': asset['name'], 'url': asset['browser_download_url'],
                        'sha256': asset['digest'][7:], 'bytes': asset['size']}}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--keystore', type=Path, default=Path.home() / '.android/mycinema-tv-debug.keystore')
    parser.add_argument('--publish', action='store_true')
    args = parser.parse_args()
    rows = gh('api', f'repos/{REPO}/releases?per_page=100', '--paginate', '--jq', '.[]|@json').splitlines()
    releases = [release for row in rows if not (release := json.loads(row))['draft']]
    results = []
    for platform in ['windows', 'tv']:
        for channel in ['stable', 'preview']:
            candidates = {}
            for release in releases:
                value = release_version(release['tag_name'], platform)
                if value is not None and (channel == 'preview' or not release['prerelease']):
                    candidates[value] = release
            latest = version_tool('latest', *candidates)
            if not latest:
                continue
            payload = manifest(candidates[latest], platform, channel)
            relative = f'updates/{platform}-{channel}.json'
            path = ROOT / relative
            current = None
            if args.publish:
                lookup = subprocess.run(['gh', 'api', f'repos/{REPO}/contents/{relative}?ref=main'],
                                        text=True, capture_output=True)
                if lookup.returncode == 0:
                    current = json.loads(lookup.stdout)
                elif 'HTTP 404' not in lookup.stderr:
                    raise ValueError('Could not read the current published update feed')
            old = base64.b64decode(current['content']) if current else path.read_bytes() if path.exists() else None
            if old:
                previous = json.loads(base64.b64decode(json.loads(old)['payload']))
                require_forward_feed(previous, payload)
            envelope = sign(payload, args.keystore)
            data = (json.dumps(envelope, indent=2) + '\n').encode()
            path.parent.mkdir(exist_ok=True)
            path.write_bytes(data)
            if args.publish:
                if current and old == data:
                    continue
                body = {'message': f'chore: publish signed {platform} {channel} update feed', 'content': base64.b64encode(data).decode(), 'branch': 'main'}
                if current:
                    body['sha'] = current['sha']
                with tempfile.NamedTemporaryFile(mode='w', suffix='.json') as file:
                    json.dump(body, file);file.flush()
                    gh('api', '--method', 'PUT', f'repos/{REPO}/contents/{relative}', '--input', file.name)
            results.append({'feed': relative, 'version': payload['version'], 'sha256': payload['asset']['sha256']})
    print(json.dumps(results, indent=2))


if __name__ == '__main__':
    try:
        main()
    except Exception:
        raise SystemExit('Update feed preparation failed. Private signing output was suppressed; no replacement key generated.')
