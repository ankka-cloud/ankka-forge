#!/usr/bin/env bash
# Fetches the platform's guidance for writing TypeScript services, at one ankka release, into the
# core's resources, where the Builder agent reads it (research.md R11).
#
#   tools/fetch-guidance.sh [version]
#
# The source is the marketplace repository at the tag ankka-v<version>: the only versioned bundle
# of the guidance (the docs site serves only the latest release). A local clone beside this
# repository is used when it has the tag; otherwise the tag's archive is downloaded.
#
# Written: skills/<skill>.md for the seven skills that apply to a TypeScript service, the reference
# pages behind them de-duplicated under pages/, and index.json (name, title, bytes) of the pages.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
version="${1:-0.21.0}"
tag="ankka-v$version"
out="$root/core/src/main/resources/guidance"
work="$root/target/guidance-src"

skills=(ankka ankka-typescript ankka-entities ankka-views-consumers ankka-workflows ankka-agents ankka-endpoints)
pages=(
  build/event-sourced-entities.md build/key-value-entities.md build/views.md build/consumers.md
  build/workflows.md build/timers.md build/http-endpoints.md build/agents.md build/autonomous-agents.md
  build/component-client.md build/topics.md build/streaming.md build/multi-agent-orchestration.md
  build/serialization.md build/testing.md
  reference/typescript-sdk.md reference/limitations.md reference/error-codes.md
  get-started/first-service-typescript.md
  concepts/polyglot.md concepts/wire-names.md concepts/consistency.md concepts/effects.md
  concepts/components.md
)

rm -rf "$work"; mkdir -p "$work"
local_clone="$root/../ankka-marketplace"
if git -C "$local_clone" rev-parse -q --verify "refs/tags/$tag" >/dev/null 2>&1; then
  git -C "$local_clone" archive "$tag" plugins/ankka/skills | tar -x -C "$work"
else
  curl -fsSL "https://codeload.github.com/ankka-cloud/ankka-marketplace/tar.gz/refs/tags/$tag" \
    | tar -xz -C "$work" --strip-components=1 "ankka-marketplace-$tag/plugins/ankka/skills"
fi
src="$work/plugins/ankka/skills"

rm -rf "$out"; mkdir -p "$out/skills" "$out/pages"
for s in "${skills[@]}"; do cp "$src/$s/SKILL.md" "$out/skills/$s.md"; done

entries=()
for p in "${pages[@]}"; do
  found=""
  for s in "${skills[@]}"; do
    if [[ -f "$src/$s/references/$p" ]]; then found="$src/$s/references/$p"; break; fi
  done
  if [[ -z "$found" ]]; then echo "missing page $p" >&2; exit 1; fi
  mkdir -p "$out/pages/$(dirname "$p")"
  cp "$found" "$out/pages/$p"
  title=$(grep -m1 -E '^title:' "$found" | sed -E 's/^title: *//; s/"/\\"/g' || true)
  [[ -z "$title" ]] && title=$(grep -m1 -E '^# ' "$found" | sed -E 's/^# //; s/"/\\"/g')
  bytes=$(wc -c < "$found" | tr -d ' ')
  entries+=("  {\"page\": \"$p\", \"title\": \"$title\", \"bytes\": $bytes}")
done
{
  echo "{\"version\": \"$version\", \"pages\": ["
  (IFS=$'\n'; echo "${entries[*]}" | sed '$!s/$/,/')
  echo "]}"
} > "$out/index.json"
echo "wrote ${#skills[@]} skills and ${#pages[@]} pages for ankka $version into $out"
