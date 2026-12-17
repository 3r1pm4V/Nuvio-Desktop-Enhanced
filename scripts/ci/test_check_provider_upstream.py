import unittest
from unittest.mock import patch, Mock
from check_provider_upstream import check, latest_commit, validate


def source(**changes):
    return dict(id="reviewed-sdk", kind="sdk_reference",
                repository="https://github.com/recloudstream/cloudstream.git",
                ref="refs/heads/master", approved_commit="a" * 40,
                license="GPL-3.0", license_url="https://github.com/recloudstream/cloudstream",
                **{}) | changes


class UpstreamTest(unittest.TestCase):
    def test_unchanged_and_changed(self):
        config = {"schema": 1, "sources": [source()]}
        self.assertEqual(check(config, lambda _: "a" * 40)["sources"][0]["status"], "unchanged")
        row = check(config, lambda _: "b" * 40)["sources"][0]
        self.assertEqual(row["status"], "review_required")
        self.assertEqual(row["approved_commit"], "a" * 40)

    def test_no_unapproved_host_or_ref(self):
        for changes in ({"repository": "http://github.com/a/b.git"},
                        {"repository": "https://github.com.evil.invalid/a/b.git"},
                        {"repository": "https://u:p@github.com/a/b.git"},
                        {"repository": "https://github.com/a/b.git?x=1"},
                        {"ref": "refs/heads/../main"},
                        {"ref": "--upload-pack=anything"}):
            with self.assertRaises(ValueError):
                validate(source(**changes))

    def test_check_failure_does_not_change_approved_pin(self):
        def unavailable(_):
            raise OSError("offline")
        row = check({"schema": 1, "sources": [source()]}, unavailable)["sources"][0]
        self.assertEqual(row["status"], "check_failed")
        self.assertEqual(row["approved_commit"], "a" * 40)

    @patch("check_provider_upstream.subprocess.run")
    def test_exact_ref(self, run):
        run.return_value = Mock(stdout=("b" * 40 + "\trefs/heads/master\n"))
        self.assertEqual(latest_commit(source()), "b" * 40)
        run.return_value = Mock(stdout=("b" * 40 + "\trefs/heads/other\n"))
        with self.assertRaises(ValueError):
            latest_commit(source())


if __name__ == "__main__":
    unittest.main()
