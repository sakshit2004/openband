# Credits and other licences

## How the band talks

WHOOP publishes no description of the band's Bluetooth messages. OpenBand relies on facts other people worked out:

- [OpenHoop](https://github.com/DarioDML/OpenHoop): layout of the band's events, the list of commands and the buzz command.
  Its packages are under Apache-2.0, and it credits the MIT project wearable5.0.
- [OpenStrap/protocol](https://github.com/OpenStrap/protocol): event codes and the buzz command. AGPL-3.0.
- [noop](https://github.com/ryanbr/noop): documentation of the packet format, the greeting and how pairing behaves.
  PolyForm Noncommercial 1.0.0.

Only facts were taken from these projects, not their code.

Heart rate itself uses the public Bluetooth Heart Rate Service.

## Data the sleep formulas were tested on

The limits in `metrics/` for finding sleep and time awake were fitted and checked on this set. It is not included here.

- Walch, O. (2019). *Motion and heart rate from a wrist-worn wearable and labeled sleep from polysomnography* (version
  1.0.0). PhysioNet. <https://doi.org/10.13026/hmhs-py35>. Open Data Commons Attribution License v1.0.
- Walch, O., Huang, Y., Forger, D., Goldstein, C. (2019). *Sleep*. <https://doi.org/10.1093/sleep/zsz180>

Published formulas are named beside the code that uses them.

## Included in this repository

- Archivo font, in `ui/src/main/res/font`, and Figtree and Gabarito fonts, inside `ui/src/main/assets/dashboard.html`: SIL
  Open Font License 1.1, in [ui/licenses](ui/licenses).
- Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper`): Apache License 2.0.

## Libraries

AndroidX, Jetpack Compose, Health Connect, Kotlin and its coroutines and serialization libraries: Apache License 2.0. Used
only for tests: Robolectric (MIT) and JUnit 4 (Eclipse Public License 1.0).
