"""Local HTTP test. Python 3.9+, JDK 17, Git, org.json 20240303.
python3 bench/skill_discovery.py JSON_JAR BASE_APK PATCH [INSTALLED_APK]
Only use reviewed local inputs. No release, APK or checkout directory is served.
"""
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.parse import urljoin
from http.client import HTTPConnection
from zipfile import ZipFile
import argparse, json, shutil, subprocess

ROOT = Path(__file__).resolve().parents[1]
VERSION = '640.1'
PIN = '0b31849bedb8de52331db112d4b5caf019e20592746872cde6373b9ab926be9f'
INDEX = '/skill-spec/index.json'
FILES = (INDEX, '/skill-spec/640.1.json', '/ARCHITECTURE.md',
         '/android/kernel/SkillScope.java', '/android/skills/SkillImport.java',
         '/android/skills/SkillRepository.java', '/android/skills/SkillModule.kt',
         '/android/compiler/SkillAssembly.java', '/application/skills/git/skill.json', '/application/skills/skill_creator/skill.json')


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path not in FILES:
            return self.send_error(404)
        data = (ROOT / self.path[1:]).read_bytes()
        if self.path == self.server.corrupt:
            data += b' '
        self.send_response(200)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def verify(data, expected):
    if sha256(data).hexdigest() != expected:
        raise ValueError('Digest mismatch')
    return data


def discover(server):
    def fetch(path):
        conn = HTTPConnection('127.0.0.1', server.server_port, timeout=5)
        try:
            conn.request('GET', path)
            response = conn.getresponse()
            if response.status != 200:
                raise ValueError(path)
            return response.read()
        finally:
            conn.close()

    index = json.loads(fetch(INDEX))
    record = index['versions'][VERSION]
    if index['current'] != VERSION or record['sha256'] != PIN:
        raise ValueError('Unexpected version or pin')
    location = urljoin(INDEX, record['path'])
    raw = verify(fetch(location), PIN)
    spec = json.loads(raw)
    if spec['version'] != VERSION:
        raise ValueError('Version mismatch')
    for role, resource in spec['resources'].items():
        data = verify(fetch(urljoin(location, resource['path'])), resource['sha256'])
        if role == 'guide':
            headings = [s.lstrip('# ') for s in data.decode().splitlines() if s.startswith('#')]
            if not set(resource['sections']).issubset(headings):
                raise ValueError('Stale guide link')
    print('HTTP discovery', VERSION, PIN, len(spec['resources']), 'resources')
    return raw


def extract(apk, dest):
    with ZipFile(apk) as archive:
        dest.write_bytes(archive.read('assets/source.json'))
    return dest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ['jar', 'base', 'patch']:
        parser.add_argument(key, type=Path)
    parser.add_argument('installed', nargs='?', type=Path)
    args = parser.parse_args()
    with HTTPServer(('127.0.0.1', 0), Handler) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            for path in ('/skill-spec/640.1.json', '/ARCHITECTURE.md'):
                server.corrupt = path
                try:
                    discover(server)
                except ValueError as error:
                    if str(error) != 'Digest mismatch':
                        raise
                    print('Rejected changed HTTP response', path)
                else:
                    raise AssertionError('Accepted changed content')
            server.corrupt = None
            raw = discover(server)
        finally:
            server.shutdown()
            thread.join()
    with TemporaryDirectory() as tmp:
        root = Path(tmp)
        manifest = root / 'manifest.json'
        manifest.write_bytes(raw)
        sources = ['android/compiler/SkillAssembly.java', 'android/kernel/SourceTree.java',
                   'android/kernel/SkillScope.java', 'android/skills/SkillImport.java',
                   'android/skills/RuntimePackages.java', 'android/skills/icons/SkillPng.java', 'bench/SkillReleaseCheck.java']
        subprocess.run(['javac', '-proc:none', '-cp', args.jar, '-d', root,
                        *(ROOT / p for p in sources)], check=True)
        cmd = ['java', '-cp', f'{root}:{args.jar}', 'app.vivy.android.SkillReleaseCheck',
               manifest, extract(args.base, root / 'base.json'), args.patch, root, shutil.which('git')]
        if args.installed:
            cmd.append(extract(args.installed, root / 'installed.json'))
        subprocess.run(cmd, check=True)


if __name__ == '__main__':
    main()
