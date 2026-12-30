# Settings, PIN and language

Four settings with a small picture each take effect at once. One button puts the recommended values back, a PIN locks the page, and flags switch between German and English.

## Sub-features

- `controls` deepest black, laser off on black, subtitles, status line.
- `recommended` puts the four back and rests when they are.
- `pin` turns the lock on and off, 4 to 8 digits.
- `language` German or English, remembered on each device.
- `layout` fits from 320 to 1440 px, in both languages.

## How to get to it (user POV)

- Choose **Settings** in the header, on a phone at the bottom.
- Open the page with `/#settings`.
- The flags are in the header of every view.

## Driving it with verify.sh

Preconditions: none beyond the baseline.

- **Change everything, put it back, set a PIN.** `V page settings`. `the values arrive`, `recommended puts them back`, `wrong PIN`, `right PIN`. The check reads the values back from the service.
- **Both languages on every view.** `V page language-de language-en dictionary messages`. No text of the other language is left, and every message the service can send has a German version.
- **Every width.** `V page width320de width390de width768de width900de width1440de` and the same with `en`. Nothing overflows, no button wraps.
- **Keys.** `V page keyboard`: `an arrow key chooses`, `Tab leaves the choice`.

## Gotchas

- Numbers follow the language: `16%` in English, `16 %` in German.
- What the user has to find belongs on the first screen. Look at `settings-1-fresh.png` in the size of a window, not as the whole page.
