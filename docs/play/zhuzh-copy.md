# "Zhuzh" — drafts for the website and the listing

Drafted 2026-12-01. Nothing here is live yet.

The name is the dog's. It turned out to be a word as well: *zhuzh* (also
*zhoosh*) is British slang, out of Polari and popularised by *Queer Eye*,
meaning to liven something up — "zhuzh it up". That is a fair description of
what the app does to a dry subject, and the coincidence is worth one line.

**Three rules for using it.**

- **It does not replace the slogan.** The site already has one — *"Ask for a
  book, not an answer."* — and it carries the whole argument of the product.
  The zhuzh line is a footnote to the NAME, so it goes where the name is
  explained.
- **It must read fine without the joke.** The slang is English and fairly
  British; most readers will not know it. Any line using it has to make sense
  to someone who takes "zhuzhed" as a made-up verb.
- **Not in the app's UI.** Anything on a screen ends up in screenshots, and a
  screenshot is a hostage to the app (CLAUDE.md, hand-authored books).

---

## Website — the dog's figure caption (`docs/site/index.html`)

Current:

> Zhuzha, who the app is named after. Black with a white chest — the whole
> palette an e-ink screen has

**Proposed (recommended):**

> Zhuzha, who the app is named after. Black with a white chest — the whole
> palette an e-ink screen has. The name turned out to be a word, too: to
> *zhuzh* something is to liven it up. Which is what the app does to a dry
> subject.

As HTML, replacing lines 150–151:

```html
    <figcaption>Zhuzha, who the app is named after. Black with a white chest
    &mdash; the whole palette an e-ink screen has. The name turned out to be a
    word, too: to <i>zhuzh</i> something is to liven it up. Which is what the
    app does to a dry subject.</figcaption>
```

Shorter alternative, if the caption should stay one breath:

> Zhuzha, who the app is named after — black with a white chest, the whole
> palette an e-ink screen has. (To *zhuzh*: to liven something up.)

**Pronunciation.** If the dog's name is not said like the slang (it rhymes
with "push"), the long version is the place to add how it IS said — readers
who know the word will otherwise assume.

---

## Play listing — short description (80 max)

Current (71):

```
AI writes you a study book. Paginated for e-ink, and yours to write in.
```

Zhuzh variants, counts measured:

| Chars | Text |
|---:|---|
| 73 | `Any subject, zhuzhed into a study book. Paginated for e-ink; write on it.` |
| 70 | `Study books from any topic, zhuzhed up with pictures. Built for e-ink.` |
| 80 | `Dry subject? Zhuzh it into a study book. Paginated for e-ink, yours to write in.` |

**Recommendation: keep the current line.** The short description is the whole
listing for most people, and it has to say "AI", "study book" and "e-ink" to a
stranger in four seconds. "AI" is the word every zhuzh variant drops to make
room, and it is the one that tells a searcher what the app is. If a zhuzh line
is used at all, the 73-character one is the only variant that does not trade
away the e-ink half.

## Play listing — full description

One sentence, at the END of the existing text rather than the start, where
it is a grace note rather than the pitch:

```
The app is named after Zhuzha, a black dog with a white chest — the whole palette an e-ink screen has. Her name turned out to be a word as well: to zhuzh something is to liven it up.
```

## When

- **Website:** any time. No review.
- **Listing:** after v5 is live in production. A listing edit goes to review,
  and there is no reason to queue it beside the first production release.
