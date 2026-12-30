# Stay on

Once switched on, the app keeps dimming when its start screen is left, and comes back by itself after an end, an update or a restart of the projector. After a crash that repeats it stays off and says so.

## Sub-features

- `start` opened by hand it stays open.
- `leave` it goes on after the start screen is left.
- `back` it comes back after an end, an update and a restart.
- `log` the page says when and why the app was gone.
- `crash` a crash switches dimming off instead of looping.

## How to get to it (user POV)

- Open the app once on the projector.
- The notice on **Control**, and **When the app was gone** in the **Settings**.

## Driving it with verify.sh

Preconditions: `V tv start`.

- **The real app.** `V tv drive`. `opened by hand it stays open` (the same process 3 s later), `it comes back and dims without being opened` after an install over it, `after a restart of the TV it dims without being opened`, `its log knows no crash`. Picture `tv-start-screen.png`.
- **What the page says.** `V page ended`.
- **After every kind of end.** `V check D`.

## Gotchas

- The virtual TV is plain Android 14. The projector closes apps in ways of its own, and one start crash happened only there. When the owner reports one, ask for the log on the page or the picture of the start screen.
- `V tv drive` starts from the version in `origin/main`. Name another tag or branch to start from what the owner has.
