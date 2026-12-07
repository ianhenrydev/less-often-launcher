# Offline quote corpus

`app/src/main/assets/quotes.json` holds 25 short, plain-language quotations about time, attention and simplicity. Each has a stable ID, 6–16 whitespace-delimited words, an attribution with its chapter, scene or letter, the edition or translation it comes from, and a `Public domain` license marker. They are bundled with the app; there is no runtime retrieval.

| Author | Work | Edition or translation |
| --- | --- | --- |
| Henry David Thoreau | Walden | 1854 (Project Gutenberg #205) |
| Ralph Waldo Emerson | Self-Reliance; Experience | Essays: First Series, 1841 (#2944); Second Series, 1844 (#2945) |
| William James | The Principles of Psychology | 1890 (#57628, #57634) |
| William Shakespeare | Hamlet; Richard II | Project Gutenberg #1524, #1512 |
| Aesop | The Hare and the Tortoise | George Fyler Townsend, 1867 (#21) |
| Blaise Pascal | Pensées | W. F. Trotter, 1910 (#18269) |
| Epictetus | Enchiridion | Thomas Wentworth Higginson, 1865 (#45109) |
| Seneca | Moral Letters to Lucilius | Richard M. Gummere, Loeb Classical Library, 1917–1925 (Internet Archive scans) |

These texts and translations are in the public domain in the United States. Quote text was checked verbatim against the listed Project Gutenberg texts, with three typing conveniences: straight apostrophes, a capitalized first letter when the excerpt starts mid-sentence, and no added closing punctuation when it ends mid-sentence. To add a quote, copy it from a public-domain source, keep it within 6–16 words and prefer plain modern wording. Attribution is displayed separately and is never part of the typed answer. A new attempt persists its chosen ID before displaying, excluding the last displayed ID across cancellation, package changes and process restarts. Matching compares words only: apostrophes are dropped (`don't` = `dont`), other punctuation separates words, Unicode whitespace is collapsed and case is ignored with locale-independent lowercase.

The input suppresses context-menu/selection paste, keyboard paste shortcuts, accessibility paste/set-text, drag/drop, autofill and rich clipboard content. Keyboards can still emit arbitrary plain text as if typed; distinguishing every such insertion requires a custom keyboard and is outside this personal-use boundary. No unfinished input or attempt is restored.
