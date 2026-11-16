# Bet Analyst v2 — "Shared forecast" and "My model": labels and behaviour

Owner: Product and UX agent. 16 Nov 2026. Follows PRD decision D1 (Option A, 22:31) and
`docs/v2/model/HYBRID_OPTIONS.md`. Proposed wording; the owner picks one pair (question OQ-40).

## 1. What is fixed

1. The **shared forecast** comes from the server. It is the same for every user (M5). It is the only
   number a bet, a builder price or a payout is made from.
2. **My model** is the v1.3 learning model, running on this phone. It differs from phone to phone.
   It is shown for information. It never sets a price, never goes into the builder, and its numbers
   never leave the phone.
3. Both are shown side by side, each with its own label. Neither replaces the other.
4. My model covers only match result, over 2.5 goals and both teams to score. Other markets and
   lines show the shared forecast only.

## 2. Label pairs to choose from

| | Pair | Plain one-line explainer under the label |
| --- | --- | --- |
| 1 (recommended) | **Shared forecast** / **My model** | Shared: "The same for everyone. Every bet is priced from this." My model: "Learns on this phone from finished matches. Not used for prices." |
| 2 | **Same for everyone** / **Learned on my phone** | "The forecast every player sees; bets use it." / "What this phone has learned from results; for information only." |
| 3 | **Bet Analyst forecast** / **My own forecast** | "The app's forecast, identical for all players; bets use it." / "A second view from this phone's own learning; bets do not use it." |

Recommendation: pair 1. It is the owner's own wording, it names the key difference (shared or
mine), and "model" is already a v1.3 word users know. Its weakness is that "model" is jargon; the
explainer line carries the plain meaning. Whichever pair is chosen, the explainer must say that
bets use the shared forecast and My model is not used for prices.

## 3. When My model is missing or weaker

| Situation | What the row shows |
| --- | --- |
| Competition is Romania or the Africa Cup | No percentages. Line: "My model does not cover this competition." The shared forecast is shown as usual. |
| Competition with limited data (11 of them; the server and seed say which) | Percentages shown, with a small tag: "Limited data here. Treat as rough." |
| A team name could not be matched | No percentages. Line: "My model could not match one of these teams." |
| Phone still catching up on results since its last update | Percentages hidden until done. Line: "My model is catching up on {n} finished matches." |
| Not enough learning yet (fresh install on seed values) | Percentages shown with "Learned from {n} matches." |
| Loading | A grey placeholder bar in the My model row only; the shared forecast shows at once. |
| Error reading the phone's state | "My model is not available right now." No retry button. Rest of the screen works. |
| Phone offline | My model works as normal, because it is on the phone. The shared forecast shows its saved copy with the usual "Showing saved data" banner. |

The shared forecast never waits for My model. A missing My model is plain text in normal colour,
with no warning icon.

## 4. Showing a disagreement without urging a bet

- Show both percentages and the difference in points, in one neutral sentence: "My model is 6
  points higher than the shared forecast for Home win."
- Show it only when the difference is 5 points or more (threshold to confirm, OQ-40). Below that
  the rows are shown with no sentence.
- Same text colour and size as the rest of the row. No red or green, no arrows, no star, no "value",
  no "edge", no "bet", "back" or "take". Never sort or highlight by size of disagreement.
- No "Add" button on the My model row. "Add" stays on the shared row, with the price and its source.
- Line under both rows: "Bets are priced from the shared forecast."
- Neither side is called right. The sentence says "higher" or "lower", never "better".
- The assistant's text (P2) may not use My model to recommend a pick. My model is not used to
  order "For you" (OQ-40).

## 5. Where it appears

| Screen | What shows |
| --- | --- |
| Match detail (section 7) | In the match result, over 2.5 and both teams to score blocks: a second row "My model" under the shared row, with the explainer, the missing/weaker states above and the disagreement sentence. Tapping the label opens the "My model" screen (v1.3 lessons, "Learned from {n} matches"). |
| Fixtures list (section 6) | Nothing. Rows stay as they are. |
| Builder (section 8) | No My model figure anywhere, per leg or in totals. One fixed line in the totals block: "Priced from the shared forecast." |
| Placement confirmation (section 9.1) | The same line next to the price. |
| Tournament home, Rules (section 11.1) | One line: "Bets here are priced from the shared forecast." |
| Leaderboard, member bets, feed, bet detail | Nothing. Other members never see anyone's My model. |
| Explain this price (section 14.5) | Names the shared forecast as the source; does not mention My model. |
| "How to read this" (section 7.2) | New entries "Shared forecast" and "My model", with the explainers. |

## 6. Empty and loading states

- Match detail before the forecast loads: skeleton in the shared rows. My model row loads on its
  own.
- No shared forecast yet for a fixture: "No forecast yet." and no My model row (My model is shown
  only beside a shared forecast).
- My model screen with no learning yet: "Nothing learned yet. This phone learns as matches finish."
