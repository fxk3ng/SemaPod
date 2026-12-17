# ADR-026: SemaPod is free and open source

- Status: accepted (Felix, 2026-12-13)
- Date: 2026-12-13

## Context
Until now the plan was a free player with a paid tier ("Sema", Play Billing, three free analyses a month) and proprietary source files. Felix decided on 2026-12-13 to give the app away, to publish the source on GitHub, and to ask users for voluntary support in the app and on GitHub.

## Decisions
1. **No paid tier.** Every feature is there for everyone. The `billing` module, the gates and the Sema page in Settings are removed; S4-09 is dropped. A gate that is always open would only be dead code.
2. **Support is voluntary and unlocks nothing.** A card at the end of the settings and a line under About open the support page in the browser. No dialog, no reminder, no counter. The address is in `gradle.properties` (`semapod.supportUrl`); while it is empty, neither is shown.
3. **Licence: Apache-2.0** for SemaPod's own code.
4. **GitHub starts with one new commit** of the cleaned project. The old repository keeps the history; it has a private address in every commit and names podcasts from a private library.
5. **The Today tab ("Listening Brain") is optional and off.** It came from the plan (F9), not from a wish of Felix's. While it is off, nothing is written down about listening.

## Licence options
| Option | For | Against |
|---|---|---|
| **Apache-2.0** | fits every library in the app, patent grant, well known | others may use the code in closed apps |
| MPL-2.0 | changes to our files stay open | more rules for contributors, little known effect |
| GPL-3.0 | every distributed version stays open | ML Kit, Play services and Play Core are proprietary; needs an added exception, and every contributor has to agree to it |

## Consequences
- The header of every source file changes from "proprietary" to Apache-2.0 (S5-40).
- The licence covers our code only. LAME stays LGPL, the models and libraries keep theirs (`docs/THIRD_PARTY.md`), and Google's libraries stay proprietary. An app store that accepts only free software will not take the app as it is.
- Stores may have rules of their own about links to support pages. To be read before a listing on Google Play.
- CLAUDE.md rule 1 (on-device only) doesn't change. Opening the support page is the browser's request, made by the user's tap.
