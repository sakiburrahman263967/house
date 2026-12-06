# STAGE 7 - ABOUT / CREDITS CARD AT THE BOTTOM OF SETTINGS (the ONLY place the developer name may appear)

Rules: label every item DONE-AND-TESTED / WRITTEN-NOT-COMPILED / PARTIAL / NOT DONE with file:function. Nothing is compiled unless CI ran: never write "verified". If an edit fails say so. Prefer NEW small files and a 2-3 line edit in SettingsScreen.kt. Do not change anything else. Never print tokenized URLs. Do only this stage, report, then STOP.

NAME RULE (applies to everything you write or change): never put the developer's/user's personal name or handles (for example "Sakib", "Sakibur", "Rahman", "sakiburrahman...") anywhere: not in app UI strings, notifications, about texts, README, LICENSE/NOTICE headers, code comments, file headers, test names, log messages, commit messages, release notes, CI files, examples or reports. Use neutral wording ("the app", "the developer"). The ONLY allowed place is the About / Credits card at the bottom of Settings (Stage 7) and its constants (AppLinks, strings.xml entries used only by that card). Do NOT rename the existing package/application id (com.sakib.mymoviehouse) or any existing identifier, and do NOT delete existing occurrences unless I ask; instead list them (file:line) in your report under "Existing name occurrences". Third-party license credits (for example Apache-2.0 notices) are not my name and stay.

TASK (spec from the user, implement exactly):
Add an "About / Credits" section at the very bottom of the Settings screen (below all existing settings). Keep the current Neumorphism + water theme and do not change anything else.

LAYOUT (one neumorphic raised card, rounded corners, works in Light/Dark/System themes):
- Header: "About the developer"
- Name: "Sakibur Rahman"
- Subtitle: "Teledruvw · Made with 💧 and Kotlin"
- Version line: read versionName from PackageManager/BuildConfig (do not hardcode), e.g. "Version 1.0.10"
- A centered row of round neumorphic ICON buttons (about 52dp, raised; pressed state = inset, like the rest of the app), each with a small label under it:
  1. Portfolio  (globe/web icon)   -> https://sakibur-rahman.base44.app/
  2. GitHub     (GitHub logo)      -> https://github.com/sakiburrahman263967/teledruvw-
  3. LinkedIn   (LinkedIn logo)    -> https://www.linkedin.com/in/sakibur-rahman-19728728a/
  4. Instagram  (Instagram logo)   -> https://www.instagram.com/_sakibur_rahman_7/
  5. Facebook   (Facebook logo)    -> FACEBOOK_URL   (skip this button if the URL is empty)
- The row must wrap to a second line on narrow screens (use FlowRow) and stay centered.

ICONS:
- Material Icons do not include brand logos, so add simple monochrome VectorDrawable XML files: ic_github.xml, ic_linkedin.xml, ic_instagram.xml, ic_facebook.xml, ic_portfolio.xml (globe). Use official-style simple SVG paths converted to VectorDrawable, 24dp viewport.
- Do NOT load icons from the network and do NOT add any new library or dependency.
- Tint icons with the theme accent color; ensure good contrast in dark mode.

BEHAVIOR:
- Open links with Intent.ACTION_VIEW (or LocalUriHandler), wrapped in try/catch so the app never crashes if no browser or app can open it. Instagram/LinkedIn/Facebook may open in their own apps if installed.
- Add contentDescription for every icon (accessibility) and a light haptic tap on click.
- Put all URLs in one constants object (e.g. AppLinks) and all labels in strings.xml so they are easy to change later.
- No new permissions. Make sure `gradle :app:assembleDebug` and `:app:assembleRelease` (R8) still compile.

ALSO IN THIS STAGE (name hygiene, report only, no deletion):
- grep the whole project (main code, resources, README, workflow files, tests, licenses) for "sakib" / "rahman" (case-insensitive) and list every hit as file:line under "Existing name occurrences" (the package name com.sakib.mymoviehouse and folder names are expected and stay). Do not remove anything; I will decide.

REPORT: per item label, file:function, changed files (1 line each), PARTIAL/NOT DONE with reasons, the occurrences list, phone test: Settings -> scroll to the bottom -> card is shown in Light/Dark, each button opens its link, version line matches the build, no crash with no browser. Then "STOP - waiting for next".
