"""Checks the runtime stage of the application image."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCKERFILE = ROOT / "Dockerfile"
GITATTRIBUTES = ROOT / ".gitattributes"


def runtime_stage(text):
    stages = re.split(r"(?m)^FROM\s", text)
    return stages[-1]


def build_stage(text):
    stages = re.split(r"(?m)^FROM\s", text)
    return stages[1]


def instructions(stage):
    return [line.strip() for line in stage.splitlines() if line.strip() and not line.strip().startswith("#")]


class RuntimeStageTest(unittest.TestCase):
    def setUp(self):
        self.lines = instructions(runtime_stage(DOCKERFILE.read_text()))

    def test_applies_alpine_security_updates(self):
        upgrades = [i for i, line in enumerate(self.lines) if re.match(r"RUN\s+apk\s+upgrade\s+--no-cache\b", line)]
        self.assertTrue(upgrades, "runtime stage must run 'apk upgrade --no-cache'")

    def test_updates_run_before_switching_to_unprivileged_user(self):
        upgrade = next(i for i, line in enumerate(self.lines) if line.startswith("RUN apk upgrade"))
        user = next(i for i, line in enumerate(self.lines) if line.startswith("USER "))
        self.assertLess(upgrade, user)

    def test_runs_as_unprivileged_user(self):
        users = [line.split()[1] for line in self.lines if line.startswith("USER ")]
        self.assertEqual(users[-1], "10001:10001")


class WindowsCheckoutTest(unittest.TestCase):
    """The demo image builds from a Windows checkout, where Git may convert text files to CRLF."""

    def test_wrapper_is_checked_out_with_lf(self):
        rules = [line.split() for line in GITATTRIBUTES.read_text().splitlines() if line.strip()]
        self.assertIn(["mvnw", "text", "eol=lf"], rules)

    def test_build_stage_strips_carriage_returns_before_running_the_wrapper(self):
        lines = instructions(build_stage(DOCKERFILE.read_text()))
        strip = next((i for i, line in enumerate(lines) if line.startswith("RUN") and "\\r" in line and "mvnw" in line), None)
        self.assertIsNotNone(strip, "build stage must remove carriage returns from mvnw")
        run = next(i for i, line in enumerate(lines) if line.startswith("RUN ./mvnw"))
        self.assertLess(strip, run)


if __name__ == "__main__":
    unittest.main()
