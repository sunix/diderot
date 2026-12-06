#!/usr/bin/env bash
# Wrapper — routes to getting-started (more stories can be added under demo/).
exec "$(CDPATH= cd -- "$(dirname "$0")" && pwd)/getting-started/demo.sh" "$@"