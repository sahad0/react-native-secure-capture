# Example app

One screen that goes through the whole flow: capture, quality check, encrypted save (optionally biometric), unlock, view, delete.

From the repo root:

```sh
yarn
yarn example start     # Metro
yarn example android   # or: yarn example ios
```

On the Android emulator, the back camera shows a virtual room, which is fine for trying the flow. To test the biometric lock, set a screen PIN, enroll a fingerprint in Settings, and use the emulator's extended controls (or `adb -e emu finger touch 1`) to touch the sensor.

On iOS, capture needs a real device. VisionKit does not run on the simulator.
