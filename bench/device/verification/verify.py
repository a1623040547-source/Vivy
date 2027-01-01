"""Independent checks of trusted project sources. No Android device or running peer required."""
import argparse
import json
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

HERE = Path(__file__).resolve().parent
HOST = HERE.parents[2]
CASES = {
    'host': 'Installation observer: foreground, callback races and interruption',
    'reach': 'Reach picker UI state: cancel, save, revoke and link lifetime',
    'archive': 'Archive standalone reader: navigation, missing chapter and scroll restoration',
    'pair': 'Vivy + Reach STATUS_V1: synthetic Android transport, real peer handlers',
    'probe': 'Archive standalone and embedded return behavior on JVM (set KOTLIN_HOME)',
}


def run(case, project, receipt, stage):
    def execute(*cmd):
        subprocess.run(cmd, cwd=project, check=True, timeout=60, stdout=sys.stderr)

    if case == 'host':
        execute(sys.executable, 'bench/update_recovery.py')
    elif case == 'reach':
        execute(sys.executable, 'tools/test_picker.py')
    elif case == 'pair':
        execute(sys.executable, HERE/'status_pair.py', project)
    elif case == 'archive':
        execute(sys.executable, '-B', '-c',
                'import sys,unittest; sys.path.insert(0,"tests"); '
                'from test_navigation import NavigationTest; '
                'unittest.main(defaultTest="NavigationTest.test_all_published_links")')
    else:
        kotlin = Path(os.environ['KOTLIN_HOME']).resolve()
        skill = HOST/'application/skills/vivy_core/skills/ui_preview'
        spec = json.loads((skill/'skill.json').read_text())
        archive = project/'application/skills/archive'
        app = json.loads((archive/'skill.json').read_text())
        if (spec['id'] != 'ui_preview' or 'check' not in spec['actions']
                or 'check' not in spec['actionSpecs'] or app['id'] != 'archive'
                or app['placement'] != 'applications'):
            raise ValueError('missing Verification or Archive registration')
        guide = json.loads((skill/spec['resources']['isolated_checks']).read_text())
        calls = [json.loads(e['text']) for e in guide['entries'] if e['text'].lstrip().startswith('{')]
        call, = [c for c in calls if c.get('args', {}).get('function') == 'dev.vivy.archive.verifyReaderReturn']
        args = call['args']
        if (call['namespace'] != 'ui_preview' or call['action'] != 'check'
                or args['files'] != ['android/probe/ReadingTrail.java', 'android/probe/ArchiveTrailProbe.kt']
                or args['function'] != 'dev.vivy.archive.verifyReaderReturn'):
            raise ValueError('unexpected probe entry')
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            sources = [project/'src/ReadingTrail.java', HERE/'ArchiveTrailProbe.kt',
                       archive/'native/ArchiveReadingTrail.java']
            snapshot = [src.read_bytes() for src in sources]
            files = [out/src.name for src in sources]
            for path, body in zip(files, snapshot):
                path.write_bytes(body)
            receipt.update(verificationVersion=spec['version'], archiveVersion=app['version'],
                           call=call, sha256={f.name: hashlib.sha256(b).hexdigest()
                                              for f, b in zip(files, snapshot)})
            # Keep both production Java classes unchanged. The adapter needs package access.
            adapter = out/'EmbeddedProbe.kt'
            adapter.write_text(files[1].read_text().replace('package dev.vivy.archive',
                'package app.vivy.android\nimport app.vivy.android.ArchiveReadingTrail as ReadingTrail'))
            entry = out/'Run.kt'
            entry.write_text('fun main() { check(dev.vivy.archive.verifyReaderReturn())\ncheck(app.vivy.android.verifyReaderReturn()) }')
            execute('javac', '-d', out, files[0], files[2])
            execute('java', '-cp', str(kotlin/'lib/*'), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
                    '-kotlin-home', kotlin, '-classpath', out, files[1], adapter, entry,
                    '-d', out/'probe.jar')
            execute('java', '-cp', os.pathsep.join(map(str, [out, out/'probe.jar',
                    kotlin/'lib/kotlin-stdlib.jar'])), 'RunKt')
            if stage:
                stage.mkdir()
                for relative, body in zip(args['files'], snapshot[:2]):
                    dest = stage/relative
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(body)
                (stage/'request.json').write_text(json.dumps(call, indent=2))
                receipt['staged'] = str(stage)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    parser.add_argument('case', choices=CASES, help='\n'.join(f'{k}: {v}' for k, v in CASES.items()))
    parser.add_argument('project', nargs='?', type=Path, help='Trusted Reach or Archive checkout (omit for host)')
    parser.add_argument('--stage', type=Path, help='Probe only: export the two portable sources and request to a new directory')
    args = parser.parse_args()
    if args.stage and args.case != 'probe':
        parser.error('--stage requires probe')
    if (args.case == 'host') != (args.project is None):
        parser.error('only host takes no project')
    project = (args.project or HOST).resolve()
    receipt = dict(schema=1, case=args.case, runtime='desktop', deviceVerified=False,
                   scope=CASES[args.case], passed=False)
    start = time.monotonic()
    try:
        for key, folder in [('runner', HERE), ('project', project)]:
            receipt[key] = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=folder,
                                                    text=True).strip()
            receipt[key+'Dirty'] = bool(subprocess.check_output(
                ['git', 'status', '--porcelain', '--untracked-files=normal'], cwd=folder))
        run(args.case, project, receipt, args.stage)
        receipt['passed'] = True
    except (OSError, subprocess.SubprocessError, KeyError, ValueError) as error:
        receipt['error'] = type(error).__name__
        print(error, file=sys.stderr)
    finally:
        receipt['elapsedMs'] = round((time.monotonic() - start) * 1000)
        print(json.dumps(receipt))
    return int(not receipt['passed'])


if __name__ == '__main__':
    sys.exit(main())
