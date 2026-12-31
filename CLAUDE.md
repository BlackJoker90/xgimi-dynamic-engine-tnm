# Working on the Titan Noir build

Read `README.md` first: what this is, what differs from upstream, how to build, install and remove it.

- **Rig:** XGIMI Titan Noir Max, iris f/4, laser step 3 (ceiling 300 of 1000), madVR Envy sending SDR gamma 2.4
  through a DeltaZero 3D LUT, native DBLE off. Conversations are German; code, documents and commits are English.
- **The calibrated picture comes first.** "Off" must stay neutral: laser at the ceiling, identity LUT, DBLE off.
  Nothing may move in that state.
- **The projector gets its own settings back.** Every write of native DBLE or HDR tone mapping goes through
  `ProjectorOriginals`. Removal is offered only after every part has been read back.
- **The repository is public** since 30 December 2026: no keys, addresses or personal data in files, commits or
  releases. The signing key stays outside it, in
  `../xgimi-dynamic-engine-tnm-schluessel`. Never print or commit it. Without it, installed copies cannot be updated.
- **Checks after a change:** the `verify` skill, `.claude/skills/verify/SKILL.md`. `verify.sh all` runs the unit tests,
  the simulated projector and the page at once; `verify.sh tv drive` runs the real app on a virtual TV. Chrome and the TV
  do not start inside the Claude Code sandbox. When a feature changes, its file in `features/` changes with it.
- **After a change to the light** (`LightControl`, `LightWriter`, `LaserCalibration`, `LaserCurrents`, `VssLumaCapture`):
  `simulator/run.sh films`, with `SDK_BT` and `SDK_JAR` as in `verify.sh`, prints black, jumps and flutter next to the
  published values in 20 s. Report what moved, as calculated. If the change stays, update the table in
  `docs/measurements.md` and its twin.
- **A push** runs `verify.sh all` on the commits that go out (`hooks/pre-push`) and is refused if anything fails. Push
  outside the sandbox. Never use `--no-verify` without the owner's word.
- **The simulator is not the projector.** A claim about the picture needs a measurement at the screen. Every line under
  "What is better" in the README names what it is compared with and how it is known: measured, calculated, estimated or
  seen. Readings go into `docs/measurements.md` and its German twin first.
- The page is plain HTML, CSS and JavaScript in `web/ui`, dark only, in the Calibration-Solutions design. English
  stands in the source, German in `web/ui/language.js`; a missing translation fails the page check. Every number it
  shows comes from the app or is labelled as estimated.
- `README.md` is English, `README.de.md` its German twin: change both. When the page changes visibly, run
  `simulator/run.sh pictures` and commit `docs/images`.
- `WebControlServer.java` has CRLF line endings. Keep them.
