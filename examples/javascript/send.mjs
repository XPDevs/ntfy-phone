#!/usr/bin/env node
// Send a notification from Node.js 18+ (global fetch). No packages.
//
//   NTFY_TOPIC=12345678901234567890 node send.mjs
//   NTFY_TOPIC=... node send.mjs --wait-ack 60
//
// Exit codes: 0 sent (and acknowledged when asked), 1 send failed,
// 6 nothing acknowledged within the timeout.

const topic = process.env.NTFY_TOPIC;
if (!topic) {
  console.error("Set NTFY_TOPIC to the line number shown in the app.");
  process.exit(2);
}
const server = (process.env.NTFY_SERVER || "https://ntfy.sh").replace(/\/$/, "");
const waitIndex = process.argv.indexOf("--wait-ack");
const waitSeconds = waitIndex > -1 ? Number(process.argv[waitIndex + 1] || 60) : 0;
const eventId = `node-${Date.now()}`;

const envelope = {
  v: 2,
  type: "alert",                       // call, alert, urgent or silent
  title: "Build finished",
  message: "Two tests are still failing; I am looking at them.",
  source: "node-script",
  priority: 4,
  tags: ["ci"],
  timestamp: Date.now(),
  id: eventId,
};

const response = await fetch(`${server}/${encodeURIComponent(topic)}`, {
  method: "POST",
  headers: { "Content-Type": "application/json; charset=utf-8" },
  body: JSON.stringify(envelope),
});
if (!response.ok) {
  console.error(`publish failed: HTTP ${response.status}`);
  process.exit(1);
}
console.log(`sent ${eventId}`);

if (waitSeconds > 0) {
  const deadline = Date.now() + waitSeconds * 1000;
  let since = "10m";
  while (Date.now() < deadline) {
    const poll = await fetch(
      `${server}/${encodeURIComponent(topic)}/json?poll=1&since=${encodeURIComponent(since)}`,
      { headers: { Accept: "application/x-ndjson" } },
    );
    if (poll.ok) {
      for (const line of (await poll.text()).split("\n")) {
        if (!line.trim()) continue;
        let item;
        try {
          item = JSON.parse(line);
        } catch {
          continue;
        }
        if (item.event !== "message") continue;
        since = item.id || since;
        let body = item.message || "";
        // If you use a call key, decrypt body here before parsing.
        let parsed;
        try {
          parsed = JSON.parse(body);
        } catch {
          continue;
        }
        if (
          ["ack", "declined", "hangup"].includes(parsed.type) &&
          (parsed.id === eventId || parsed.session === eventId)
        ) {
          console.log(`${parsed.type.toUpperCase()} event=${parsed.id || eventId} after ${Math.round((waitSeconds * 1000 - (deadline - Date.now())) / 1000)}s`);
          process.exit(0);
        }
      }
    }
    await new Promise((resolve) => setTimeout(resolve, 2000));
  }
  console.error(`ACK_TIMEOUT event=${eventId}`);
  process.exit(6);
}
