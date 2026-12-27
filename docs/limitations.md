# Current limitations

Version 0.3.1 is a candidate and has not been accepted. Version 0.2.0 was accepted for personal use on November 6, 2026 after more than a week of daily testing. That acceptance does not certify other devices. [Validation history](validation.md) distinguishes passed, partial and unverified checks.

- **Device support:** minimum API 37; tested only on Pixel 6a / API 37. Pixel 11, other manufacturers and later APIs have no device validation yet. Accessibility, keyboard, gestures and display behavior need checks on each phone.
- **Installation/distribution:** computer-assisted sideload and secure-settings grant required. No Play Store workflow, release signing or automatic updater is configured. The setup/recovery helpers target Windows; device regression automation remains Pixel 6a-specific.
- **Personal app policy:** the starting groups reflect the original author's apps, including personal service/provider choices. Unknown apps default to Restricted. Manage apps moves apps between Secondary and Restricted; the six Home apps and the wait and session lengths are set in the source. Review the source policy before publication.
- **Enforcement:** personal friction, not parental controls, kiosk software or a security boundary. Disabling accessibility, force-stop, changing launchers or uninstalling can bypass it. External apps appear before detection, so brief content exposure can occur. Notifications, previews and inline replies remain native. Embedded content in permitted apps is not filtered; restrictions are package-wide.
- **Session timer:** drawn by the accessibility service near the top centre of Restricted apps. It can cover a little app content, though touches pass through. It appears in screenshots.
- **Display:** grayscale affects the whole display, including the keyboard and system UI. Crashes/force-stop can leave it active. Exact recovery requires the journal or that phone's saved baseline. Concurrent color-setting changes can pause automatic restoration; bedtime, Night Light and other display interactions need more testing.
- **Scope:** split-screen, picture-in-picture, work profiles and other Android users are outside the supported scope. TalkBack-specific acceptance is not part of the current validation; general accessibility compatibility is not certified.
- **Usage:** Restricted time is measured by the accessibility service about twice a second while a Restricted app is on screen during a session. Time while the service is off is not counted, and a crash can lose up to about ten seconds. Days follow the phone's date.
- **History:** today and six earlier days are shown. Restricted time starts from zero with 0.3.1; earlier session counts carry over.
- **Persistence:** local state is not backed up or transferred. Uninstall/clear-data loses sessions, statistics and recovery journals. A paused wait lapses after five minutes or a reboot. Uninstalling also loses Restricted and Secondary choices.

See [acceptance.md](acceptance.md) for remaining scenarios, including reboot, background/sleep expiry and conflicting display settings. Do not infer a pass from implementation or unit tests alone.
