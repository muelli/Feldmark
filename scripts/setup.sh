#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Run once after cloning: installs the git hooks and fetches the submodules.
set -euo pipefail
cd "$(dirname "$0")/.."
git config core.hooksPath scripts/hooks
git submodule update --init
echo "Git hooks installed from scripts/hooks."
