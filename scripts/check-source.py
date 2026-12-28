"""Check Kotlin files against the local branch base, including untracked work."""

from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
MAX_LINES = 600
DATA = "app/src/main/java/com/simplechat/app/data/"
UI_REFERENCE = re.compile(r"\bcom\.simplechat\.app\.ui\.")


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def main(base):
    paths = ("app/src/**/*.kt", "benchmark/src/**/*.kt")
    changed = git("diff", "--name-only", "-z", "--diff-filter=ACMR", base, "--", *paths)
    new = git("ls-files", "--others", "--exclude-standard", "-z", "--", *paths)
    originals = set(git("ls-tree", "-rz", "--name-only", base, "--", "app/src", "benchmark/src").split(b"\0"))
    errors = []
    for raw in sorted(set((changed + new).split(b"\0")) - {b""}):
        name = raw.decode()
        lines = (ROOT / name).read_bytes().splitlines()
        if len(lines) > MAX_LINES:
            previous = len(git("show", f"{base}:{name}").splitlines()) if raw in originals else 0
            if len(lines) > previous:
                errors.append(f"{name} grew from {previous} to {len(lines)} lines (limit {MAX_LINES})")
    for path in sorted((ROOT / DATA).rglob("*.kt")):
        for i, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            if UI_REFERENCE.search(line) and not line.lstrip().startswith(("//", "*", "/*")):
                errors.append(f"{path.relative_to(ROOT)}:{i} data depends on ui")
    if errors:
        sys.exit("\n".join(errors))
    print("Kotlin file sizes and data-layer imports passed")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "HEAD")
