# Privacy

Less Often has no Internet permission, account, analytics, telemetry or remote quote API. Building it downloads developer dependencies; the installed launcher does not send usage data to a server.

| Permission/capability | Purpose and data |
| --- | --- |
| Accessibility service | Identifies foreground packages using window/package metadata and displays the countdown and session timer. The same metadata gives the daily time in Restricted apps. It does not traverse message text or app contents. |
| WRITE_SECURE_SETTINGS | Applies grayscale and restores the exact recorded color settings. Granted explicitly via ADB. |
| Boot completed | Reconciles persisted state after boot. |
| Launcher package visibility | Discovers launchable activities for the app catalog; no unrestricted package query permission is requested. |

Sessions, wait progress, your Restricted and Secondary choices, quote and painting selection, display recovery journals and two daily totals (sessions and Restricted time) are in app-private SharedPreferences. Daily totals are kept for today and the seven days before it, and do not name apps. Updating to 0.3.1 deletes the screen-time, unlock and notification records of earlier versions. Android backup/device transfer is disabled. Clearing app data or uninstalling deletes local state, but first restore any pending display baseline using [recovery.md](recovery.md).

The computer's display-baseline files, screenshots, APKs and diagnostic outputs are separate local artifacts. They are ignored by Git, not automatically erased. Review any issue attachments for package lists, notifications, personal screens, device identifiers and local paths. The bundled app policy itself reveals the original author's service/provider choices; it is public source configuration, not a runtime upload.
