# Icons

TrasportaMi's icons are drawn in code: the façade of the Duomo di Milano, with the Madonnina on
its spire.

- **Launcher icon**: the white façade on pale teal, on a rounded base, with a teal ticket at its
  foot fading into it upwards and the contactless symbol on the ticket. The themed (monochrome) icon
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

Possible alternatives, on a teal background (`launcher_background` #2F6770) with a marble-white
façade (#F5F0E8):

- `alternatives/ic_launcher_foreground_w1.xml`: an orange ticket.
- `alternatives/ic_launcher_foreground_g2.xml`: an antique gold ticket.

To use one, copy it over `ic_launcher_foreground.xml` and set the background, or change
`LAUNCHERS.main` in `gen.js`.
