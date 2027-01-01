# Contributing

Thanks for helping. For anything large, open an issue first so we can agree on the direction.

## Never include health data

- Don't put real recordings, WHOOP exports, databases, backups or screenshots of your own data in an issue, a pull
  request or a test. Logs can hold a band's address, so remove it.
- Tests use made-up data. Say so where it isn't obvious.
- Never commit keys or a signing keystore.

## Rules for the code

- `null` means "not measured". Never show or store an invented number.
- If a formula is fitted or guessed, say so beside it, with where it comes from.
- Feature modules depend on `core/model` only.
- A database change needs an upgrade step that keeps all data, and a test in `UpgradeTest`.
- The app can send the band only a greeting and a buzz. Don't add a way to send other commands, because some delete the
  band's stored data. Changes that get around the band's lock or alter its firmware won't be accepted.

## Where your code comes from

Only contribute what you wrote or may pass on under this project's licence. Don't copy code, tables, comments or test
packets from [noop](https://github.com/ryanbr/noop): its licence forbids commercial use, which doesn't fit this one. If a
fact about the band comes from another project, name the project in [CREDITS.md](CREDITS.md).

By contributing you agree that your work is published under the [licence of this repository](LICENSE).

## Before a pull request

Run `./gradlew testDebugUnitTest :core:model:test :metrics:test`. Say what you tested on a real phone and band, and what
you didn't.
