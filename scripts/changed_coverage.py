"""Enforce domain and application line coverage for changed modules."""

import argparse
import subprocess
from pathlib import Path
from xml.etree import ElementTree


def changed_modules(root, base):
    diff = subprocess.check_output(
        ["git", "-C", str(root), "diff", "--name-only", "--no-renames", "-z",
         f"{base}...HEAD", "--"],
    )
    modules = set()
    for name in diff.decode(errors="surrogateescape").split("\0"):
        for parent in Path(name).parents:
            if parent == Path("."):
                break
            if (root / parent / "pom.xml").is_file():
                modules.add(parent)
                break
    return modules


def coverage_error(module):
    report = module / "target/site/jacoco/jacoco.xml"
    if not report.is_file():
        if any((module / "target/classes").rglob("*.class")):
            return "line coverage report is missing"
        return None

    covered = 0
    missed = 0
    for package in ElementTree.parse(report).findall("package"):
        if {"domain", "application"}.isdisjoint(package.attrib["name"].split("/")):
            continue
        lines = package.find("counter[@type='LINE']")
        if lines is not None:
            covered += int(lines.attrib["covered"])
            missed += int(lines.attrib["missed"])
    total = covered + missed
    if covered * 100 < total * 80:
        return f"domain/application line coverage {covered}/{total} ({covered / total:.2%}) is below 80%"
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Pull request base commit")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    errors = []
    for module in sorted(changed_modules(root, args.base)):
        error = coverage_error(root / module)
        if error:
            errors.append(f"{module}: {error}")
    for error in errors:
        print(error)
    return int(bool(errors))


if __name__ == "__main__":
    raise SystemExit(main())
