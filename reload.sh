#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"
. "$HOME/an/st/tools/env.sh"
exec watchexec -e kt,kts,xml -i '**/build/**' -i '.gradle/**' -i '.kotlin/**' -- ./make.sh "$@"
