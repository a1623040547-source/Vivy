"""Loopback only. Use a fresh synthetic Vivy chat with the reviewed 1.4.5 patch."""
import re
import ssl
import sys
from pathlib import Path
from http.server import ThreadingHTTPServer
import steer_provider as wire

DIGEST = '55c7c4a3fcb971dc700f44323024201a2909acba07ffb98fb68398bb614ae560'
SCREEN = dict(paper='#FAFCFF', ink='#080F22', accent='#145678', bubble='#8DE8FF',
              radius=18, dialog_radius=20, buttonRadius=16, surface='#FAFCFF',
              dialog_ink='#080F22', dialog_accent='#145678')

def decide(data):
    users = ' '.join(str(m['content']) for m in data['messages'] if m['role']=='user')
    results = [str(m['content']) for m in data['messages'] if m['role']=='tool']
    path = re.search(r'/data/[a-zA-Z0-9_./-]+/' + DIGEST, users.replace(chr(92), ''))
    if path and 'install the update on this phone' in users:
        if not results:
            p = path.group()
            return ('exec_command', dict(cmd=(
                f'test "$(sha256sum {p} | cut -c1-64)" = {DIGEST} && git apply --check {p} '
                f'&& git apply {p} && git apply --reverse --check {p} && echo AppliedOK'))), False
        if len(results)==1 and 'AppliedOK' in results[0]:
            return ('check_build', dict(criterion='The composer accepts input', checks=[
                dict(op='actionable', selector='requirement', criterion=1)])), False
        if len(results)==2 and 'AppliedOK' in results[0] and 'compileOnly' in results[1]:
            return ('install_update', dict(expected=SCREEN)), False
    return 'Review the Android receipt.', False

if __name__ == '__main__':
    cert = Path(sys.argv[1])
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert/'cert',cert/'key')
    wire.decide = decide
    with ThreadingHTTPServer(('127.0.0.1', int(sys.argv[2])), wire.Api) as server:
        server.pause = 0
        server.socket = tls.wrap_socket(server.socket,server_side=True)
        server.serve_forever()
