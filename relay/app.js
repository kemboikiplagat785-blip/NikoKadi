'use strict';
// Niko Kadi online relay. The same room protocol as the phone app's Wi-Fi server (KadiServer.java):
//   POST /sync  {room, key, presence, leave?, wait?}  ->  {peers:[{peer, sameTab, presence}], ver}
// With "wait" (the room version the caller already has) the answer is held for up to 2.5 s
// until something in the room changes, so a move reaches everyone at once.
//   GET /health -> {ok:true, rooms, peers}
// Rooms live in memory only: nothing is stored, and a room ends when everyone has gone.
// No dependencies. Runs under Passenger ("Setup Node.js App") or plain `node app.js`.
const http = require('http');
const crypto = require('crypto');

const PEER_TIMEOUT_MS = 6000;
const WAIT_MS = 2500;
const MAX_ROOMS = 500, MAX_PEERS = 12, MAX_BODY = 16000, MAX_WAITERS = 2000;

const rooms = new Map(); // code -> {peers: Map(id -> {seen, presence, last}), ver, waiters: Set}
let waiting = 0;

function sweep(now) {
  for (const [code, r] of rooms) {
    let gone = false;
    for (const [id, p] of r.peers) if (now - p.seen > PEER_TIMEOUT_MS) { r.peers.delete(id); gone = true; }
    if (gone) bump(r);
    if (!r.peers.size && !r.waiters.size) rooms.delete(code);
  }
}

function bump(r) {
  r.ver++;
  for (const w of r.waiters) w();
  r.waiters.clear();
}

function answer(r, me) {
  const peers = [];
  for (const [id, p] of r.peers) peers.push({ peer: id, sameTab: id === me, presence: p.presence });
  return JSON.stringify({ peers, ver: r.ver });
}

function sync(msg, done) {
  const { room, key } = msg || {};
  const presence = msg && 'presence' in msg ? msg.presence : {};
  if (typeof room !== 'string' || !/^[A-Z]{4}$/.test(room) || typeof key !== 'string' || key.length < 8
      || key.length > 100 || !presence || typeof presence !== 'object' || Array.isArray(presence)) {
    return done(400, '{}');
  }
  // players only ever see this hash, so nobody can move for somebody else
  const me = crypto.createHash('sha256').update(key).digest('hex').slice(0, 12);
  const now = Date.now();
  sweep(now);

  let r = rooms.get(room);
  if (msg.leave) {
    if (r && r.peers.delete(me)) bump(r);
    return done(200, '{"peers":[]}');
  }
  if ((!r && rooms.size >= MAX_ROOMS) || (r && !r.peers.has(me) && r.peers.size >= MAX_PEERS)) {
    return done(429, '{}');
  }
  if (!r) rooms.set(room, r = { peers: new Map(), ver: 0, waiters: new Set() });
  let mine = r.peers.get(me);
  if (!mine) r.peers.set(me, mine = { seen: now, presence, last: '' });
  mine.seen = now;
  mine.presence = presence;
  const text = JSON.stringify(presence);
  if (text !== mine.last) { mine.last = text; bump(r); }

  if (typeof msg.wait === 'number' && msg.wait === r.ver && waiting < MAX_WAITERS) {
    waiting++;
    let finished = false;
    const finish = () => {
      if (finished) return;
      finished = true;
      waiting--;
      clearTimeout(timer);
      r.waiters.delete(finish);
      done(200, answer(r, me));
    };
    const timer = setTimeout(finish, WAIT_MS);
    r.waiters.add(finish);
    return;
  }
  done(200, answer(r, me));
}

const server = http.createServer((req, res) => {
  const send = (code, body) => {
    if (res.writableEnded) return;
    res.writeHead(code, {
      'Content-Type': 'application/json',
      'Cache-Control': 'no-store',
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type',
      'Access-Control-Max-Age': '86400',
    });
    res.end(body);
  };
  // Passenger may pass the app's base path (/kadi) along; the routes work with or without it
  const path = (req.url || '/').split('?')[0].replace(/^\/kadi(?=\/|$)/, '') || '/';
  if (req.method === 'OPTIONS') return send(204, '');
  if (req.method === 'GET' && (path === '/health' || path === '/')) {
    let peers = 0;
    for (const r of rooms.values()) peers += r.peers.size;
    return send(200, JSON.stringify({ ok: true, app: 'nikokadi-relay', rooms: rooms.size, peers, pid: process.pid }));
  }
  if (req.method !== 'POST' || path !== '/sync') return send(404, '{}');
  let size = 0;
  const parts = [];
  req.on('data', c => {
    size += c.length;
    if (size > MAX_BODY) { send(413, '{}'); req.destroy(); } else parts.push(c);
  });
  req.on('end', () => {
    if (size > MAX_BODY) return;
    let msg;
    try { msg = JSON.parse(Buffer.concat(parts).toString('utf8')); } catch { return send(400, '{}'); }
    sync(msg, send);
  });
  req.on('error', () => {});
});
server.keepAliveTimeout = 65000;
server.headersTimeout = 66000;
server.listen(process.env.PORT || 8787, () => console.log('Niko Kadi relay on', server.address()));
