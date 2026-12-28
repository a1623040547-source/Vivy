"""Read only packaged Skill files from explicit, pinned Git submodules. No network or checkout scripts."""
import base64
import json
import re
import subprocess
import sys
from pathlib import Path

PACKAGE = re.compile(r'application/skills/([a-z][a-z0-9_]{0,30})/(?:[\w-]{1,48}\.(?:json|png|svg)|AGENTS\.md|native/(?:[a-zA-Z_]\w{0,63}\.(?:kt|java)|AndroidManifest\.xml))', re.ASCII)


def git(root, *args):
    return subprocess.check_output(['git', '--no-replace-objects', '-C', str(root), *args])


def read_modules(root, names):
    files, pins = {}, {}
    for name in names:
        if not re.fullmatch('[a-z][a-z0-9_-]{0,47}', name):
            raise ValueError('Expected a module name')
        rel = 'modules/' + name
        module = root / rel
        link = git(root, 'ls-tree', 'HEAD', '--', rel).split()
        if len(link) != 4 or link[:2] != [b'160000', b'commit'] or not (module / '.git').exists():
            raise ValueError('Initialize the pinned submodule: ' + rel)
        rev = link[2].decode()
        if (Path(git(module, 'rev-parse', '--show-toplevel').decode().strip()).resolve() != module.resolve()
                or git(module, 'rev-parse', 'HEAD').decode().strip() != rev
                or git(module, 'status', '--porcelain', '--untracked-files=no', '--', 'application/skills')):
            raise ValueError('Checkout must match the pinned module: ' + rel)
        ids = set()
        for row in git(module, 'ls-tree', '-rz', rev, '--', 'application/skills').split(b'\0'):
            if not row:
                continue
            meta, key = row.split(b'\t', 1)
            path = key.decode()
            match = PACKAGE.fullmatch(path)
            if not match or not meta.startswith(b'100644 blob ') or path in files:
                raise ValueError('Unsupported or duplicate Skill file: ' + path)
            ids.add(match[1])
            raw = git(module, 'cat-file', 'blob', meta.split()[2].decode())
            files[path] = 'base64:' + base64.b64encode(raw).decode() if path.endswith('.png') else raw.decode()
        if not ids:
            raise ValueError('No Skills in ' + rel)
        for key in ids:
            entry = json.loads(files[f'application/skills/{key}/skill.json'])
            if key in pins or entry['id'] != key or entry.get('scope','project') != 'project':
                raise ValueError('Invalid module identity or scope: ' + key)
            pins[key] = entry['version']
    return files, pins


if __name__ == '__main__':
    print(json.dumps(read_modules(Path.cwd(), sys.argv[1].split(',')), sort_keys=True))
