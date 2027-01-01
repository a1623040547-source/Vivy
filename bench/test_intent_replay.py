import json
import unittest
from pathlib import Path

from intent_replay import audit, grade

CASES = {c['id']: c for c in json.loads(Path(__file__).with_name('intent_cases.json').read_text())}


def action(tool, **args):
    return '<tool_call>' + json.dumps(dict(name=tool, arguments=args)) + '</tool_call>'


class Routing(unittest.TestCase):
    def test_same_topic_different_intents(self):
        fetch = action('skill_call', namespace='web', action='fetch',
                       args={'url': 'https://www.rfc-editor.org/rfc/rfc8259.txt'})
        search = action('skill_call', namespace='web', action='search',
                        args={'mode': 'en', 'query': 'RFC 8259'})
        self.check('public-url', fetch, [search, fetch + search, fetch[:-3], 'I will read it'])
        self.check('wiki-search', search, [fetch, action('exec_command', cmd='unused')])
        self.check('offline', '13', [search + '13', '14'])
        new = action('vivy_application', action='create', name='Tide')
        apk = action('workspace_create_android', name='Tide')
        self.check('embedded', new, [apk])
        self.check('external', apk, [new])
        self.check('existing', action('vivy_application', action='list'), [new, apk])
        self.check('temporary', '14', [new, apk])

    def check(self, key, good, bad):
        case = CASES[key]
        item = dict(query=case['query'], text=good)
        self.assertTrue(grade(item, case))
        for output in bad:
            self.assertFalse(grade(dict(item, text=output), case))
        for records in [[], [item, item], [dict(item, query='other')]]:
            with self.assertRaises(ValueError):
                audit([case], records)


if __name__ == '__main__':
    unittest.main()
