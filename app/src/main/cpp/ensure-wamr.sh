#!/usr/bin/env bash
set -euo pipefail

readonly WAMR_TAG="WAMR-2.4.6"
readonly WAMR_COMMIT="0fa421193212b3fb45c7f59ec53662cc2851fcc7"
readonly REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)"
readonly DEST="${WAMR_SOURCE_DIR:-${REPO_ROOT}/wasm-micro-runtime}"

if [[ -e "${DEST}/.git" ]]; then
  actual="$(git -C "${DEST}" rev-parse HEAD)"
  if [[ "${actual}" != "${WAMR_COMMIT}" ]]; then
    printf 'WAMR checkout at %s is %s, expected %s\n' "${DEST}" "${actual}" "${WAMR_COMMIT}" >&2
    exit 1
  fi
elif [[ -e "${DEST}" ]]; then
  printf 'WAMR destination exists but is not a git checkout: %s\n' "${DEST}" >&2
  exit 1
else
  mkdir -p "$(dirname "${DEST}")"
  git clone --depth 1 --filter=blob:none --no-checkout --branch "${WAMR_TAG}" \
    https://github.com/bytecodealliance/wasm-micro-runtime.git "${DEST}"
  git -C "${DEST}" checkout --detach "${WAMR_COMMIT}"
fi

actual="$(git -C "${DEST}" rev-parse HEAD)"
[[ "${actual}" == "${WAMR_COMMIT}" ]] || { echo "Unexpected WAMR commit: ${actual}" >&2; exit 1; }
printf 'export WAMR_SOURCE_DIR=%q\n' "${DEST}"
