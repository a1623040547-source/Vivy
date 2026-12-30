"""Synthetic offline smoke test. Run with python3 bench/test_preview_layers.py."""
import json
import os
from PIL import Image
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


HTML = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<style>
body { margin:0 }
button, #shield, #subject, #mask { position:absolute; left:20px; top:20px; width:56px; height:56px }
#subject, #mask { top:130px; width:120px; height:50px }
#subject.active { background:#101030 }
#mask { left:150px; background:white }
#shield { display:none }
%s
</style>
<button onclick="document.querySelector('#subject').classList.add('active')">Show</button>
<div id="shield"></div><div id="subject"></div><div id="mask"></div>"""


class PreviewTests(unittest.TestCase):
    def audit(self, css, expected, *extra):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            source = path / 'sample.html'
            source.write_text(HTML % css)
            output = path / 'result'
            result = subprocess.run([
                sys.executable, str(Path(__file__).with_name('preview_layers.py')),
                '--html', str(source), '--output', str(output), '--viewport', '320x430',
                '--target', 'button', '--subject', '#subject', '--occluder', '#mask',
                '--after', '#subject.active', '--settle', '0', '--minimum', '.95', '--delta', '90',
                *extra], capture_output=True, text=True)
            self.assertEqual(result.returncode, expected, result.stderr or result.stdout)
            if expected != 2:
                report = json.loads((output/'result.json').read_text())
                self.assertTrue(report['visual_review_required'])
                self.assertEqual(len(report['sha256']), 6)
                return report['screens'][0]

    @unittest.skipUnless(os.getenv('DESIGN_SURFACE_CHECK'), 'Set DESIGN_SURFACE_CHECK for Android integration')
    def test_combined(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            contract = root/'contract.json'
            contract.write_text(json.dumps({'density':1, 'states':{'sample':{'action':['target','Open',44]}}}))
            Image.new('RGB', (100, 100)).save(root/'sample.png')
            for width, code in ((56, 0), (30, 1)):
                (root/'sample.xml').write_text(
                    f'<hierarchy><node text="Open" clickable="true" enabled="true" bounds="[0,0][{width},56]"/></hierarchy>')
                self.audit('', code, '--surface-check', os.environ['DESIGN_SURFACE_CHECK'], str(contract), temp)

    def test_visible(self):
        self.assertEqual(self.audit('', 0)['fraction'], 1)

    def test_layer(self):
        self.assertAlmostEqual(self.audit('#mask {left:80px}', 1)['fraction'], .5)

    def test_invisible_edge_interceptor(self):
        row = self.audit('#shield {display:block;width:14px}', 1)
        self.assertTrue(row['changed'])
        self.assertFalse(row['controls'][0]['hits'][1])

    def test_scaled_target(self):
        self.assertEqual(self.audit('button {height:27px}', 1)['controls'][0]['size'][1], 27)

    def test_missing_selector(self):
        self.audit('', 2, '--subject', '.missing')


if __name__ == '__main__':
    unittest.main()
