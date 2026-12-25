# Niko Kadi online relay

Carries online rooms for the app. It is the same room protocol as the phone's own Wi-Fi server
(`KadiServer.java`): `POST /sync` with a room code, a player key and that player's state. With
`"wait"`, the answer is held until something in the room changes (up to 2.5 s), so moves arrive at once.
Rooms live in memory only. No dependencies.

The app uses it together with the public MQTT broker (Europe) that older versions use, and takes
whichever is faster, so a player on an old version still meets players on a new one, and rooms keep
working if the relay is down.

## Where it runs

- `https://bsat.co.ke/kadi/` (health check: `https://bsat.co.ke/kadi/health`)
- HostAfrica, DirectAdmin > Extra Features > Setup Node.js App, app `bsat.co.ke/kadi`
- Files: `/home/bsatcoke/kadi-relay/app.js` and `package.json`; Node 20, production mode
- It must run as **one** process (rooms are in memory). `/health` shows the process id: it should
  stay the same across calls.

## Updating it

1. Put the new `app.js` in `/home/bsatcoke/kadi-relay/` (File Manager, or the Terminal).
2. Restart: `touch /home/bsatcoke/kadi-relay/tmp/restart.txt`, or Restart in Setup Node.js App.
3. Check `https://bsat.co.ke/kadi/health` answers `{"ok":true,...}`.

Run locally: `PORT=8787 node app.js`. To point a test copy of the game at it, set
`localStorage['kadi-relay'] = 'http://127.0.0.1:8787/'` in that page.
