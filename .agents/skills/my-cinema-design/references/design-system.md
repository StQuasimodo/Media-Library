# My Cinema design system

## Composition and typography

- Align the brand, artwork rail, primary reading line and film information to the same page gutter. Windows uses a fluid 32–88 px gutter. The artwork may extend under navigation and outside the reading column.
- Use the local platform fonts. Windows film titles use Segoe UI Variable Display with the established Chinese fallbacks. Interface text uses Segoe UI Variable Text. Preserve the italic Palatino-style My Cinema wordmark as a separate brand treatment. Use the original film title in normal case with modest tracking.
- The neutral space, charcoal content, cold-white text and restrained ice-blue focus are the interface palette. Artwork keeps its own color. A focused poster can reuse its decoded image on a local blurred layer behind the frame, visible only around the poster. Semantic status colors also have a label or icon.
- The core scale is 4 px. Combine tight internal gaps with larger gaps between groups. Windows posters are 2:3 with an 8 px radius. Menus use 14 px corners, control vessels 20–24 px, and compact pill controls have fully rounded ends. The soft poster elevation starts with `0 6px 18px #0005` and rises to `0 14px 32px #0008` with a small color-tinted halo.

## Materials

| Surface | Windows material | Treatment |
|---|---|---|
| Immersive primary navigation and detail actions | Clear | A transparent dark cover, 2 px blur, narrow sampled rim, hairline edge and directional inset reflection |
| Search palette and anchored command menus | Dark | Higher-opacity charcoal plus 18 px blur to keep multiple rows readable |
| Search field, segmented mode, toolbar and dialog action group | Lightweight | 8 px blur and a thin edge, one vessel per command group |
| Posters, artwork, text sections and backdrops | Content | Native image and type rendering, texture from content, quiet shadow, layout separation |

Windows renderer source uses `src/renderer/styles/tokens.css`, `glass.css` and `cinema.css`. `GlassLayers` keeps the rim, cover, edge and reflection as four inert layers with normal accessible content above them. The clear variant uses the SVG backdrop filter on a masked 3 px rim. Saturation and translucency respond to the underlying scene while the charcoal fill protects text. Reduced transparency, higher contrast and forced colors choose a solid layer. Blur support and visible distortion are separate checks. A static readable edge and tint carry the control when a compositor does not show the optical rim.

Android TV uses the lighter profile in [tokens.json](tokens.json). It specifies a static alpha or solid surface, vertical video fade and a cheap inset highlight. Keep playback as a hardware-backed surface and avoid full-screen blur, image shaders, live pixel sampling and multiple translucent full-screen layers. Use 48 dp minimum action height, generous TV-safe insets, 16–18 sp supporting controls, explicit visible focus and a small transform. The native profile is implemented by `CinemaUi`, `SegmentBar` and `UiMotion`. Use the same background handoff for the home rail, library and detail, and keep the poster-only and folder views reachable by both D-pad and touch.

## Focus and motion

- Discrete actions provide hover, pressed, selected, disabled and focus treatments where applicable. The title, image box and row hit target stay stationary while art can lift 3 px and scale around 1.015.
- Time desktop interaction at roughly 140 ms for press, 185 ms for poster focus, 300 ms for moving navigation selection, and 360 ms for the backdrop handoff. Start transitions at the current presented value. Use opacity and transforms, and preserve the previous decoded artwork until its replacement is ready.
- On Android TV the focused remote target remains visually stronger than the playback state or selected option. Direction keys explore. OK confirms. Back closes the nearest popup and restores its source. Use 280 ms for focus feedback, 320 ms for section selection and rail scrolling, 340 ms for surface fades, 400 ms for scene crossfades and up to 460 ms for artwork. Apply focus immediately and honor reduced-motion preferences.
- Keep keyboard exploration and visible status independent of color, hover and animation. Preserve the resting frame and instant feedback in reduced-motion mode.

## Sources

The Anthropic skill guides project-specific composition and critique. The Liquid Glass skill guides the optical layer structure. My Cinema keeps its established PS5 screen rhythm and uses the Apple material on local control groups. [frontend-design](https://github.com/anthropics/skills/blob/e4bb5d960d87126ff3b3a8af1a104b7db67560ba/skills/frontend-design/SKILL.md) · [apple-liquid-glass](https://github.com/distancewk/apple-liquid-glass/blob/a3f2a838fa6cb5f0f824dca4bc59145b145d5b04/SKILL.md)

Apple describes material hierarchy, desktop input and television focus. Use legible control groups that float above artwork and preserve task context. [Materials](https://developer.apple.com/design/human-interface-guidelines/materials) · [macOS](https://developer.apple.com/design/human-interface-guidelines/designing-for-macos) · [tvOS](https://developer.apple.com/design/human-interface-guidelines/designing-for-tvos) · [Focus and selection](https://developer.apple.com/design/human-interface-guidelines/focus-and-selection) · [Motion](https://developer.apple.com/design/human-interface-guidelines/motion)

Study how PS5 keeps control access within the current activity, how Apple TV lets title art carry the entry point, and how Netflix arranges a clear browsing shelf. Use My Cinema's own composition and assets. [PlayStation UX](https://blog.playstation.com/2020/10/15/first-look-playstation-5s-next-generation-user-experience/) · [Apple TV](https://www.apple.com/tv/) · [Netflix Design](https://about.netflix.com/en/news/meet-the-new-netflix-tv-experience)
