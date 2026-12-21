#!/usr/bin/env bash
# Incremental quality check for staged or modified Android files.
# Usage:
#   scripts/lint-changed.sh            # check git staged files (for pre-commit)
#   scripts/lint-changed.sh --working  # check unstaged + staged modified files
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

MODE="${1:---staged}"
if [[ "$MODE" == "--working" ]]; then
  DIFF_CMD=(git diff --name-only --diff-filter=ACMR HEAD)
else
  DIFF_CMD=(git diff --cached --name-only --diff-filter=ACMR)
fi

FILES=()
while IFS= read -r line; do
  [[ -n "$line" && -f "$line" ]] && FILES+=("$line")
done < <("${DIFF_CMD[@]}")

if (( ${#FILES[@]} == 0 )); then
  echo "[lint-changed] No changed files to inspect."
  exit 0
fi

# 1. Conflict markers & accidental secrets guard
for f in "${FILES[@]}"; do
  if grep -nE '^(<<<<<<< |=======$|>>>>>>> )' "$f" >/dev/null 2>&1; then
    echo "[lint-changed] ERROR: Merge conflict marker found in $f" >&2
    exit 1
  fi
done

if command -v gitleaks >/dev/null 2>&1 && [[ "$MODE" == "--staged" ]]; then
  gitleaks protect --staged --redact --config .gitleaks.toml
fi

# Bucket files by language
KT_FILES=()
for f in "${FILES[@]}"; do
  case "$f" in
    android/*.kt) KT_FILES+=("$f") ;;
  esac
done

# 2. Kotlin checks
if (( ${#KT_FILES[@]} > 0 )); then
  echo "[lint-changed] Checking ${#KT_FILES[@]} Kotlin file(s)..."
  if command -v detekt >/dev/null 2>&1; then
    INPUT=$(IFS=,; echo "${KT_FILES[*]}")
    detekt --config android/detekt.yml --build-upon-default-config --input "$INPUT"
  fi
fi

echo "[lint-changed] All checks passed."
