# Less Often — Fixed wait, managed apps and simpler usage

**Status:** Candidate, December 27, 2026. Not yet accepted. See [validation evidence](docs/validation.md).

**Planned release:** 0.3.1.

**Baseline:** 0.3.0, described in [launcher-v0.3-spec.md](launcher-v0.3-spec.md). Pausing, the shared 5-minute session, the session timer, grayscale and display recovery are unchanged unless stated here.

## Countdown

- Every wait is 1 minute. It no longer grows.
- A classic landscape painting fills the screen, with the timer and quote over a soft dark fade. The painting changes each time.
- Tapping the session card opens this screen without starting the wait; a button starts or resumes it. Opening a Restricted app, or unrestricting one, starts the wait at once.
- The line under the timer asks "Do you really want to do this?"
- It is in color when opened from Less Often, and gray over a Restricted app.

## Managing apps

- Manage apps lists every installed app except the six fixed Home apps, marked Restricted or Secondary. It opens from the Secondary drawer and from setup.
- Restricting an app is immediate.
- Unrestricting an app needs its own 1-minute countdown, then a tap to confirm. A session does not skip it, and time waited for a session or another app does not count toward it.
- Choices are saved on the phone and survive updates. Newly installed apps are Restricted.

## Home

- Secondary is a card in the same style as the other Home apps.
- The session card is the only way into Restricted apps. It sits at the bottom, below Secondary, and opens the countdown screen, or the Restricted drawer during a session.

## Usage

- Home shows today's Restricted sessions and Restricted time. Tapping them shows the last seven days.
- Restricted time counts only while a Restricted app is on screen during a session.
- Screen time, unlocks, notification counts and comparisons are removed, along with Usage Access and Notification Access.

## Upgrade

- Session counts carry over. Restricted time starts from zero. Older usage records are deleted.

## Acceptance

- Unit tests cover the fixed wait, saved choices, separate waits, corrupt data, failed saves, Restricted time and the upgrade.
- Device tests cover restricting and unrestricting, the Home cards, readability over every painting, Restricted time against a timed session, large text and updating from 0.3.0.
