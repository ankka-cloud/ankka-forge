#!/usr/bin/env bash
# The Builder is taught by the examples in its instructions. This proves they are right: every
# `rust` block that starts with `// <path>` is written into a copy of the application template, and
# the copy is linted and tested as the application's own workflow does it, guard included. Run in
# this repository's CI.
#
#   tools/check-builder-examples.sh [--fast]     # --fast leaves out the tests that need Docker
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
features=(--features slow)
if [[ "${1:-}" == "--fast" ]]; then features=(); fi
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
rsync -a --exclude target "$root/application-template/" "$work/"
python3 - "$root/core/src/main/resources/instructions/builder.md" "$work" <<'PY'
import re, sys, os
md, out = open(sys.argv[1]).read(), sys.argv[2]
written = []
for body, path in re.findall(r"```rust\n(// (\S+)\n.*?)```", md, re.S):
    os.makedirs(os.path.join(out, os.path.dirname(path)), exist_ok=True)
    open(os.path.join(out, path), "w").write(body)
    written.append(path)
if "src/lib.rs" not in written:
    sys.exit("the instructions have no example of src/lib.rs")
print("examples:", ", ".join(written))
PY
cd "$work"
# One target directory for every run on this machine, so only the examples are compiled again.
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$root/application-template/target}"
cargo clippy --workspace --all-targets "${features[@]}" --locked -- -D warnings
cargo test --workspace "${features[@]}" --locked
