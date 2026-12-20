#!/usr/bin/env bash
# Renders the platform's TypeScript project template, at one ankka release, the way
# `ankka init application --language typescript` does, and removes what the forge does not use:
# the deploy workflow (the core deploys; research.md R2) and the sample component and its tests.
#
#   tools/render-template.sh [--init] [ankka-repo] [version]
#
# Without --init it renders into target/template-base/ and prints how application-template/
# differs from it, which is what to review on a platform upgrade: the forge's own files
# (forge/, and its edits to package.json, tsconfig.json, Dockerfile, ci.yml and README.md) are
# kept by hand. With --init it writes application-template/ from scratch, then adds the lockfile
# the platform's template lacks and its own CI requires (research.md R3).
set -euo pipefail

init=false
if [[ "${1:-}" == "--init" ]]; then init=true; shift; fi
root="$(cd "$(dirname "$0")/.." && pwd)"
ankka="${1:-$root/../ankka}"
version="${2:-0.21.0}"
protocol="${PROTOCOL_VERSION:-1.24}"
name="application"

out="$root/target/template-base"
rm -rf "$out"; mkdir -p "$out"

files=$(git -C "$ankka" ls-tree -r --name-only "v$version" \
  cli/src/main/templates/typescript cli/src/main/templates/common-service cli/src/main/templates/common)
for f in $files; do
  rel="${f#cli/src/main/templates/typescript/}"
  rel="${rel#cli/src/main/templates/common-service/}"
  rel="${rel#cli/src/main/templates/common/}"
  case "$rel" in
    .github/workflows/deploy.yml|src/*|test/*|.mcp.json|.claude/*) continue ;;
    # People's commit rules and the scaffold's own bookkeeping: only the core commits here.
    .githooks/*|.github/pull_request_template.md|.scaffold-modes) continue ;;
  esac
  mkdir -p "$out/$(dirname "$rel")"
  git -C "$ankka" show "v$version:$f" \
    | sed -e "s/{{name}}/$name/g" -e "s/{{module}}/$name/g" -e "s/{{module_snake}}/$name/g" \
          -e "s/{{ankka_version}}/$version/g" -e "s/{{protocol_version}}/$protocol/g" \
    > "$out/$rel"
done
echo "rendered ankka v$version's TypeScript template into $out"

if $init; then
  target="$root/application-template"
  mkdir -p "$target"
  cp -R "$out/." "$target/"
  (cd "$target" && npm install --package-lock-only --ignore-scripts --no-audit --no-fund)
  echo "wrote $target (with package-lock.json)"
else
  diff -ru "$out" "$root/application-template" \
    -x node_modules -x package-lock.json -x forge -x src -x test -x PURPOSE.md || true
fi
