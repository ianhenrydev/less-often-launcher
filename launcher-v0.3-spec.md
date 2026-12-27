# Less Often — Timed wait and shared sessions

**Status:** Built December 27, 2026, then changed by [0.3.1](launcher-v0.3.1-spec.md): the wait no longer grows, and usage tracking is reduced. See [validation evidence](docs/validation.md).

**Planned release:** 0.3.0.

**Baseline:** Accepted 0.2.0, preserved in [launcher-v0.2-spec.md](launcher-v0.2-spec.md). Package policy, grayscale, display recovery, usage awareness and accepted bypass limits carry over unless changed here.

## Changes from 0.2

- A timed wait replaces typing a quote.
- One session opens every Restricted app, replacing separate ten-minute sessions per app.
- The time left is shown over Restricted apps, on Home and in the Restricted drawer.

## Wait

- The first wait of the day is 1 minute. Each session started adds 1 minute to the next, with no upper limit. It resets at local midnight. Abandoned waits do not count.
- The wait advances only while the countdown screen is showing. Home, Back, another app, the notification shade or locking the phone pauses it.
- Returning within 5 minutes resumes a paused or finished wait. After that, or after a reboot, it starts over.
- The countdown shows the time left, one attributed quote, the number of sessions started today when reliable, and Go Home. It keeps the screen awake.
- At zero, the user taps to start the session. It never starts by itself.

## Session

- 5 minutes of elapsed time, shared by all Restricted apps. Time spent elsewhere counts, and reopening never extends it.
- The next wait cannot begin until the session ends.
- The countdown can be opened from the Home card, a Restricted drawer entry, or by opening a locked app from a link, notification or Recents. It then opens the Restricted drawer, that entry, or the untouched screen beneath.
- When a session ends in a Restricted app, the countdown covers it. Ending in the background interrupts nothing.
- A small timer at the top of Restricted apps shows the time left. It takes no touches or focus, and is hidden elsewhere.

## Upgrade

- Per-app sessions from earlier versions are removed. Usage history and session counts are kept.

## Acceptance

- Unit tests cover wait growth and reset, pausing, lapsing, chaining, reboot, corrupt data, failed saves and the quote file.
- Device tests cover pausing, resuming, the timer and its touch-through, sharing a session across apps, destinations and real expiry.
