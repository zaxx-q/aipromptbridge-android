# README screenshot mockup

`mock.html` is a hand-built HTML mockup of the "Signal Glass" screens. It is **not** the app and it is not generated from
the Compose code: colours, radii and spacing were copied from `designsystem/*.kt` and the layouts approximate the
Compose and XML screens. It exists so the README has pictures of the new design before the app has been built and run
on a device. The text in it is illustrative.

Open `mock.html` in a browser to see every screen on one board. To regenerate the README images:

```bash
npm install -g playwright            # once; needs a Chromium (npx playwright install chromium)
NODE_PATH=$(npm root -g) node docs/mockup/render.js /tmp/aipb-shots      # raw 2x phone renders, transparent corners
python3 docs/mockup/pack.py /tmp/aipb-shots docs/images                  # lossless PNGs + overview / light-theme strips
```

Keep the mockup in step with the app: when a token in `Color.kt`, `Shape.kt` or `Type.kt` changes, change the matching
CSS variable in `mock.html`. Once real device screenshots exist, replace the images in `docs/images/` and delete this
folder.
