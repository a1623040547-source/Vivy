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
    def audit(self, css, expected, *extra, extra_html='', count=1):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            source = path / 'sample.html'
            source.write_text((HTML % css)+extra_html)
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
                self.assertEqual(len(report['sha256']), 8*count)
                self.assertEqual(len(report['screens']),count)
                self.rows = report['screens']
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

    def test_each_control(self):
        next_button = '<button id="other" style="left:100px">More</button>'
        self.audit('', 1, extra_html=next_button, count=2)
        self.assertEqual([r['changed'] for r in self.rows], [True,False])
        active = next_button.replace('id=', '''onclick="this.classList.add('picked');document.querySelector('#subject').classList.add('active')" id=''')
        self.audit('', 0, '--action','button:not(#other)','#subject.active',
                   '--action','#other','#other.picked', extra_html=active, count=2)
        self.assertTrue(all(r['changed'] for r in self.rows))

    def test_unmapped_role(self):
        row = self.audit('', 1, extra_html='<div role="button" id="extra">More</div>')
        self.assertIn('div#extra',row['omitted'])

    def test_painted_over(self):
        row = self.audit('#shield {display:block;background:black;pointer-events:none}', 1)
        self.assertTrue(row['changed'])
        self.assertEqual(row['paint_pixels'],0)

    def test_small_effective_span(self):
        row = self.audit('#shield {display:block;left:35px;width:2px}', 1)
        self.assertTrue(all(row['controls'][0]['hits']))
        self.assertLess(row['controls'][0]['spans'][0],44)

    def test_inserted_button(self):
        row = self.audit('', 1, extra_html="""<script>
          document.querySelector('button').addEventListener('click',()=>{
            const more=document.createElement('button');more.id='more';
            more.style.left='130px';document.body.append(more);
          });
        </script>""")
        self.assertIn('button#more',row['omitted'])

    def test_unassigned_listener(self):
        row = self.audit('', 1, extra_html="""<div id="more">Details</div>
            <script>document.querySelector('#more').addEventListener('click',
                e=>e.target.textContent='Opened')</script>""")
        self.assertIn('div#more', row['omitted'])

    def test_after_tap_listener(self):
        row = self.audit('', 1, extra_html="""<div id="next">Next</div>
            <script>document.querySelector('button').addEventListener('click',()=>{
              document.querySelector('#next').addEventListener('pointerup',()=>{})
            })</script>""")
        self.assertIn('div#next', row['omitted'])

    def test_off_axis_interceptor(self):
        row = self.audit('#shield {display:block;left:34px;top:34px;width:12px;height:12px}', 1)
        self.assertTrue(row['changed'])
        self.assertTrue(all(row['controls'][0]['hits']))
        self.assertGreaterEqual(min(row['controls'][0]['spans']), 44)
        self.assertIsNotNone(row['controls'][0]['gap'])

    def test_round_control_with_label(self):
        row = self.audit('button {border-radius:50%}', 0, extra_html="""<script>
          const button=document.querySelector('button');
          button.innerHTML='<span>Show</span>';
          button.addEventListener('click',()=>button.classList.add('active'));
        </script>""")
        self.assertIsNone(row['controls'][0]['gap'])

    def test_clip(self):
        row = self.audit('button {left:-3px}', 1)
        self.assertFalse(row['controls'][0]['visible'])

    def test_new_action(self):
        row = self.audit('button:focus ~ a, #subject.active ~ a {display:block} a {display:none}', 1,
                         extra_html='<a id="next" href="#step">Next</a>')
        self.assertIn('a#next', row['omitted'])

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
