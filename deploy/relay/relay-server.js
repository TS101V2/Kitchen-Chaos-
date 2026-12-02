/**
 * Kitchen Chaos — Minimal Blind Packet Relay (Node.js)
 * Runs ZERO game simulation; forwards framed JSON envelopes between the
 * authoritative Android host phone and remote guests when CGNAT blocks P2P/UPnP.
 *
 * Usage:
 *   npm install ws
 *   PORT=8787 node relay-server.js
 * Then set RELAY_SERVER_URL=wss://your-domain-or-ip:8787 in AI Studio Secrets / .env
 */
const http = require("http");
const { WebSocketServer } = require("ws");

const port = Number(process.env.PORT || 8787);
const server = http.createServer((req, res) => {
  res.writeHead(200, { "Content-Type": "text/plain" });
  res.end("Kitchen Chaos Packet Relay OK\n");
});

const wss = new WebSocketServer({ server });
// roomCode -> { host: { uid, ws }, guests: Map<uid, ws> }
const rooms = new Map();

function getOrCreateRoom(code) {
  let r = rooms.get(code);
  if (!r) {
    r = { host: null, guests: new Map() };
    rooms.set(code, r);
  }
  return r;
}

wss.on("connection", (ws, req) => {
  const url = new URL(req.url, `http://${req.headers.host || "localhost"}`);
  const roomCode = (url.searchParams.get("room") || "").toUpperCase();
  const uid = url.searchParams.get("uid") || "";
  const role = url.searchParams.get("role") || "guest";
  if (!roomCode || !uid) {
    ws.close(1008, "Missing room or uid");
    return;
  }

  const room = getOrCreateRoom(roomCode);
  let peerHello = "";

  ws.on("message", (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString());
    } catch {
      return;
    }

    if (msg.op === "register") {
      peerHello = msg.hello || "";
      if (role === "host") {
        room.host = { uid, ws };
        for (const [gUid] of room.guests.entries()) {
          if (ws.readyState === 1) {
            ws.send(JSON.stringify({ op: "peer_join", uid: gUid }));
          }
        }
      } else {
        room.guests.set(uid, ws);
        if (room.host && room.host.ws.readyState === 1) {
          room.host.ws.send(
            JSON.stringify({ op: "peer_join", uid, hello: peerHello })
          );
        }
      }
      return;
    }

    if (msg.op === "ping") {
      if (ws.readyState === 1) {
        ws.send(JSON.stringify({ op: "pong", ts: msg.ts || Date.now() }));
      }
      return;
    }

    if (msg.op === "fwd") {
      const packet = JSON.stringify({
        op: "fwd",
        from: uid,
        ch: msg.ch || "u",
        p: msg.p || "",
      });
      if (role === "host") {
        if (msg.to) {
          const target = room.guests.get(msg.to);
          if (target && target.readyState === 1) target.send(packet);
        } else {
          for (const [gUid, gWs] of room.guests.entries()) {
            if (gUid === msg.from) continue;
            if (gWs.readyState === 1) gWs.send(packet);
          }
        }
      } else if (room.host && room.host.ws.readyState === 1) {
        room.host.ws.send(packet);
      }
    }
  });

  ws.on("close", () => {
    if (role === "host" && room.host && room.host.uid === uid) {
      for (const [, gWs] of room.guests.entries()) {
        if (gWs.readyState === 1) {
          gWs.send(
            JSON.stringify({
              op: "peer_leave",
              uid,
              reason: "Host left the relay",
            })
          );
        }
      }
      rooms.delete(roomCode);
    } else if (room.guests.get(uid) === ws) {
      room.guests.delete(uid);
      if (room.host && room.host.ws.readyState === 1) {
        room.host.ws.send(
          JSON.stringify({
            op: "peer_leave",
            uid,
            reason: "Guest disconnected",
          })
        );
      }
      if (!room.host && room.guests.size === 0) {
        rooms.delete(roomCode);
      }
    }
  });
});

server.listen(port, () => {
  console.log(`Kitchen Chaos Blind Packet Relay listening on :${port}`);
});
