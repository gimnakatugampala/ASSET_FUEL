# Design reference

Figma file "Asset Fuel – App Screens" (key UvKlMlEdKNnbjiZXeQfLtI). Screenshots of every group are in the Claude project files (`A ...` to `F ...`, `Components.png`, `Pilot · ...`, and `figma-screens/` for G, H, I and more Pilot frames).

## Look
- Header: dark green (#0F6E56 area), white title, Home button on the right of tablet screens.
- Background: warm cream (#F3F0E8). Cards: white, 1 px light border, 12 px corners.
- Primary action: gold/orange button (#F0A030) with dark text. Secondary: white button with border.
- Big numbers in dark green. Quantity panel on litres screen: very dark green with white numbers.
- Badges: Company = mint background, dark green text. Rented = peach background, brown text.
- Tablet frames are 1024 x 640 (landscape); the app also works in portrait, stacking the panes in one scroll (2026-12-09); admin phone frames 390 x 800 with a bottom tab bar: Live, Alerts, ERP, Setup.

## Tablet screen list for the pilot
See SCOPE.md. Every tablet screen has Back on the left of the header and Home on the right.

## Rules for storekeeper screens (2026-12-28)
The people using the tablet are not used to apps. Where these rules differ from the Figma frames, the rules win.
1. One question on a screen, and the question is the title ("How many litres?").
2. One gold button in the footer, always in the same place. No Cancel: Back and Home do that.
3. Choices are big buttons with a picture and one to three words (`BigChoice`).
4. Numbers are typed on the big number pad, not the Android keyboard, wherever the number is the main thing.
5. Anything optional goes behind one "Add ..." button (`Extra`). Never show an empty optional field.
6. Show a message only when the storekeeper has to know or do something. "All is well" goes on Other work, not Home.
7. A longer job is a list of steps (`Steps` in Station.kt), and Back always returns to the step before with what was typed.
