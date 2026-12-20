#!/usr/bin/env bash
# The Builder is taught by the examples in its instructions. This proves they are right: every
# `ts` block that starts with `// <path>` is written into a copy of the application template, with a
# components list naming every class the examples export, and the copy is type-checked and tested,
# guard included. Run in this repository's CI.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cp -R "$root/application-template/." "$work/"
python3 - "$root/core/src/main/resources/instructions/builder.md" "$work" <<'PY'
import re, sys, os
md, out = open(sys.argv[1]).read(), sys.argv[2]
exports = []
for body, path in re.findall(r"```ts\n(// (\S+)\n.*?)```", md, re.S):
    os.makedirs(os.path.join(out, os.path.dirname(path)), exist_ok=True)
    open(os.path.join(out, path), "w").write(body)
    if path.startswith("src/") and path != "src/components.ts":
        for name in re.findall(r"export class (\w+)", body):
            exports.append((name, "./" + path[len("src/"):]))
lines = [f'import {{ {n} }} from "{m}"' for n, m in exports]
lines.append("")
lines.append("export const components = [" + ", ".join(n for n, _ in exports) + "]")
open(os.path.join(out, "src/components.ts"), "w").write("\n".join(lines) + "\n")
print("examples:", ", ".join(n for n, _ in exports))
PY
cd "$work"
if [[ ! -d node_modules ]]; then npm ci --no-audit --no-fund >/dev/null; fi
npx tsc
node --test 'forge/test/**/*.test.ts' 'test/**/*.test.ts'
