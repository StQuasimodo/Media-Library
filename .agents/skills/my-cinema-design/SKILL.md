---
name: my-cinema-design
description: Design, implement, review, and verify My Cinema visuals and interaction on Windows Electron and Android TV. Use for poster walls, film artwork, navigation, search and filters, menus, dialogs, detail stages, playback controls, focus, motion, accessibility, and visual QA.
---

# My Cinema Design

My Cinema is a private screening room and film archive. A focus change should feel like changing the film on a screen. Poster and landscape artwork carry the scene, film information is typeset editorially, and functional controls sit on a distinct layer.

## Read for the task

- Use [Design system](references/design-system.md) for tokens, typography, material, geometry and motion. [Cross-platform tokens](references/tokens.json) record the Windows and Android TV roles.
- Use [Screens and verification](references/visual-review.md) for screen patterns, runtime screenshots, acceptance cases and platform-specific evidence.

- Use [Feature composition](references/feature-composition.md) for the current Windows layouts, motion, and viewport acceptance.

## Design workflow

1. Identify the film content, primary action, and intended input method. Look at the actual current surface and keep the focus order, stored settings and collection behavior intact.
2. Separate artwork, editorial content, and floating controls. Give each command group one surface. Reserve the strongest emphasis for the poster, film title, or action that changes the viewing state.
3. Reuse the current platform's controls and tokens. On Windows reuse `GlassLayers`, renderer tokens, and the existing motion preferences. Make text and focus legible over a bright, dark, or missing image. On TV use the documented native lightweight profile and test with a D-pad.
4. Review the same film, viewport and interaction before and after. In the evidence, name the renderer, display dimensions, motion preference, artwork source and any unverified hardware behavior.

## Screen rules

- Home keeps the full-window landscape stage, with the recent poster rail above the film title inside the same stage. Rail focus changes the artwork and title together. Confirmation opens the film. Collections and the watchlist follow the stage.
- The library has a comfortable mode with visible title and metadata, and a dense mode with only artwork in the wall. Keep accessible titles and stable hit targets in both. Preserve the work, season and series folder views, sort, filters and focus when returning from a film.
- Detail uses verified landscape artwork in the opening frame. Hold the film title, source and actions near the lower left. Reveal editorial records and resources on scroll. Use a supplied title mark when the data model provides one. Keep the text title accessible.
- Search and menus retain keyboard paths. Anchor context menus to their source and return focus after dismissal. Use dense glass for temporary functional surfaces that contain text.
- Player controls belong to the video. Use one readable action strip, a distinct focus state, and status near the playhead. The Windows app currently navigates to resource links. Android TV owns in-app playback.

My Cinema combines PS5 focus and stage composition, Apple TV artwork and typography, the macOS control hierarchy, Apple HIG material and accessibility advice, and Netflix-style browsing density. Treat the upstream skills as guides to those decisions. [Sources and application](references/design-system.md#sources)
