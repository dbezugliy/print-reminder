# Print Reminder for Android

Prints reminder tickets from the phone straight to the Rongta RP850 over the home network (raw ESC/POS, port 9100). The PC and the web extension are not involved and keep working over USB.

## Printer setup

1. Connect the printer to the network with an Ethernet cable. Leave its USB cable in the PC so the web extension keeps working.
2. Print the self-test page: printer off, hold FEED, switch it on, release when it starts printing. The page shows the IP address.
3. Rongta printers usually ship with the fixed address 192.168.1.87. The home network here is 192.168.0.x, so the address must be changed. Use Rongta's setup tool over USB to turn on DHCP, or set a free fixed address such as 192.168.0.87.
4. In the router, reserve that address for the printer so it never changes.
5. In the app: Printer, Search this Wi-Fi, pick the printer, Print test ticket, Allow background printing.

## Calendar

Calendar tab, Connect a calendar. The app reads the calendars already on the phone, so for Google the account must be added under the phone's Settings, Accounts, with calendar sync on. It never changes a calendar.

- Events in the chosen period (1 week by default) become tickets. Public holidays are skipped by default.
- Changes to an event update its ticket, also when the ticket was edited by hand: only what changed in the calendar is applied.
- Deleting a ticket does not delete its event, and the ticket does not come back.

## Google Tasks

Calendar tab, Connect Google Tasks. Unfinished tasks become tickets. Those with a date print like all-day events, since Google's API gives out a task's date but not its time. Those without a date wait in the backlog as unscheduled, where they can be given a date; that date stays in the app. Overdue tasks are skipped. The app can only read tasks, never change them.

Android has no local copy of Google Tasks, so the app asks Google directly, and Google only answers apps registered in a Google Cloud project. One-time setup at https://console.cloud.google.com, free, on any computer:

1. Create a project, such as "Print Reminder".
2. APIs & Services, Library: find Google Tasks API and enable it.
3. Google Auth Platform, Get started: fill in the app name and email. For the audience choose Personal if it is offered: it works only for the account that made the project. For several accounts, or to share the app, choose External. Then add links to a home page and to `PRIVACY.md` on GitHub under Branding, and press Publish app under Audience. Left on "Testing", Google ends the sign-in every 7 days.
4. Clients, Create client, type Android. Package name `com.printreminder.app`, SHA-1 fingerprint `E2:D0:DE:01:4E:DF:82:B1:D7:53:22:9F:AA:90:A8:5A:FE:1F:99:9D`.

Nothing has to be copied into the app: Google recognises it by its name and signing key. With External, Google may show a "hasn't verified this app" screen when connecting. The test build has another name and key, so it needs an Android client of its own to use Google Tasks.

## Releasing an update

One-time setup:

1. Run `setup-signing.ps1` and back up the folder it creates. Losing that key means uninstalling the app to update it.
2. On GitHub: Settings, Secrets and variables, Actions. Add `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` from the matching .txt files.
3. On the phone: install Obtainium, tap Add App, paste the repository URL.

Every update after that: commit, push, then push a version tag.

    git tag v1.0.1
    git push origin v1.0.1

GitHub Actions tests, builds, signs and publishes the APK. Obtainium offers it as an update, and app data is kept.

## Development

    ./gradlew testDebugUnitTest          # logic, including a byte-for-byte check against the PC backend's output
    ./gradlew connectedDebugAndroidTest  # ticket layout, needs a phone or emulator
    ./gradlew assembleTrial              # "Print Reminder (test)", as fast as the release and installs next to it

- `core/` has no Android code: planning, duplicate prevention, calendar rules, ESC/POS.
- `TicketRenderer` copies `GenerateService` from the backend. Change both together.
- A print is saved as "sending" before any data leaves the phone. If the printer never confirms, the app asks instead of printing a second copy.
