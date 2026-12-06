#!/usr/bin/env bash
# Send an alert from any shell with curl. No dependencies beyond curl.
#
#   NTFY_TOPIC=12345678901234567890 ./notify.sh
#
# The JSON envelope is the whole message body. ntfy stores the body verbatim, and
# the app parses it. Keep the topic private: it is the only secret needed.
set -euo pipefail

: "${NTFY_TOPIC:?Set NTFY_TOPIC to the line number shown in the app}"
SERVER="${NTFY_SERVER:-https://ntfy.sh}"

# One event id so the phone's acknowledgement can be matched to this message.
EVENT_ID="backup-$(date +%s)"

ENVELOPE=$(cat <<JSON
{
  "v": 2,
  "type": "alert",
  "title": "Backup finished",
  "message": "The nightly backup completed in 4 minutes.",
  "source": "backup-script",
  "priority": 3,
  "tags": ["backup"],
  "timestamp": $(date +%s)000,
  "id": "$EVENT_ID"
}
JSON
)

curl --fail --silent --show-error --retry 3 --max-time 20 \
  -H 'Content-Type: application/json' \
  --data-binary "$ENVELOPE" \
  "$SERVER/$NTFY_TOPIC"

echo "Sent $EVENT_ID"
