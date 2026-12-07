# Icons

TrasportaMi's icons are drawn in code: the façade of the Duomo di Milano, with the Madonnina on
its spire.

- **Launcher icon**: the marble-white façade on teal, on a rounded base, with a ticket at its foot
  fading into it upwards and the contactless symbol on the ticket. The themed (monochrome) icon
  has the symbol cut out of the façade instead.
- **Notification icon**: a sturdier façade with fewer, thicker pinnacles, so it holds up at 24dp.

`glyph.js` has the shapes, `gen.js` turns them into Android vector drawables:

```bash
node tools/icon/gen.js
```

It writes `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml` and `ic_notification.xml` in
`app/src/main/res/drawable`. Colours are in `app/src/main/res/values/colors.xml`, except the
ticket's, which is in `gen.js`. The 512px icon for F-Droid
(`fastlane/metadata/android/en-US/images/icon.png`) is rendered from the launcher icon.

## Alternatives

- `alternatives/ic_launcher_foreground_g2.xml`: the same icon with an antique gold ticket instead of
  the orange one. A possible alternative: to use it, set its colour in `LAUNCHERS.main` in `gen.js`
  (or copy the file over `ic_launcher_foreground.xml`).
