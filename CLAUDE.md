# Working on the private Titan Noir build

Read `README.md` first: what this is, what differs from upstream, how to build, install and remove it.

- **Rig:** XGIMI Titan Noir Max, iris f/4, laser step 3 (ceiling 300 of 1000), madVR Envy sending SDR gamma 2.4
  through a DeltaZero 3D LUT, native DBLE off. Conversations are German; code, documents and commits are English.
- **The calibrated picture comes first.** "Off" must stay neutral: laser at the ceiling, identity LUT, DBLE off.
  Nothing may move in that state.
- **The projector gets its own settings back.** Every write of native DBLE or HDR tone mapping goes through
  `ProjectorOriginals`. Removal is offered only after every part has been read back.
- **The repository is private** until the owner says otherwise. The signing key stays outside it, in
  `../xgimi-dynamic-engine-tnm-schluessel`. Never print or commit it. Without it, installed copies cannot be updated.
- **Checks after a change** (with `SDK_BT` and `SDK_JAR` set, see README): `./build.sh --tests-only`,
  `simulator/run.sh check`, and `simulator/run.sh page` when the page or its endpoints changed. The page check needs
  Chrome, which does not start inside the Claude Code sandbox.
- **The simulator is not the projector.** A claim about the picture needs a measurement at the screen.
- The page is plain HTML, CSS and JavaScript in `web/ui`, dark only, in the Calibration-Solutions design. English
  stands in the source, German in `web/ui/language.js`; a missing translation fails the page check. Every number it
  shows comes from the app or is labelled as estimated.
- `README.md` is English, `README.de.md` its German twin: change both. When the page changes visibly, run
  `simulator/run.sh pictures` and commit `docs/images`.
- `WebControlServer.java` has CRLF line endings. Keep them.
