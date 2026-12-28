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
The people using the tablet are not used to apps. The user likes the layout of the first version: keep it, and keep it light.
1. A job stays on one screen: what it is for and the details on the left, the litres and the number pad on the right.
2. One gold button in the footer, always in the same place. No Cancel: Back and Home do that. While it is grey, the bar says the one thing still needed.
3. Once something is chosen (station, store, delivery), show only the chosen line with "Change".
4. Things that are rarely filled in go behind one "Add ..." button (`Extra`). Km and work site stay visible.
5. Show a message only when the storekeeper has to know or do something. No explaining texts.
6. Everything must fit an 8-inch tablet (about 961 x 529 dp free in landscape), in Sinhala too: all number keys and the main button visible.
7. `BigChoice` measures its own space, so never put it in a row sized with `IntrinsicSize` (it crashes).
8. Never show anything above the number pad that can appear while someone is typing: the keys move and the next tap types another number (3,955 L was saved as 3,622 L in a test). Warnings about the litres go beside the gold button (`GoldWithNote`).
