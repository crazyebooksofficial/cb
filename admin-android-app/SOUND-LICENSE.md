# Sound licence

`app/src/main/res/raw/cash_register.wav` - the alert that plays once when a new
order or payment arrives.

- **Track:** "Cash Register Open" by **Universfield**, from **Pixabay**
  (original file: `universfield-cash-register-open-567194.mp3`).
- **Licence:** [Pixabay Content License](https://pixabay.com/service/license-summary/).
  Free for commercial and non-commercial use, no attribution required. Credited
  here because the author asks for it.
- **Changes:** trimmed to 1.62 s, 110 Hz high-pass, 2-5 kHz lift, compression and
  limiting, peak normalised to -0.5 dBFS.

The previous alert was a synthesised coin clatter written in-house; it carried no
third-party rights and has been removed.

The licence text also ships beside the code in `app/src/main/res/raw/` history; it lives here
rather than in `res/raw` because Android's resource compiler rejects a dot in a resource file name.
