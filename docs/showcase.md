# Showcase app: README pictures with real Creative Commons shows

The README's pictures used to be rendered from invented shows. To show what the app does with real podcasts, real hosts and
real content, a second app is installed beside the debug one, subscribed only to shows whose feeds carry a Creative
Commons Attribution-ShareAlike licence (no NonCommercial or NoDerivatives terms).

## The app
- Build type `showcase` (`app/build.gradle.kts`): the debug app under the package id `app.semapod.showcase`, labelled
  "SemaPod Showcase", with its own data and settings, and the debug build's adb receivers.
- Build and install: `./gradlew :app:assembleShowcase`, then
  `adb install app/build/outputs/apk/showcase/app-showcase.apk`.
- Subscribe from adb:
  `adb shell am broadcast --include-stopped-packages -n app.semapod.showcase/app.semapod.debug.DebugLibraryReceiver --es subscribe <feed URL>`

## The shows
Licences as each feed states them (`<copyright>` or `<creativeCommons:license>`), checked on 2026-12-17.

| Show | Language | Publisher | Licence | Feed |
|---|---|---|---|---|
| Forschergeist | de | Metaebene Personal Media (Tim Pritlove) | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) | https://forschergeist.de/feed/mp3 |
| Software Freedom Podcast | en | Free Software Foundation Europe | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) | https://fsfe.org/news/podcast.en.rss |
| Pentaradio | de | C3D2 (Chaos Computer Club Dresden) | [CC BY-SA 2.0 DE](https://creativecommons.org/licenses/by-sa/2.0/de/) | https://www.c3d2.de/pentaradio.xml |
| Hacker Public Radio | en | Hacker Public Radio and its hosts | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) | https://hackerpublicradio.org/hpr_mp3_rss.php |
| Free as in Freedom | en | Bradley M. Kuhn, Karen M. Sandler | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) (show notes; the feed tag says 3.0 US) | https://faif.us/feeds/cast-mp3/ |

Left out because their feeds say NonCommercial or NoDerivatives: Logbuch:Netzpolitik, CRE, UKW (NC), Freak Show,
Raumzeit (NC-ND). Chaosradio ("All Rights Reversed"), Late Night Linux, Linux Matters and Podcasting 2.0 state no
Creative Commons licence.

## Using the pictures
- A picture showing a show's artwork, titles, descriptions, transcript or summaries contains that show's material. It
  is published under CC BY-SA 4.0 (the 2.0 and 3.0 licences allow later versions for adaptations) and credits the
  show, its publisher and the licence beside the picture.
- Pictures of people come from Wikimedia Commons through Wikidata, each under its own licence: credit the photographer
  and licence as Commons names them, or leave people pages with photos out.
- Logos are the publishers' marks; they appear as each show's cover art, as in any podcast app.

## In the README (S5-76)
`docs/images/*.png` are pictures from this app (2026-12-17), the status and gesture bars cut off, scaled to 822 px wide.
They show Forschergeist and Hacker Public Radio, and Tim Pritlove's people page with Wikipedia's text and a Commons
photo by Manfred Werner (Tsui), CC BY-SA 3.0. The README credits them below its last picture table and states the
pictures' licence, CC BY-SA 4.0.
