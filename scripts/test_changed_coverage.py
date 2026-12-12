import subprocess
import tempfile
import unittest
from pathlib import Path

from changed_coverage import changed_modules, coverage_error


class ChangedCoverageTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def write(self, path, content=""):
        destination = self.root / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(content)

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.root), *args], text=True).strip()

    def test_checks_changed_modules_only_and_includes_paths_removed_by_a_move(self):
        self.git("init", "-q")
        self.write("pom.xml", "<project/>")
        for module in ("services/source", "services/destination", "shared-kernel"):
            self.write(f"{module}/pom.xml", "<project/>")
        source = "services/source/src/main/java/Example.java"
        self.write(source, "class Example {}")
        self.git("add", ".")
        identity = ("-c", "user.name=Engineering", "-c", "user.email=engineering@example.test")
        self.git(*identity, "commit", "-qm", "Initial modules")
        base = self.git("rev-parse", "HEAD")
        self.write("services/destination/src/main/java/Example.java", "class Example {}")
        (self.root / source).unlink()
        self.write("docs/context.md", "Example context")
        self.git("add", "-A")
        self.git(*identity, "commit", "-qm", "Move class")
        self.assertEqual(
            changed_modules(self.root, base),
            {Path("services/source"), Path("services/destination")},
        )

    def test_fails_below_eighty_percent_even_if_percentage_rounds_up(self):
        self.write(
            "target/site/jacoco/jacoco.xml",
            '<report><package name="com/arkaa/example/application">'
            '<counter type="LINE" missed="201" covered="799"/></package></report>',
        )
        self.assertIn("below 80%", coverage_error(self.root))

    def test_accepts_eighty_percent_on_domain_and_application_ignoring_adapters(self):
        self.write(
            "target/site/jacoco/jacoco.xml",
            '<report><package name="com/arkaa/example/domain/model">'
            '<counter type="LINE" missed="1" covered="4"/></package>'
            '<package name="com/arkaa/example/application">'
            '<counter type="LINE" missed="1" covered="4"/></package>'
            '<package name="com/arkaa/example/adapter">'
            '<counter type="LINE" missed="100" covered="0"/></package></report>',
        )
        self.assertIsNone(coverage_error(self.root))

    def test_requires_coverage_for_production_classes(self):
        self.assertIsNone(coverage_error(self.root))
        self.write("target/classes/com/arkaa/Example.class")
        self.assertIn("missing", coverage_error(self.root))


if __name__ == "__main__":
    unittest.main()
