# How accurate are the checks?

In Situ was measured on **463 real excavation photos** from public archives, fed straight into the same post-capture
pipeline the camera uses, on a Galaxy S26 with Gemini Nano, **cloud off** (every answer on the device).

- 205 *edge cases*: boards that disagree with the photo log, north arrows pointing the wrong way, tiny boards, blur,
  dark or backlit shots, finds cut off by the frame, working shots and non-record photos.
- 40 *happy cases*: well-taken record photos whose board matches the log (these should pass with no warning).
- 218 *metric top-up* photos to fill thin categories (find types, cut-off finds, blur, dark, scale and arrow types).

Sources are Open Context projects (Giza AERA, Murlo/Poggio Civitate, Kenan Tepe, Avkat; CC BY 4.0) and Flickr/Openverse
photos. **The photos are not in this repository** (some are CC BY-NC/ND and were used for local evaluation only).
Labels are a careful visual judgement, not an archaeologist's; where an archive caption documents an error ("north arrow
points south", "wrong feature number on photoboard") that note was used.

## Results (same 205 edge-case photos, first build → current build)

| Check | First build | Current build |
|---|---|---|
| North arrow found | 22 / 105 | 49 / 121 |
| Scale found | 84 / 108 | 108 / 122 |
| ID board read | 32 / 71 | 56 / 71 |
| Expected find confirmed | 11 / 14 | 35 / 42 |
| Dark photo warned | 1 / 13 | 5 / 13 |

All 463 photos, current build: scale 287/312 (false alarm 12/92), north arrow 137/220 (false alarm 4/194), board read
124/141, find 128/161, dark 22/37 (false alarm 1/426), blur 20/26 (false alarm 9/437). Of the 40 happy cases, 31 pass
with no warning at all. Median time per photo: 10.6 s, and the photographer never waits (checks run in the background).

## What moved the numbers

| Change | Effect | Kept |
|---|---|---|
| Board OCR in two passes: 2×2 tiles find text, each text cluster is re-read enlarged to 1200 px | readable boards read 28 → 35 / 43 | yes |
| Board verdict: same label + another number, or a long number 1–2 digits off, is a conflict; dates, dropped digits and look-alike letters are not | false "board mismatch" on happy cases 31 → 1 / 40 | yes |
| **OCR + Nano**: when OCR read text but could not confirm the context, Gemini Nano transcribes the text crops | board matches on happy cases 23 → 38 / 40; 4 more wrong boards caught | yes |
| Rotated re-read (90°/270°) of contrast-stretched text crops | matching boards 39 → 43, wrong boards caught 6 → 9 | yes |
| Scale pattern detector at 1600 px + paint-colour check (black/white, red/white, black/yellow) | found 25 → 33 / 128, false alarms 6 → 3 / 77 (ribs and roof beams rejected) | yes |
| Scale question names arrow-shaped scales | 236 → 278 / 309, false alarms 0 → 10 / 118 | yes |
| North question names the forms field arrows take | 27 → 37 / 121 | yes |
| North: ask again on four overlapping quarters (only when the project requires an arrow) | 22 → 49 / 105 | yes |
| Dim photos lifted (contrast + gamma) before Nano sees them | scale +3, north +1, no new false alarm | yes |
| Saved-photo focus/light thresholds refitted | dark 1 → 22 / 37, blur 13 → 20 / 26 | yes |
| Crop around the detected scale for the north arrow | +5, no false alarm | no (small) |
| One-shot reference image of arrows in the prompt | Nano answered "yes" to everything | no |
| Arrow-scale-specific north question | found more, but false alarms 2 → 22 / 100 | no |
| Asking Nano directly whether the find is cut off | 0 / 15 | no |

The checks are guidance. Every warning can be answered on the phone or in the Desk ("check is wrong" / "right" /
"checked by eye"), and the answer is exported next to the machine result, never instead of it.
