#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(git rev-parse --show-toplevel)"
CANONICAL="${ROOT_DIR}/.codex/skills/upstream-integration-governor/SKILL.md"
MIRROR="${ROOT_DIR}/webhome-devkit/skills/upstream-integration-governor/SKILL.md"

if [[ ! -f "${CANONICAL}" || ! -f "${MIRROR}" ]]; then
  echo "ERROR: Missing canonical or mirrored upstream-integration-governor SKILL.md" >&2
  exit 1
fi

if ! cmp -s "${CANONICAL}" "${MIRROR}"; then
  echo "ERROR: Upstream skill mirror drifted from canonical copy." >&2
  echo "Fix: cp .codex/skills/upstream-integration-governor/SKILL.md webhome-devkit/skills/upstream-integration-governor/SKILL.md" >&2
  exit 1
fi

bash -n "${ROOT_DIR}/.codex/scripts/task_guard.sh"
bash -n "${ROOT_DIR}/.codex/skills/upstream-integration-governor/scripts/verify_upstream_checkpoint.sh"
echo "OK: governance checks passed"
