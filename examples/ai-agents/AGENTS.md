# Using Ntfy Phone from a coding agent

The phone is a notification receiver, not a chat partner. It rings, speaks and
records what it was told; it can also acknowledge that you were reached.

## The one command to remember

```bash
python3 python/ntfy-phone.py call \
  --topic "$NTFY_TOPIC" \
  --name "Coding agent" \
  --about "Build finished" \
  --priority high \
  --wait-ack 120 \
  "The build finished. Two tests are still failing; I am looking at them now."
```

`--wait-ack` prints `ACKED …` when the user has seen it, or exits 6 if they did not
within the timeout. Use it when the next step depends on them being reachable.

## Rules that keep it useful

1. **Never guess the topic.** Ask for the line number shown on the app's main
   screen, or read `NTFY_TOPIC` from the environment. A wrong topic is silent.
2. **Send a summary, not a log.** One or two sentences a person can understand out
   loud. Put the detail in the transcript or the repository, not the call.
3. **Do not loop.** One call per event. If it is not answered, use `--wait-ack` once
   and stop; the phone already has bounded repeats if the user enabled them.
4. **Pick the type deliberately.**

   | Situation | Type | Priority |
   | --- | --- | --- |
   | Needs a human now | `call` | 5 `urgent` |
   | Work finished, worth hearing | `call` | 4 `high` |
   | Status worth a notification | `alert` | 3 `default` |
   | Record it, no interruption | `silent` | 2 `low` |

5. **Say who you are.** Set `--source` (or `--name`) so the notification says
   `via coding-agent`; the user may have several agents sending to one phone.
6. **Never put a secret in a message.** The topic is a bearer secret and, on public
   ntfy.sh, unencrypted messages are readable by anyone who knows it. Use `--key`
   with the app's call key for anything private.

## Notification instead of a call

```bash
python3 python/ntfy-phone.py notify --topic "$NTFY_TOPIC" \
  --type alert --source coding-agent \
  --title "Tests green" "All 214 tests pass; opening the pull request."
```

```bash
python3 python/ntfy-phone.py notify --topic "$NTFY_TOPIC" \
  --type silent --title "Nightly summary" "Three repositories checked; no findings."
```

## Inside a Claude Code / Codex / Cursor rules file

```markdown
When a long-running task finishes or fails, notify the user's phone:
  python3 python/ntfy-phone.py call --topic "$NTFY_TOPIC" \
    --name "<agent name>" --about "<one line>" --priority high \
    --wait-ack 120 "<one or two sentences>"
Do not notify for routine file edits. Never include credentials or customer data.
```

## Raw HTTP instead of the script

```bash
curl -X POST "https://ntfy.sh/$NTFY_TOPIC" \
  -H 'Content-Type: application/json' \
  --data-binary '{"v":2,"type":"call","title":"Coding agent","name":"Coding agent",
  "message":"The migration finished without errors.","source":"coding-agent",
  "priority":4,"id":"migration-1"}'
```
