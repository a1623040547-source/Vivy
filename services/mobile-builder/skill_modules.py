"""Read only packaged Skill files from explicit, pinned Git submodules. No network or checkout scripts."""
import base64
import json
import re
import subprocess
import sys
from pathlib import Path

PACKAGE = re.compile(r'application/skills/(?:[a-z][a-z0-9_]{0,30}/skills/){0,7}([a-z][a-z0-9_]{0,30})/(?:[\w-]{1,48}\.(?:json|png|svg)|AGENTS\.md|native/(?:[a-zA-Z_]\w{0,63}\.(?:kt|java)|AndroidManifest\.xml))', re.ASCII)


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
                or git(module, 'status', '--porcelain', '--untracked-files=no', '--', 'application/skills', 'integration/android')):
            raise ValueError('Checkout must match the pinned module: ' + rel)
        ids = {}
        for row in git(module, 'ls-tree', '-rz', rev, '--', 'application/skills').split(b'\0'):
            if not row:
                continue
            meta, key = row.split(b'\t', 1)
            path = key.decode()
            match = PACKAGE.fullmatch(path)
            if not match or not meta.startswith(b'100644 blob ') or path in files:
                raise ValueError('Unsupported or duplicate Skill file: ' + path)
            key_id = match[1]
            directory = path[:match.end(1)+1]
            if ids.setdefault(key_id, directory) != directory:
                raise ValueError('Duplicate Skill id: ' + key_id)
            raw = git(module, 'cat-file', 'blob', meta.split()[2].decode())
            files[path] = 'base64:' + base64.b64encode(raw).decode() if path.endswith('.png') else raw.decode()
        if not ids:
            raise ValueError('No Skills in ' + rel)
        overlay = git(module, 'ls-tree', '-rz', rev, '--', 'integration/android')
        for row in overlay.split(b'\0'):
            if not row:
                continue
            meta, filename = row.split(b'\t', 1)
            source = filename.decode().removeprefix('integration/android/')
            target = ids.get(name, '') + 'native/' + source
            if (name not in ids or not re.fullmatch(r'[A-Za-z_]\w{0,63}\.kt', source, re.ASCII)
                    or not meta.startswith(b'100644 blob ') or target in files):
                raise ValueError('Invalid native room source')
            files[target] = git(module, 'cat-file', 'blob', meta.split()[2].decode()).decode()
        for key, directory in ids.items():
            manifest = directory + 'skill.json'
            entry = json.loads(files[manifest])
            if key in pins or entry['id'] != key or entry.get('scope','project') != 'project':
                raise ValueError('Invalid module identity or scope: ' + key)
            if overlay and key == name:
                entry['nativeEntry'] = ''.join(x.capitalize() for x in name.split('_')) + 'RoomModule'
                if f"{directory}native/{entry['nativeEntry']}.kt" not in files:
                    raise ValueError('Missing native room entry')
            entry['sourceModule'] = name
            files[manifest] = json.dumps(entry, ensure_ascii=False, indent=2) + '\n'
            pins[key] = entry['version']
    return files, pins


if __name__ == '__main__':
    print(json.dumps(read_modules(Path.cwd(), sys.argv[1].split(',')), sort_keys=True))
