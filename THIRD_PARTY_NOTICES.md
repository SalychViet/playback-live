# Third-party components / Сторонние компоненты

Playback Live is licensed under the GNU General Public License v3.0 or later (see `LICENSE`).
It includes or links the following third-party components. All of them are compatible with GPL-3.0-or-later.

Playback Live распространяется по лицензии GNU GPL v3.0 или более поздней (см. `LICENSE`).
В приложение входят следующие сторонние компоненты; все они совместимы с GPL-3.0-or-later.

| Component | License | Source | Where in this repo |
|---|---|---|---|
| Ableton Link | GPL-2.0-or-later | https://github.com/Ableton/link | `third_party/link` (license: `third_party/link/LICENSE.md`, `GNU-GPL-v2.0.md`) |
| Asio (standalone), used by Link | Boost Software License 1.0 | https://github.com/chriskohlhoff/asio | `third_party/link/modules/asio-standalone` (license: `asio/LICENSE_1_0.txt`) |
| Signalsmith Stretch | MIT | https://github.com/Signalsmith-Audio/signalsmith-stretch | `third_party/signalsmith` (license: `LICENSE-stretch.txt`) |
| Signalsmith Linear | MIT | https://github.com/Signalsmith-Audio/linear | `third_party/signalsmith` (license: `LICENSE-linear.txt`) |
| AndroidX (core-ktx, activity-compose, lifecycle) | Apache-2.0 | https://developer.android.com/jetpack/androidx | Gradle dependencies |
| Jetpack Compose (ui, foundation, material3), BOM 2024.09.00 | Apache-2.0 | https://developer.android.com/jetpack/compose | Gradle dependencies |
| Kotlin standard library 2.0.20 | Apache-2.0 | https://kotlinlang.org | Gradle dependency |

## Notes / Примечания

- **Ableton Link**: "Ableton Link" and the Link logo are trademarks of Ableton AG. Playback Live is not affiliated
  with or endorsed by Ableton. Link is used here under the GPL-2.0-or-later option of its dual license.
  «Ableton Link» и логотип Link — товарные знаки Ableton AG. Playback Live не связан с Ableton и не одобрен ею.
- **Apache-2.0 components**: Apache-2.0 is compatible with GPLv3 (but not with GPLv2-only), which is one reason
  Playback Live is licensed under GPLv3 or later. Full text: https://www.apache.org/licenses/LICENSE-2.0
- **Traktor** is a trademark of Native Instruments; it is mentioned only as a tested sound card.
