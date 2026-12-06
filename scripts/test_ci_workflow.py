"""Checks that pull requests build and scan the application image (CORE-027)."""

import re
import unittest
from pathlib import Path

WORKFLOW = Path(__file__).resolve().parents[1] / ".github" / "workflows" / "ci.yml"


def job(text, name):
    match = re.search(rf"(?ms)^  {re.escape(name)}:\n(.*?)(?=^  \S|\Z)", text)
    return match.group(1) if match else None


class PullRequestImageCheckTest(unittest.TestCase):
    def setUp(self):
        self.text = WORKFLOW.read_text()

    def test_image_check_runs_on_pull_requests_after_verify(self):
        body = job(self.text, "image-check")
        self.assertIsNotNone(body, "ci.yml must define an image-check job")
        self.assertRegex(body, r"needs:\s*verify")
        self.assertRegex(body, r"if:\s*github\.event_name == 'pull_request'")
        self.assertRegex(body, r"permissions:\s*\n\s+contents:\s*read\s*\n(?!\s+\w+:\s*write)")

    def test_image_check_is_pinned_by_commit(self):
        body = job(self.text, "image-check")
        self.assertRegex(
            body or "",
            r"uses:\s*Arkaa-Digital/arkaa-deploy/\.github/workflows/image-check\.yml@[0-9a-f]{40}\b",
        )

    def test_publishing_stays_on_pushes_and_tags(self):
        self.assertRegex(job(self.text, "image") or "", r"if:\s*github\.event_name == 'push'")
        self.assertRegex(job(self.text, "scan") or "", r"needs:\s*image")
        self.assertRegex(job(self.text, "release") or "", r"if:\s*github\.ref_type == 'tag'")


if __name__ == "__main__":
    unittest.main()
