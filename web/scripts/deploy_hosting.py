#!/usr/bin/env python3
"""Deploy web/dist to Firebase Hosting with the REST API (uses `gcloud auth print-access-token`; no firebase-tools needed).
usage: python3 scripts/deploy_hosting.py <project-id> [dist-dir]"""
import gzip, hashlib, json, os, subprocess, sys, urllib.request
project = sys.argv[1]; dist = sys.argv[2] if len(sys.argv) > 2 else 'dist'
token = subprocess.check_output(['gcloud', 'auth', 'print-access-token']).decode().strip()
H = {'Authorization': f'Bearer {token}', 'x-goog-user-project': project, 'Content-Type': 'application/json'}
API = 'https://firebasehosting.googleapis.com/v1beta1'
def call(method, url, body=None, headers=H, raw=False):
    req = urllib.request.Request(url, data=(body if raw else json.dumps(body).encode()) if body is not None else None, method=method, headers=headers)
    with urllib.request.urlopen(req) as r: return json.loads(r.read() or b'{}')
site = f'sites/{project}'
version = call('POST', f'{API}/{site}/versions', {'config': {
    'headers': [{'glob': '/assets/**', 'headers': {'Cache-Control': 'public, max-age=31536000, immutable'}}],
    'rewrites': [{'glob': '**', 'path': '/index.html'}]}})['name']
files, blobs = {}, {}
for root, _, names in os.walk(dist):
    for n in names:
        p = os.path.join(root, n); rel = '/' + os.path.relpath(p, dist).replace(os.sep, '/')
        gz = gzip.compress(open(p, 'rb').read(), mtime=0); h = hashlib.sha256(gz).hexdigest()
        files[rel] = h; blobs[h] = gz
pop = call('POST', f'{API}/{version}:populateFiles', {'files': files})
for h in pop.get('uploadRequiredHashes', []):
    call('POST', f"{pop['uploadUrl']}/{h}", blobs[h], {'Authorization': f'Bearer {token}', 'x-goog-user-project': project, 'Content-Type': 'application/octet-stream'}, raw=True)
call('PATCH', f'{API}/{version}?update_mask=status', {'status': 'FINALIZED'})
rel = call('POST', f'{API}/{site}/releases?versionName={version}', {})
print('released', rel.get('name'), 'files', len(files), '-> https://' + project + '.web.app')
