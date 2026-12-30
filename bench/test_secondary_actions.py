"""Synthetic, content-free geometry cases. See ARCHITECTURE.md for the device check."""
import unittest
from secondary_actions import check


def node(rect, text="", tap=False, kind="android.view.View"):
    return {"bounds": rect, "text": text, "clickable": str(tap).lower(), "class": kind}


class ActionPlacement(unittest.TestCase):
    screen = node("[0,0][540,960]")
    back = node("[9,45][81,117]", "Back", True)
    options = node("[459,45][531,117]", "Document options", True)
    web = node("[33,240][507,924]", kind="android.webkit.WebView")
    button = node("[33,144][160,216]", tap=True)
    label = node("[51,165][142,195]", "Read text")

    def test_isolated_action(self):
        old = [self.screen, self.back, self.button, self.label, self.web]
        self.assertIn("isolated", check(old, ["Read text"])[0])
        self.assertTrue(check(old, [], reader=True))
        self.assertTrue(check(old + [self.options], [], reader=True))

    def test_toolbar_and_document_content(self):
        screen = [self.screen, self.back, self.options, self.web]
        self.assertFalse(check(screen + [node("[46,280][165,310]", "Read text")], [], reader=True))
        self.assertTrue(check(screen[:-1], [], reader=True))

    def test_owned_controls(self):
        row = node("[33,144][507,216]", tap=True)
        self.assertFalse(check([self.screen, row, self.label], ["Read text"]))
        cancel = node("[350,148][440,210]", "Cancel", True)
        self.assertFalse(check([self.screen, self.button, self.label, cancel], ["Read text"]))
        self.assertTrue(check([self.screen, cancel], ["Read text"]))


if __name__ == "__main__":
    unittest.main()
