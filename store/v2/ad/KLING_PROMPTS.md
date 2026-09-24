# IntelliPDF — 30s editing ad (Kling AI)

Format: 9:16 vertical, 1080x1920. Six 5-second clips = 30s. Generate each clip separately in Kling,
then join them in CapCut / any editor.

Keyframes: `out/` (re-render with `./render.sh`, source is `ad.html`).
- `frame-N-*-phone.png` — the phone on a dark ground. Use as the **start frame** in Kling image-to-video.
- `frame-N-*-screen.png` — the bare screen at 1080x1920. **Overlay these on the phone in the edit.**
  Kling (like every video model) garbles small UI text; pasting the real screen over the phone
  keeps the app legible and truthful.
- `frame-6-end.png` — end card, used as-is (still image, 5s, slow zoom).

## Global style (paste at the end of every prompt)

> Cinematic commercial, vertical 9:16, shallow depth of field, soft warm window light, modern Indian
> office / home desk, clean and minimal, muted steel-blue and warm wood tones, realistic skin, natural
> hand movements, smartphone screen facing the camera, 4K, smooth slow camera motion, no text overlays,
> no logos other than the app on screen.

Negative prompt (every clip):

> distorted hands, extra fingers, warped phone, melting text, gibberish text on screen, blurry face,
> cartoon, low quality, watermark, flicker, sudden cuts

## Clip 1 · 0–5s · The problem (text-to-video)

> A young Indian professional woman in her late 20s sits at a desk in the evening, laptop closed,
> holding her Android phone. She looks at a PDF proposal on the screen and frowns, noticing a mistake.
> She glances at the wall clock, slightly stressed. Close-up on her face, then slow push-in toward the
> phone in her hand.

On-screen text (add in editor): **"Typo in the PDF. Client call in 5 minutes."**

## Clip 2 · 5–10s · Fix the text (image-to-video, start frame `frame-1-text-phone.png`)

> A woman's hand enters the frame and holds this smartphone. Her thumb taps the heading text on the
> PDF, a text box opens, she types a correction. Camera slowly pushes in. The screen stays sharp and
> steady; only the thumb moves.

Overlay: `frame-1-text-screen.png` → cut to `frame-2-fixed-screen.png` at ~8s.
On-screen text: **"Tap any text. Retype it."**

## Clip 3 · 10–15s · Remove content (image-to-video, start frame `frame-3-erase-phone.png`)

> Close-up of a smartphone on a wooden desk. A finger drags diagonally across the top-right of the
> PDF page, drawing a dashed selection box, and the red DRAFT stamp disappears cleanly. Subtle
> satisfying motion, gentle light sweep across the screen.

Overlay: `frame-2-fixed-screen.png` (stamp visible) → `frame-3-erase-screen.png` (stamp gone).
On-screen text: **"Erase anything. It's really gone."**

## Clip 4 · 15–20s · Add content (image-to-video, start frame `frame-4-add-phone.png`)

> A finger signs a flowing blue signature on the signature line of the PDF on the smartphone, then
> draws a red arrow toward the total. Smooth handwriting motion, camera slowly orbits a few degrees.

Overlay: `frame-4-add-screen.png`.
On-screen text: **"Sign. Draw. Add text and pictures."**

## Clip 5 · 20–25s · Saved, sent, relieved (text-to-video, or image-to-video from `frame-5-saved-phone.png`)

> The same woman taps Save on her phone, smiles with relief, leans back in her chair and sends the
> file. Warm light, confident mood, slow dolly out.

Overlay (brief, on the phone): `frame-5-saved-screen.png`.
On-screen text: **"Saved as a new copy. Your original stays untouched."**

## Clip 6 · 25–30s · End card (`frame-6-end.png`)

Use the image directly (slow 5% zoom), or image-to-video with:

> Very subtle slow zoom in, soft light glow drifting across the background. Everything else still.
> Keep all text perfectly unchanged.

Voice-over (optional, one line per clip):
1. "Found a mistake in a PDF?"
2. "With IntelliPDF, just tap the text and fix it."
3. "Erase what shouldn't be there."
4. "Sign it, mark it up, add what's missing."
5. "Saved. On your phone. Nothing uploaded."
6. "IntelliPDF. Edit any PDF, right on your phone."

Music: light, upbeat corporate / lo-fi, ~110 BPM, cut on the beat at each clip change.

## Claims — keep the ad true

- Editing is **charged at Save** (₹9 per document). Do not say "free PDF editor" or "edit for free".
  "No watermark", "nothing uploaded", "works offline" and "no account" are all true and safe.
- Run the ad only once a release containing the editor is live on Play; the ad must match the app.
