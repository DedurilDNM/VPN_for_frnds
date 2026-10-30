#!/usr/bin/env bash
# Работа через мост (relay/relay.sh на российском VPS): ./use-relay.sh <IP моста>
exec "$(dirname "$0")/set-address.sh" "$@"
