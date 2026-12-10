"""Prints one version's changelog entry from Changelog.kt as Markdown (used for GitHub release notes).

Usage: python3 changelog_entry.py 1.6.4
"""
import re
import sys

PATH = "shared/src/commonMain/kotlin/app/signotes/Changelog.kt"


def main() -> None:
    version = sys.argv[1]
    src = open(PATH, encoding="utf-8").read()
    # Entry("1.6.4", "10 Dec 2026", "Title", listOf( "line", "line", )),
    pattern = re.compile(
        r'Entry\(\s*"' + re.escape(version) + r'"\s*,\s*"([^"]*)"\s*,\s*"([^"]*)"\s*,\s*listOf\((.*?)\)\s*\)',
        re.S,
    )
    m = pattern.search(src)
    if not m:
        print(f"Signotes {version}\n\n(No changelog entry for {version}.)")
        return
    date, title, body = m.groups()
    lines = re.findall(r'"((?:[^"\\]|\\.)*)"', body)
    print(f"**{title}** · {date}\n")
    for line in lines:
        print(f"- {line}")


if __name__ == "__main__":
    main()
