---
name: verify
description: Drives XGIMI Dynamic Engine (the Titan Noir build) the way its user does and keeps the proof - the web page in Chrome, the service against a simulated projector, and the real app on a virtual Android 14 TV. Use after any change to src, web, res, test, simulator or the manifest, before a version is handed out, when asked whether something works or can be found on the page, and to reproduce what the owner reports.
---

# Verify XGIMI Dynamic Engine

The app runs on the projector and dims its laser with the picture. Its user touches three things: the web page on port
8787, the app's start screen on the projector, and the light on the wall. This skill drives the first two. The light is
only simulated: a claim about the picture needs a measurement or the owner's eyes.

Everything goes through one script, `.claude/skills/verify/verify.sh`. Called alone it lists its commands. Below, `V`
stands for it.

## Launch

Every run compiles the current tree in a copy of its own, starts what it needs on free ports, and removes the copy when
it ends. There is no server to start first and none to reuse.

| Surface | Command | Ready when |
|---|---|---|
| Page and simulated projector | `V page <name…>`, `V check <A…J>`, `V all` | they wait for it themselves |
| The page, to look around | `V serve`, in the background | `curl -s` on the printed page address with `/api/auth` answers with the version |
| Virtual TV | `V tv start` | it prints `ready after … s`, about 20 s |

What is missing is fetched by `V setup` (Android build tools, 0.5 GB) and `V setup tv` (the virtual TV, 10 GB, only for
`tv`). Both go to `~/Library/Caches/xgimi-dynamic-engine-verify`. Ask the owner before the 10 GB. `SDK_BT`, `SDK_JAR`
and `SDK_TV` point to parts that are already elsewhere.

Chrome and the virtual TV do not start inside the sandbox of Claude Code: run `page`, `all`, `try`, `setup` and `tv`
outside it.

## Doctor

`V doctor` first, and again whenever a run fails in a way you do not understand. It names the tree, the branch, the
commit and the version it would test, and says what is missing. It changes nothing. `V tv doctor` does the same for the
TV and names the version installed there.

## Drive

1. Find the feature in [features/README.md](features/README.md) and run the commands of its file.
2. Before you commit or hand out a version, run `V all` (45 s). After a change to `src/` or the manifest, also
   `V tv start` and `V tv drive` (about a minute), then `V tv stop`.
3. For something no check covers yet, write one and run it with `V try <file.mjs>`:

```js
import { run, wait, finish } from './run.mjs';
await run('try', async h => {
  await h.rig('scene=cellar&dble=1');              // the picture and the state of the projector
  await h.post('/api/dynamics', { on: true });     // only to set the stage, never as the action to prove
  const g = await h.page('/#settings'), m = await h.phone('/#settings');
  await g.js(`document.getElementById('recommended').click()`);
  h.ok('what the user should see', await g.js(`document.getElementById('recommended').disabled`));
  await h.picture(g, '1-settings', false);         // false: only the first screen
});
await finish();
```

`h.rig` takes `scene` (`film`, `day`, `black`, `stars`, `cellar`, `white`, `title`, `dimNN`), `dble`, `ignoreDble`,
`hdr`, `mode`, `slider`, `blocked`, `dead`, `slow`, `kept`, `end` and `update` (`installs`, `refuses`, `asks`, `saves`,
then `done`). `h.tele()` and `h.settings()` read what the service says, `h.until(page, expression)` waits. Use the ids
in `web/ui/index.html`; they are stable. A check worth keeping goes into `simulator/page/states.mjs`.

## Evidence

Each run leaves `.verify/evidence/<time>-<what>/`: the command, the commit and the changed files in `about.txt`, the
output, the pictures. Git ignores the folder.

- Prove the user's path: click what the user clicks, then show what they see **and** what the projector got (`h.tele()`,
  a file in Download, the installed version). A 200 from an endpoint proves nothing about the page.
- **Being there is not being found.** For anything the user has to find, ask that it is on the first screen, on the
  computer and on the phone, and open the picture. An update button that worked in every check stood so far down that
  the owner could not find it.
- Open the pictures before you report. Name the evidence folder in the report.
- A new check has to fail once: run it against the state before the change.
- Say what was not driven. The list is in [features/README.md](features/README.md).

## Cleanup

Runs remove their own copies, simulators and Chrome windows, also when they fail or are interrupted. `V tv stop` ends the
TV that `V tv start` started. End `V serve` by ending its command. Nothing is ever ended by its name. The evidence stays;
delete old folders in `.verify/evidence` when nobody needs them.

## Helpers

| File | What it is |
|---|---|
| `verify.sh` | the only one to call |
| `tv/drive.mjs` | the journey on the virtual TV, called by `verify.sh tv drive` |
| `tv/patch.py`, `tv/HalProvider.java`, `tv/VSSCapture.java` | put the projector's services and pictures into a copy of the app; never part of a build that is handed out |
| `tv/config.ini` | the virtual TV itself |

The checks live in `simulator/`: `page/states.mjs` and `page/keyboard.mjs` for the page, `run/Desktop.java` for the
service. When features change, `/pstack:maintain-verification-skill` brings this skill back in line.
