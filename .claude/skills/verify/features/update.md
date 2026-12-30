# Update over the page

The user picks the file of a newer version on their phone or computer. The page names both versions, asks, puts the projector back, installs, and follows into the new version. Settings and calibration stay.

## Sub-features

- `find` the button is at the top of the settings.
- `refuse` a file that is not this app, is older, or has another key is refused with the reason.
- `ask` nothing is installed before the user confirms.
- `installs` the projector lets the app do it.
- `asks` the projector shows a question, the page says what to choose.
- `saves` the projector offers neither: the file goes to Download and the page explains the file manager. **The owner's projector does this.**
- `follow` every open page loads the new one.

## How to get to it (user POV)

- Choose **Settings**, then **Install an update** at the top.

## Driving it with verify.sh

Preconditions: for the TV, `V tv start`.

- **Find it.** `V page update`: `the update button is on the first screen`, on the computer and the phone. Pictures `update-1-version.png` and `update-1-version-390.png`.
- **Every answer of the projector.** The same check plays `refuses`, `asks`, `saves`, `done` and `installs`, also with a PIN.
- **The projector is put back before Android gets the file.** `V check J`.
- **The real app, a real file, a real Android.** `V tv drive`. It picks the file on the page, finds it in Download, installs it from there, and the page says `Version 9.9.9 is running`. Then it dims with the same settings.
- **The files you hand out.** `V tv drive` builds with a test key. For the real files, install the old one on the TV by hand, send the new one over the page, and compare both certificates with `apksigner verify --print-certs`.

## Gotchas

- `V tv drive` copies the file from Download and installs it with `pm`. That stands in for the projector's file manager, which no emulator has.
- The owner's projector has no page for the permission to install apps, so the file always goes to Download. The virtual TV has one. There the same happens only while the app may not open windows, so install it without `pm install -g`.
- Android takes only a higher `versionCode`. `build.sh` works it out from the version and refuses a wrong one.
- After **Done** the page loads again. A check that asks it at that moment gets nothing: use `h.until`.
- A tab opened before an update shows the old page until it is loaded again.
