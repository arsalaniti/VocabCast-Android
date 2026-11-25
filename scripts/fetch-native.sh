#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p vendor
test ! -d vendor/whisper.cpp || exit 0
stage="$(mktemp -d vendor/.download.XXXXXX)"
trap 'rm -rf "$stage"' EXIT
curl -fL --retry 2 https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/refs/tags/v1.7.6 -o "$stage/source.tgz"
printf '%s  %s\n' 166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e "$stage/source.tgz" | sha256sum --check
tar -xzf "$stage/source.tgz" -C "$stage"
mv "$stage/whisper.cpp-1.7.6" vendor/whisper.cpp
